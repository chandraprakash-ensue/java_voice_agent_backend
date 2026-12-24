package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.dto.CallHistory.*;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.ZoneOffset;
import java.util.UUID;

@Repository
public class CallHistoryQueries {
    private final NamedParameterJdbcTemplate sql;

    public CallHistoryQueries(NamedParameterJdbcTemplate sql) {
        this.sql = sql;
    }

    private static final String COLUMNS = """
            SELECT c.id AS call_id, c.agent_id, a.title AS agent_title, c.call_sid, c.from_number, c.to_number,
                   c.customer_name, c.company_name, c.direction, c.status, c.started_at, c.answered_at, c.ended_at,
                   c.created_at, c.duration_seconds, c.turn_count, c.avg_response_seconds, c.avg_route_ms,
                   c.outcome, c.failure_reason,
                   (SELECT r.id FROM voice_agent_platform.call_recordings r WHERE r.call_id=c.id
                    AND r.deleted_at IS NULL AND r.status='AVAILABLE' ORDER BY r.created_at,r.id LIMIT 1) AS recording_id
            """;
    private static final String SOURCE = """
             FROM voice_agent_platform.call_logs c JOIN voice_agent_platform.agents a
             ON a.id=c.agent_id AND a.tenant_id=c.tenant_id
             WHERE c.tenant_id=:tenant AND c.deleted_at IS NULL
            """;

    public Entry detail(UUID tenant, UUID id) {
        var params = new MapSqlParameterSource("tenant", tenant).addValue("id", id);
        return sql.query(COLUMNS + SOURCE + " AND c.id=:id", params, new DataClassRowMapper<>(Entry.class))
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public Page<Entry> list(UUID tenant, Filters filters, Pageable page) {
        var params = new MapSqlParameterSource("tenant", tenant);
        String source = filter(filters, params);
        long count = sql.queryForObject("SELECT count(*) " + source, params, Long.class);
        params.addValue("limit", page.getPageSize()).addValue("offset", page.getOffset());
        var rows = sql.query(COLUMNS + source + " ORDER BY coalesce(c.started_at,c.created_at) DESC,c.id DESC LIMIT :limit OFFSET :offset",
                params, new DataClassRowMapper<>(Entry.class));
        return new PageImpl<>(rows, page, count);
    }

    public Summary summary(UUID tenant, Filters filters) {
        var params = new MapSqlParameterSource("tenant", tenant);
        String query = """
                SELECT count(*) AS total_calls, count(*) FILTER (WHERE c.status='COMPLETED') AS completed_calls,
                  count(*) FILTER (WHERE c.answered_at IS NOT NULL OR c.status IN ('CONNECTED','COMPLETED')) AS connected_calls,
                  count(*) FILTER (WHERE c.status IN ('FAILED','NOT_CONNECTED','BUSY','NO_ANSWER','CANCELED')) AS failed_calls,
                  coalesce(sum(c.duration_seconds),0) AS total_duration_seconds, avg(c.duration_seconds) AS average_duration_seconds,
                  avg(c.avg_response_seconds) AS average_response_seconds, avg(c.avg_route_ms) AS average_route_ms
                """;
        return sql.queryForObject(query + filter(filters, params), params, new DataClassRowMapper<>(Summary.class));
    }

    private String filter(Filters f, MapSqlParameterSource params) {
        if (f.fromDate() != null && f.toDate() != null && f.fromDate().isAfter(f.toDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid date range");
        }
        StringBuilder condition = new StringBuilder(SOURCE);
        if (f.agentId() != null) {
            condition.append(" AND c.agent_id=:agent");
            params.addValue("agent", f.agentId());
        }
        if (f.status() != null) {
            condition.append(" AND c.status=:status");
            params.addValue("status", f.status().name());
        }
        if (f.direction() != null) {
            condition.append(" AND c.direction=:direction");
            params.addValue("direction", f.direction().name());
        }
        if (f.fromDate() != null) {
            condition.append(" AND coalesce(c.started_at,c.created_at)>=:start");
            params.addValue("start", Timestamp.from(f.fromDate().atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        if (f.toDate() != null) {
            condition.append(" AND coalesce(c.started_at,c.created_at)<:end");
            params.addValue("end", Timestamp.from(f.toDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
        }
        if (f.search() != null && !f.search().isBlank()) {
            condition.append(" AND strpos(lower(concat_ws(' ',c.customer_name,c.company_name,c.from_number,c.to_number,c.call_sid)),lower(:search))>0");
            params.addValue("search", f.search().trim());
        }
        return condition.toString();
    }
}
