package com.calling.agent_server.call.service;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.call.entity.*;
import com.calling.agent_server.call.entity.OutboundBatch.*;
import com.calling.agent_server.call.entity.OutboundBatchItem.State;
import com.calling.agent_server.call.repository.*;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.entity.WalletHold;
import com.calling.agent_server.wallet.repository.WalletHoldRepository;
import com.calling.agent_server.wallet.service.WalletService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class BatchService {
    private final OutboundBatchRepository batches;
    private final OutboundBatchItemRepository items;
    private final TenantRepository tenants;
    private final UserRepository users;
    private final WalletHoldRepository holds;
    private final CallLogRepository calls;
    private final OutboundCallService outbound;
    private final WalletService wallet;
    private final JsonMapper json;
    private final boolean enabled;

    public BatchService(OutboundBatchRepository batches, OutboundBatchItemRepository items,
                        TenantRepository tenants, UserRepository users, WalletHoldRepository holds,
                        CallLogRepository calls, OutboundCallService outbound, WalletService wallet,
                        JsonMapper json, @Value("${app.outbound.bulk-enabled:false}") boolean enabled) {
        this.batches = batches;
        this.items = items;
        this.tenants = tenants;
        this.users = users;
        this.holds = holds;
        this.calls = calls;
        this.outbound = outbound;
        this.wallet = wallet;
        this.json = json;
        this.enabled = enabled;
    }

    private User actor(Authentication auth, Role role) {
        return users.findById(UUID.fromString(auth.getName()))
                .filter(u -> u.isEnabled() && u.getRole() == role)
                .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
    }

    private UUID scope(Authentication auth, UUID requested) {
        if (requested != null) {
            actor(auth, Role.SUPER_ADMIN);
            if (!tenants.existsById(requested)) throw missing();
            return requested;
        }
        var tenant = actor(auth, Role.TENANT_ADMIN).getTenant();
        if (tenant == null || tenant.getStatus() != TenantStatus.ACTIVE) throw new AccessDeniedException("Inactive tenant");
        return tenant.getId();
    }

    public boolean enabled() { return enabled; }

    private void requireEnabled() {
        if (!enabled) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Bulk calling is unavailable");
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch unavailable");
    }

    private ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }

    private String fingerprint(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public BatchResponse create(Authentication auth, String key, BatchRequest request) {
        requireEnabled();
        if (!key.matches("[A-Za-z0-9._-]{1,128}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid key");
        User user = actor(auth, Role.TENANT_ADMIN);
        UUID tenant = scope(auth, null);
        tenants.findByIdForUpdate(tenant).filter(t -> t.getStatus() == TenantStatus.ACTIVE).orElseThrow(this::missing);
        var targets = request.targets().stream().map(row -> row.request(request.agentId())).toList();
        String hash = fingerprint(List.of(targets, request.currency(), request.maxSpendMinor(),
                request.expectedRatePerMinuteMinor(), request.expectedMaxCallSeconds()));
        var existing = batches.findByTenantIdAndIdempotencyKey(tenant, key);
        if (existing.isPresent()) {
            if (!existing.get().getRequestHash().equals(hash)) throw conflict("Idempotency-Key already used");
            return summary(existing.get());
        }
        var numbers = new HashMap<String, Integer>();
        for (int i = 0; i < targets.size(); i++) {
            Integer previous = numbers.putIfAbsent(targets.get(i).toNumber(), i + 1);
            if (previous != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Duplicate destination in rows " + previous + " and " + (i + 1));
        }
        if (batches.findFirstByTenantIdAndRequestHashAndFinishedAtIsNull(tenant, hash).isPresent()) {
            throw conflict("An identical batch is already pending");
        }
        if (items.countByTenantIdAndState(tenant, State.WAITING) + targets.size() > 500) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many waiting destinations");
        }
        var prepared = outbound.prepare(tenant, request.agentId());
        var quote = wallet.quote(tenant);
        if (!request.currency().equals(quote.currency()) || request.expectedRatePerMinuteMinor() != quote.rate()
                || request.expectedMaxCallSeconds() != quote.seconds()) throw conflict("Pricing changed. Review the new terms.");
        if (request.maxSpendMinor() < quote.amount()) throw conflict("Budget must cover one call hold");
        var batch = batches.saveAndFlush(new OutboundBatch(tenant, user.getId(), request.agentId(), key, hash,
                quote.currency(), request.maxSpendMinor(), quote.rate(), quote.seconds(), fingerprint(prepared.plan())));
        for (int i = 0; i < targets.size(); i++) items.save(new OutboundBatchItem(batch, i + 1, targets.get(i)));
        return summary(batch);
    }

    public PageResponse<BatchResponse> list(Authentication auth, UUID requested, PageRequest page) {
        return PageResponse.from(batches.findByTenantIdOrderByCreatedAtDescIdDesc(scope(auth, requested), page)
                .map(this::summary));
    }

    public BatchResponse get(Authentication auth, UUID requested, UUID id) {
        return summary(batches.findByTenantIdAndId(scope(auth, requested), id).orElseThrow(this::missing));
    }

    public PageResponse<BatchResponse.Item> rows(Authentication auth, UUID requested, UUID id, PageRequest page) {
        UUID tenant = scope(auth, requested);
        var batch = batches.findByTenantIdAndId(tenant, id).orElseThrow(this::missing);
        var data = rows(batch);
        int start = (int) Math.min(data.size(), page.getOffset());
        return PageResponse.from(new PageImpl<>(data.subList(start, Math.min(data.size(), start + page.getPageSize())),
                page, data.size()));
    }

    private List<BatchResponse.Item> rows(OutboundBatch batch) {
        UUID tenant = batch.getTenantId();
        var entries = items.findByTenantIdAndBatchIdOrderByPosition(tenant, batch.getId());
        var ids = entries.stream().map(OutboundBatchItem::getCallId).filter(Objects::nonNull).toList();
        var costs = holds.findByWallet_TenantIdAndCallIdIn(tenant, ids).stream()
                .collect(Collectors.toMap(WalletHold::getCallId, Function.identity()));
        var history = calls.findByTenant_IdAndIdIn(tenant, ids).stream()
                .collect(Collectors.toMap(CallLog::getId, Function.identity()));
        return entries.stream().map(item -> {
            var hold = costs.get(item.getCallId());
            var call = history.get(item.getCallId());
            return new BatchResponse.Item(item.getPosition(), item.getToNumber(), item.getState(), item.getCallId(),
                    call == null ? null : call.getStatus().name(), hold == null ? null : hold.getChargedMinor(),
                    hold == null ? null : hold.getAmountMinor(), hold == null ? null : hold.getRatePerMinuteMinor(),
                    hold == null ? null : hold.getMaxSeconds());
        }).toList();
    }

    private BatchResponse summary(OutboundBatch b) {
        var rows = rows(b);
        long charged = 0, held = 0;
        int waiting = 0, active = 0, finished = 0, canceled = 0;
        for (var row : rows) {
            switch (row.state()) {
                case WAITING -> waiting++;
                case CANCELED -> canceled++;
                case ADMITTED -> { active++; held += row.heldMinor(); }
                case FINISHED -> { finished++; charged += row.chargedMinor(); }
            }
        }
        return new BatchResponse(b.getId(), b.getAgentId(), b.getStatus(), b.getPauseReason(), b.getVersion(),
                b.getCreatedAt(), b.getCurrency(), b.getMaxSpendMinor(), charged, held, b.getMaxSpendMinor() - charged - held,
                rows.size(), waiting, active, finished, canceled, b.getRatePerMinuteMinor(), b.getMaxCallSeconds(),
                b.getRuntimeFingerprint());
    }

    @Transactional
    public BatchResponse action(Authentication auth, UUID id, String action, BatchRequest.Action body) {
        UUID tenant = scope(auth, null);
        tenants.findByIdForUpdate(tenant).orElseThrow(this::missing);
        var batch = batches.findLockedByTenantIdAndId(tenant, id).orElseThrow(this::missing);
        var state = batch.getStatus();
        if (action.equals("cancel") && (state == Status.CANCELED || state == Status.CANCELING)
                || action.equals("pause") && state == Status.PAUSED && batch.getPauseReason() == Reason.USER) {
            return summary(batch);
        }
        if (batch.getVersion() != body.version() || batch.finished() || state == Status.CANCELING) {
            throw conflict("Batch changed. Refresh before continuing.");
        }
        switch (action) {
            case "pause" -> {
                if (state != Status.PAUSED) batch.pause(Reason.USER);
            }
            case "cancel" -> {
                var list = items.findByTenantIdAndBatchIdOrderByPosition(tenant, id);
                list.forEach(OutboundBatchItem::cancel);
                batch.cancel(list.stream().anyMatch(i -> i.getState() == State.ADMITTED));
            }
            case "resume" -> {
                requireEnabled();
                if (state != Status.PAUSED || holds.existsByWallet_TenantIdAndSettledAtIsNull(tenant)) {
                    throw conflict("Wait for the active call to settle");
                }
                var quote = wallet.quote(tenant);
                var prepared = outbound.prepare(tenant, batch.getAgentId());
                var runtime = fingerprint(prepared.plan());
                if (!quote.currency().equals(batch.getCurrency()) || !Objects.equals(quote.rate(), body.expectedRatePerMinuteMinor())
                        || !Objects.equals(quote.seconds(), body.expectedMaxCallSeconds())
                        || !runtime.equals(body.runtimeFingerprint())) throw conflict("Review current pricing and agent configuration");
                if (summary(batch).remainingBudgetMinor() < quote.amount()) throw conflict("Remaining budget cannot cover a hold");
                batch.approveTerms(quote.rate(), quote.seconds(), runtime);
            }
            default -> throw missing();
        }
        batches.flush();
        return summary(batch);
    }

    public record Terms(long ratePerMinuteMinor, int maxCallSeconds, String runtimeFingerprint) {}

    @Transactional
    public Terms preview(Authentication auth, UUID id) {
        UUID tenant = scope(auth, null);
        var batch = batches.findByTenantIdAndId(tenant, id).orElseThrow(this::missing);
        var prepared = outbound.prepare(tenant, batch.getAgentId());
        var quote = wallet.quote(tenant);
        return new Terms(quote.rate(), quote.seconds(), fingerprint(prepared.plan()));
    }

    @Transactional
    public void admit(UUID tenant, UUID id) {
        if (!enabled) return;
        var owner = tenants.findByIdForUpdate(tenant).orElseThrow(this::missing);
        var batch = batches.findLockedByTenantIdAndId(tenant, id).orElseThrow(this::missing);
        if (batch.getStatus() != Status.QUEUED && batch.getStatus() != Status.RUNNING) return;
        if (holds.existsByWallet_TenantIdAndSettledAtIsNull(tenant)) return;
        if (owner.getStatus() != TenantStatus.ACTIVE || users.findByIdAndTenant_Id(batch.getCreatedBy(), tenant)
                .filter(u -> u.isEnabled() && u.getRole() == Role.TENANT_ADMIN).isEmpty()) {
            batch.pause(Reason.AGENT_UNAVAILABLE);
            return;
        }
        var waiting = items.findByTenantIdAndBatchIdOrderByPosition(tenant, id).stream()
                .filter(i -> i.getState() == State.WAITING).findFirst();
        if (waiting.isEmpty()) return;
        OutboundCallService.Prepared prepared;
        try {
            prepared = outbound.prepare(tenant, batch.getAgentId());
        } catch (ResponseStatusException ex) {
            batch.pause(ex.getStatusCode().value() == 503 ? Reason.ROUTE_UNAVAILABLE : Reason.AGENT_UNAVAILABLE);
            return;
        }
        if (!batch.getRuntimeFingerprint().equals(fingerprint(prepared.plan()))) {
            batch.pause(Reason.POLICY_CHANGED);
            return;
        }
        WorkerCapacity slot;
        try {
            slot = outbound.capacityFor(tenant, prepared.plan());
        } catch (ResponseStatusException busy) {
            if (busy.getStatusCode().value() == 409) return;
            throw busy;
        }
        var quote = wallet.quote(tenant);
        if (quote.rate() != batch.getRatePerMinuteMinor() || quote.seconds() != batch.getMaxCallSeconds()
                || !quote.currency().equals(batch.getCurrency())) {
            batch.pause(Reason.POLICY_CHANGED);
            return;
        }
        if (summary(batch).remainingBudgetMinor() < quote.amount()) {
            batch.pause(Reason.BUDGET);
            return;
        }
        var item = waiting.get();
        var call = outbound.admit("batch." + item.getId(), item.request(batch.getAgentId()), prepared, slot, quote);
        item.admit(call.getId());
        batch.admit();
    }

    @Transactional
    public boolean flagOverdue(UUID tenant, UUID id) {
        tenants.findByIdForUpdate(tenant).orElseThrow(this::missing);
        var batch = batches.findLockedByTenantIdAndId(tenant, id).orElseThrow(this::missing);
        if (batch.getStatus() != Status.RUNNING || !holds.existsByWallet_TenantIdAndSettledAtIsNull(tenant)) return false;
        batch.pause(Reason.RECONCILIATION);
        return true;
    }

    @Transactional
    public void pauseIfWaiting(UUID tenant, UUID id, Reason reason) {
        tenants.findByIdForUpdate(tenant).orElseThrow(this::missing);
        var batch = batches.findLockedByTenantIdAndId(tenant, id).orElseThrow(this::missing);
        if ((batch.getStatus() == Status.RUNNING || batch.getStatus() == Status.QUEUED)
                && !holds.existsByWallet_TenantIdAndSettledAtIsNull(tenant)) batch.pause(reason);
    }
}
