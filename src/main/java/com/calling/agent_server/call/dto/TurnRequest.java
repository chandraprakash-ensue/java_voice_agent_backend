package com.calling.agent_server.call.dto;

import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;

public record TurnRequest(
        String userText, String agentText, String intent, String nodeBefore, String nodeAfter,
        @PositiveOrZero BigDecimal responseSeconds, @PositiveOrZero BigDecimal routeMs, Boolean interrupted
) {}
