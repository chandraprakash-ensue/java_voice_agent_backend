package com.calling.agent_server.call.repository;

import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.agent.repository.AgentRepository;
import com.calling.agent_server.call.dto.CallHistory.Filters;
import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.entity.CallRecording;
import com.calling.agent_server.call.entity.CallTranscriptLine;
import com.calling.agent_server.call.entity.CallTurn;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.enums.CallRecordingStatus;
import com.calling.agent_server.call.enums.CallStatus;
import com.calling.agent_server.call.enums.CallTranscriptRole;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CallHistoryRepositoryIntegrationTest extends PostgresIntegrationTest {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AgentRepository agentRepository;
    @Autowired private CallLogRepository callLogRepository;
    @Autowired private CallTurnRepository turnRepository;
    @Autowired private CallTranscriptLineRepository transcriptRepository;
    @Autowired private CallRecordingRepository recordingRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void persistsCallHistoryWithExactDecimalJsonAndTimestampValues() {
        Agent agent = createAgent();
        CallLog callLog = new CallLog(agent, CallDirection.OUTBOUND);
        assertThat(callLog.getStatus()).isEqualTo(CallStatus.QUEUED);
        assertThat(callLog.getTurnCount()).isZero();
        assertThat(callLog.getMetadata().isEmpty()).isTrue();

        Instant startedAt = Instant.parse("2026-12-01T10:00:00Z");
        BigDecimal duration = new BigDecimal("123.1234567890123456789");
        BigDecimal response = new BigDecimal("0.000123456789");
        BigDecimal route = new BigDecimal("15.123456789");
        callLog.setCallSid("call-" + UUID.randomUUID());
        callLog.setFromNumber("+919000000001");
        callLog.setToNumber("+919000000002");
        callLog.setCustomerName("Test customer");
        callLog.setCompanyName("Test company");
        callLog.setStatus(CallStatus.COMPLETED);
        callLog.setStartedAt(startedAt);
        callLog.setAnsweredAt(startedAt.plusSeconds(1));
        callLog.setEndedAt(startedAt.plusSeconds(123));
        callLog.setDurationSeconds(duration);
        callLog.setAvgResponseSeconds(response);
        callLog.setAvgRouteMs(route);
        callLog.setTurnCount(2);
        callLog.setOutcome("Test outcome");
        callLog.setMetadata(JsonNodeFactory.instance.objectNode().put("source", "test"));
        callLog.setCallJsonBucket("test-bucket");
        callLog.setCallJsonStorageKey("metadata.json");
        callLogRepository.saveAndFlush(callLog);

        CallTurn laterTurn = new CallTurn(callLog, 2);
        turnRepository.save(laterTurn);
        CallTurn turn = new CallTurn(callLog, 1);
        turn.setUserText("Hello");
        turn.setAgentText("Welcome");
        turn.setIntent("greeting");
        turn.setNodeBefore("start");
        turn.setNodeAfter("greeting");
        turn.setResponseSeconds(response);
        turn.setRouteMs(route);
        turn.setInterrupted(true);
        turnRepository.saveAndFlush(turn);

        CallTranscriptLine laterLine = new CallTranscriptLine(callLog, 2, CallTranscriptRole.AGENT, "Welcome");
        transcriptRepository.save(laterLine);
        CallTranscriptLine line = new CallTranscriptLine(callLog, 1, CallTranscriptRole.USER, "Hello");
        line.setOffsetMs(5000000000L);
        transcriptRepository.saveAndFlush(line);

        CallRecording recording = new CallRecording(callLog);
        assertThat(recording.getStatus()).isEqualTo(CallRecordingStatus.PENDING);
        recording.setRecordingSid("recording-" + UUID.randomUUID());
        recording.setStorageBucket("test-bucket");
        recording.setStorageKey("recording.wav");
        recording.setContentType("audio/wav");
        recording.setSizeBytes(5000000000L);
        recording.setDurationSeconds(duration);
        recording.setStatus(CallRecordingStatus.AVAILABLE);
        recordingRepository.saveAndFlush(recording);
        entityManager.clear();

        UUID tenantId = agent.getTenant().getId();
        CallLog stored = callLogRepository.findByIdAndTenant_IdAndDeletedAtIsNull(callLog.getId(), tenantId).orElseThrow();
        assertThat(stored.getAgent().getId()).isEqualTo(agent.getId());
        assertThat(stored.getTenant().getId()).isEqualTo(tenantId);
        assertThat(stored.getDirection()).isEqualTo(CallDirection.OUTBOUND);
        assertThat(stored.getStatus()).isEqualTo(CallStatus.COMPLETED);
        assertThat(stored.getCallSid()).isEqualTo(callLog.getCallSid());
        assertThat(stored.getStartedAt()).isEqualTo(startedAt);
        assertThat(stored.getEndedAt()).isEqualTo(callLog.getEndedAt());
        assertThat(stored.getDurationSeconds()).isEqualByComparingTo(duration);
        assertThat(stored.getAvgResponseSeconds()).isEqualByComparingTo(response);
        assertThat(stored.getAvgRouteMs()).isEqualByComparingTo(route);
        assertThat(stored.getMetadata()).isEqualTo(callLog.getMetadata());
        assertThat(stored.getCallJsonStorageKey()).isEqualTo("metadata.json");
        assertThat(stored.getCreatedAt()).isNotNull();
        assertThat(stored.getUpdatedAt()).isAfterOrEqualTo(stored.getCreatedAt());
        assertThat(stored.getDeletedAt()).isNull();

        var turns = turnRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderByTurnIndexAsc(callLog.getId(), tenantId);
        assertThat(turns).extracting(CallTurn::getTurnIndex).containsExactly(1, 2);
        assertThat(turns.get(0).getResponseSeconds()).isEqualByComparingTo(response);
        assertThat(turns.get(0).getRouteMs()).isEqualByComparingTo(route);
        assertThat(turns.get(0).isInterrupted()).isTrue();
        assertThat(turns.get(1).getUserText()).isEmpty();
        assertThat(turns.get(1).getAgentText()).isEmpty();
        assertThat(turns.get(0).getCreatedAt()).isNotNull();

        var lines = transcriptRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderBySeqAsc(callLog.getId(), tenantId);
        assertThat(lines).extracting(CallTranscriptLine::getSeq).containsExactly(1, 2);
        assertThat(lines.get(0).getRole()).isEqualTo(CallTranscriptRole.USER);
        assertThat(lines.get(0).getContent()).isEqualTo("Hello");
        assertThat(lines.get(0).getOffsetMs()).isEqualTo(5000000000L);
        assertThat(lines.get(1).getCreatedAt()).isNotNull();

        CallRecording storedRecording = recordingRepository.findByIdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(recording.getId(), tenantId).orElseThrow();
        assertThat(storedRecording.getCallLog().getId()).isEqualTo(callLog.getId());
        assertThat(storedRecording.getDurationSeconds()).isEqualByComparingTo(duration);
        assertThat(storedRecording.getSizeBytes()).isEqualTo(5000000000L);
        assertThat(storedRecording.getStatus()).isEqualTo(CallRecordingStatus.AVAILABLE);
        assertThat(storedRecording.getStorageKey()).isEqualTo("recording.wav");
        assertThat(storedRecording.getUpdatedAt()).isAfterOrEqualTo(storedRecording.getCreatedAt());

        var filters = new Filters(agent.getId(), CallStatus.COMPLETED, CallDirection.OUTBOUND,
                LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-01"), "CUSTOMER Test");
        var history = callLogRepository.list(tenantId, filters, PageRequest.of(0, 1));
        assertThat(history.getTotalElements()).isEqualTo(1);
        var entry = history.getContent().get(0);
        assertThat(entry.recordingId()).isEqualTo(recording.getId());
        assertThat(entry.status()).isEqualTo("COMPLETED");
        assertThat(entry.direction()).isEqualTo("OUTBOUND");
        assertThat(callLogRepository.detail(tenantId, callLog.getId())).isEqualTo(entry);
        var summary = callLogRepository.summary(tenantId, filters);
        assertThat(summary.averageDurationSeconds()).isEqualByComparingTo(duration);
        assertThat(summary.averageResponseSeconds()).isEqualByComparingTo(response);
        assertThat(summary.averageRouteMs()).isEqualByComparingTo(route);
        assertThat(summary.connectedCalls()).isOne();
    }

    @Test
    void tenantScopedQueriesExcludeOtherTenantsAndSoftDeletedHistory() {
        Agent agent = createAgent();
        Agent otherAgent = createAgent();
        UUID tenantId = agent.getTenant().getId();
        UUID otherTenantId = otherAgent.getTenant().getId();
        CallLog call = callLogRepository.saveAndFlush(new CallLog(agent, CallDirection.INBOUND));
        CallLog otherCall = callLogRepository.saveAndFlush(new CallLog(otherAgent, CallDirection.INBOUND));
        CallTurn turn = turnRepository.saveAndFlush(new CallTurn(call, 1));
        CallTranscriptLine line = transcriptRepository.saveAndFlush(new CallTranscriptLine(call, 1, CallTranscriptRole.AGENT, "Text"));
        CallRecording recording = recordingRepository.saveAndFlush(new CallRecording(call));
        CallRecording alreadyDeleted = recordingRepository.saveAndFlush(new CallRecording(call));
        alreadyDeleted.markDeleted();
        recordingRepository.saveAndFlush(alreadyDeleted);

        assertThat(callLogRepository.findAllByTenant_IdAndDeletedAtIsNull(tenantId, PageRequest.of(0, 1)).getTotalElements()).isEqualTo(1);
        assertThat(callLogRepository.findAllByTenant_IdAndAgent_IdAndDeletedAtIsNull(tenantId, otherAgent.getId(), PageRequest.of(0, 1))).isEmpty();
        assertThat(callLogRepository.findByIdAndTenant_IdAndDeletedAtIsNull(otherCall.getId(), tenantId)).isEmpty();
        assertThat(callLogRepository.findByIdAndTenant_IdAndDeletedAtIsNull(call.getId(), null)).isEmpty();
        assertThat(turnRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderByTurnIndexAsc(call.getId(), otherTenantId)).isEmpty();
        assertThat(transcriptRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderBySeqAsc(call.getId(), otherTenantId)).isEmpty();
        assertThat(recordingRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(call.getId(), otherTenantId)).isEmpty();
        assertThat(recordingRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(call.getId(), tenantId))
                .extracting(CallRecording::getId).containsExactly(recording.getId());
        assertThat(recordingRepository.findByIdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(alreadyDeleted.getId(), tenantId)).isEmpty();

        agent.markDeleted();
        agentRepository.saveAndFlush(agent);
        assertThat(callLogRepository.findByIdAndTenant_IdAndDeletedAtIsNull(call.getId(), tenantId)).isPresent();

        call.markDeleted();
        callLogRepository.saveAndFlush(call);
        entityManager.clear();
        assertThat(callLogRepository.findByIdAndTenant_IdAndDeletedAtIsNull(call.getId(), tenantId)).isEmpty();
        assertThat(callLogRepository.findAllByTenant_IdAndDeletedAtIsNull(tenantId, PageRequest.of(0, 1)).getTotalElements()).isZero();
        var all = new Filters(null, null, null, null, null, null);
        assertThat(callLogRepository.list(tenantId, all, PageRequest.of(0, 1))).isEmpty();
        assertThat(callLogRepository.summary(tenantId, all).totalCalls()).isZero();
        assertThat(callLogRepository.summary(otherTenantId, all).totalCalls()).isOne();
        assertThat(turnRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderByTurnIndexAsc(call.getId(), tenantId)).isEmpty();
        assertThat(transcriptRepository.findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderBySeqAsc(call.getId(), tenantId)).isEmpty();
        assertThat(recordingRepository.findByIdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(recording.getId(), tenantId)).isEmpty();

        assertThat(callLogRepository.findById(call.getId()).orElseThrow().getDeletedAt()).isNotNull();
        assertThat(turnRepository.findById(turn.getId())).isPresent();
        assertThat(transcriptRepository.findById(line.getId())).isPresent();
        assertThat(recordingRepository.findById(recording.getId()).orElseThrow().getDeletedAt()).isNull();
        assertThat(recordingRepository.findById(alreadyDeleted.getId()).orElseThrow().getDeletedAt()).isNotNull();
    }

    @Test
    void databaseRejectsCallReferencingAnotherTenantsAgent() {
        Agent agent = createAgent();
        Tenant otherTenant = tenantRepository.saveAndFlush(new Tenant("Other tenant", null));

        CallLog invalid = new CallLog(agent, CallDirection.INBOUND);
        ReflectionTestUtils.setField(invalid, "tenant", otherTenant);
        assertThatThrownBy(() -> callLogRepository.saveAndFlush(invalid))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(exception -> assertSqlState(exception, "23503"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"turn", "transcript"})
    void databaseRejectsDuplicateConversationPositions(String kind) {
        CallLog call = callLogRepository.saveAndFlush(new CallLog(createAgent(), CallDirection.INBOUND));
        if (kind.equals("turn")) {
            turnRepository.saveAndFlush(new CallTurn(call, 1));
            assertThatThrownBy(() -> turnRepository.saveAndFlush(new CallTurn(call, 1)))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .satisfies(exception -> assertSqlState(exception, "23505"));
        } else {
            transcriptRepository.saveAndFlush(new CallTranscriptLine(call, 1, CallTranscriptRole.USER, "First"));
            assertThatThrownBy(() -> transcriptRepository.saveAndFlush(new CallTranscriptLine(call, 1, CallTranscriptRole.AGENT, "Second")))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .satisfies(exception -> assertSqlState(exception, "23505"));
        }
    }

    @Test
    void databaseRequiresStorageLocationForAvailableRecordings() {
        CallLog call = callLogRepository.saveAndFlush(new CallLog(createAgent(), CallDirection.OUTBOUND));
        CallRecording recording = new CallRecording(call);
        recording.setStatus(CallRecordingStatus.AVAILABLE);

        assertThatThrownBy(() -> recordingRepository.saveAndFlush(recording))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(exception -> assertSqlState(exception, "23514"));
    }

    @Test
    void databaseRequiresObjectMetadata() {
        CallLog call = new CallLog(createAgent(), CallDirection.OUTBOUND);
        call.setMetadata(JsonNodeFactory.instance.arrayNode());

        assertThatThrownBy(() -> callLogRepository.saveAndFlush(call))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(exception -> assertSqlState(exception, "23514"));
    }

    private Agent createAgent() {
        Tenant tenant = tenantRepository.save(new Tenant("Test tenant", null));
        User creator = userRepository.save(new User(tenant, "Test creator", UUID.randomUUID() + "@example.test", "unused", null));
        Agent agent = new Agent();
        agent.setTenant(tenant);
        agent.setCreatedBy(creator);
        agent.setTitle("Test agent");
        agent.setSystemPrompt("Prompt");
        agent.setOpeningMessage("Hello");
        agent.setStatus(AgentStatus.DRAFT);
        agent.setSettings(JsonNodeFactory.instance.objectNode());
        return agentRepository.saveAndFlush(agent);
    }

    private void assertSqlState(Throwable exception, String state) {
        assertThat(((DataIntegrityViolationException) exception).getMostSpecificCause())
                .isInstanceOfSatisfying(SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo(state));
    }
}
