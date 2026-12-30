package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.dto.CallHistory.Entry;
import com.calling.agent_server.call.dto.CallHistory.Filters;
import com.calling.agent_server.call.dto.CallHistory.Summary;
import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.entity.CallRecording;
import com.calling.agent_server.call.enums.CallRecordingStatus;
import com.calling.agent_server.call.enums.CallStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.*;
import org.hibernate.query.criteria.JpaSubQuery;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.UUID;

public class CallHistoryQueriesImpl implements CallHistoryQueries {
    private final EntityManager entityManager;
    private final CriteriaBuilder cb;

    public CallHistoryQueriesImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
        this.cb = entityManager.getCriteriaBuilder();
    }

    @Override
    public Entry detail(UUID tenant, UUID id) {
        var query = cb.createQuery(Entry.class);
        var call = query.from(CallLog.class);
        selectEntry(query, call);
        query.where(visible(call, tenant), cb.equal(call.get("id"), id));
        return entityManager.createQuery(query).getResultStream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Override
    public Page<Entry> list(UUID tenant, Filters filters, Pageable page) {
        var query = cb.createQuery(Entry.class);
        var call = query.from(CallLog.class);
        selectEntry(query, call);
        query.where(matching(call, tenant, filters));
        query.orderBy(cb.desc(callTime(call)), cb.desc(call.get("id")));
        var entries = entityManager.createQuery(query)
                .setFirstResult(Math.toIntExact(page.getOffset()))
                .setMaxResults(page.getPageSize())
                .getResultList();

        var count = cb.createQuery(Long.class);
        var counted = count.from(CallLog.class);
        count.select(cb.count(counted)).where(matching(counted, tenant, filters));
        return new PageImpl<>(entries, page, entityManager.createQuery(count).getSingleResult());
    }

    @Override
    public Summary summary(UUID tenant, Filters filters) {
        var query = cb.createQuery(Summary.class);
        var call = query.from(CallLog.class);
        var status = call.<CallStatus>get("status");
        var completed = cb.equal(status, CallStatus.COMPLETED);
        var connected = cb.or(cb.isNotNull(call.get("answeredAt")), status.in(CallStatus.CONNECTED, CallStatus.COMPLETED));
        var failed = status.in(CallStatus.FAILED, CallStatus.NOT_CONNECTED, CallStatus.BUSY,
                CallStatus.NO_ANSWER, CallStatus.CANCELED);
        query.select(cb.construct(Summary.class,
                cb.count(call), countWhen(completed), countWhen(connected), countWhen(failed),
                cb.coalesce(cb.sum(call.<BigDecimal>get("durationSeconds")), BigDecimal.ZERO),
                average(call.get("durationSeconds")), average(call.get("avgResponseSeconds")),
                average(call.get("avgRouteMs"))));
        query.where(matching(call, tenant, filters));
        return entityManager.createQuery(query).getSingleResult();
    }

    private Expression<Long> countWhen(Predicate condition) {
        return cb.count(cb.<Long>selectCase().when(condition, 1L).otherwise(cb.nullLiteral(Long.class)));
    }

    private Expression<BigDecimal> average(Expression<BigDecimal> value) {
        // JPA AVG returns Double. Numeric division preserves PostgreSQL's decimal precision.
        return cb.quot(cb.sum(value), cb.nullif(cb.count(value), 0L)).as(BigDecimal.class);
    }

    private void selectEntry(CriteriaQuery<Entry> query, Root<CallLog> call) {
        // Hibernate supports an ordered scalar subquery, so a page needs no per-call recording queries.
        var first = (JpaSubQuery<UUID>) query.subquery(UUID.class);
        var recording = first.from(CallRecording.class);
        first.select(recording.get("id"))
                .where(cb.equal(recording.get("callLog"), call),
                        cb.isNull(recording.get("deletedAt")),
                        cb.equal(recording.get("status"), CallRecordingStatus.AVAILABLE))
                .orderBy(cb.asc(recording.get("createdAt")), cb.asc(recording.get("id")))
                .fetch(1);
        var hold = ((org.hibernate.query.criteria.JpaRoot<CallLog>) call)
                .join(com.calling.agent_server.wallet.entity.WalletHold.class, JoinType.LEFT);
        hold.on(cb.equal(hold.get("call"), call),
                cb.equal(hold.get("wallet").get("tenantId"), call.get("tenant").get("id")));
        var wallet = hold.join("wallet", JoinType.LEFT);
        query.select(cb.construct(Entry.class, call.get("id"), call.get("agent").get("id"),
                call.get("agent").get("title"), call.get("callSid"), call.get("fromNumber"), call.get("toNumber"),
                call.get("customerName"), call.get("companyName"), call.get("direction").cast(String.class),
                call.get("status").cast(String.class), call.get("startedAt"), call.get("answeredAt"),
                call.get("endedAt"), call.get("createdAt"), call.get("durationSeconds"), call.get("turnCount"),
                call.get("avgResponseSeconds"), call.get("avgRouteMs"), call.get("outcome"),
                call.get("failureReason"), first, wallet.get("currency"), hold.get("amountMinor"),
                hold.get("chargedMinor"), hold.get("ratePerMinuteMinor"), hold.get("maxSeconds")));
    }

    private Predicate visible(Root<CallLog> call, UUID tenant) {
        return cb.and(cb.equal(call.get("tenant").get("id"), tenant),
                cb.equal(call.get("agent").get("tenant").get("id"), tenant),
                cb.isNull(call.get("deletedAt")));
    }

    private Expression<Instant> callTime(Root<CallLog> call) {
        return cb.coalesce(call.get("startedAt"), call.get("createdAt"));
    }

    private Predicate matching(Root<CallLog> call, UUID tenant, Filters filters) {
        if (filters.fromDate() != null && filters.toDate() != null && filters.fromDate().isAfter(filters.toDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid date range");
        }
        var conditions = new ArrayList<Predicate>();
        conditions.add(visible(call, tenant));
        if (filters.agentId() != null) {
            conditions.add(cb.equal(call.get("agent").get("id"), filters.agentId()));
        }
        if (filters.status() != null) {
            conditions.add(cb.equal(call.get("status"), filters.status()));
        }
        if (filters.direction() != null) {
            conditions.add(cb.equal(call.get("direction"), filters.direction()));
        }
        if (filters.fromDate() != null) {
            conditions.add(cb.greaterThanOrEqualTo(callTime(call),
                    filters.fromDate().atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        if (filters.toDate() != null) {
            conditions.add(cb.lessThan(callTime(call),
                    filters.toDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        if (filters.search() != null && !filters.search().isBlank()) {
            var text = cb.function("concat_ws", String.class, cb.literal(" "), call.get("customerName"),
                    call.get("companyName"), call.get("fromNumber"), call.get("toNumber"), call.get("callSid"));
            conditions.add(cb.gt(cb.locate(cb.lower(text), cb.lower(cb.literal(filters.search().trim()))), 0));
        }
        return cb.and(conditions.toArray(Predicate[]::new));
    }
}
