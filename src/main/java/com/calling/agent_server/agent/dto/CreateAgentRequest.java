package com.calling.agent_server.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;


public record CreateAgentRequest(

        @NotBlank(message = "Title is required")
        @Size(max = 150)
        String title,

        @NotBlank(message = "System prompt is required")
        String systemPrompt,

        @NotBlank(message = "Opening message is required")
        String openingMessage,

        JsonNode settings

) {}
