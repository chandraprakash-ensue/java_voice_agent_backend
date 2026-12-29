package com.calling.agent_server.call.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record InitiateCallRequest(
        @NotNull UUID agentId,
        @NotNull @Pattern(regexp = "\\+[1-9][0-9]{1,14}") String toNumber,
        @Size(max = 200) String customerName,
        @Size(max = 200) String companyName
) {}
