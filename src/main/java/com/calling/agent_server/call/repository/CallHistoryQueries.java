package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.dto.CallHistory.Entry;
import com.calling.agent_server.call.dto.CallHistory.Filters;
import com.calling.agent_server.call.dto.CallHistory.Summary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface CallHistoryQueries {
    Entry detail(UUID tenant, UUID id);

    Page<Entry> list(UUID tenant, Filters filters, Pageable page);

    Summary summary(UUID tenant, Filters filters);
}
