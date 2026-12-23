package com.calling.agent_server.agent.controller;

import com.calling.agent_server.agent.dto.AgentResponse;
import com.calling.agent_server.agent.dto.CreateAgentRequest;
import com.calling.agent_server.agent.service.AgentService;

import com.calling.agent_server.common.dto.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agents")
@Tag(
        name = "Agents",
        description = "APIs for managing tenant voice agents"
)
@SecurityRequirement(name = "bearerAuth")
public class AgentController {

    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @PostMapping
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Operation(
            summary = "Create an agent",
            description = """
                    Creates a new voice agent for the authenticated tenant.
                    Only tenant administrators of active tenants can
                    create agents. Newly created agents have DRAFT status.
                    """,
            requestBody =
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    implementation = CreateAgentRequest.class
                            ),
                            examples = @ExampleObject(
                                    name = "Create Sales Agent",
                                    value = """
                                            {
                                              "title": "Sales Assistant",
                                              "systemPrompt": "You are a professional sales assistant.",
                                              "openingMessage": "Hello! How can I help you?",
                                              "settings": {
                                                "language": "en-IN"
                                              }
                                            }
                                            """
                            )
                    )
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Agent created successfully",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(
                                    implementation = AgentResponse.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid request or agent settings",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ProblemDetail.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Missing or invalid JWT token",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Insufficient permissions or inactive tenant",
                    content = @Content
            )
    })
    public ResponseEntity<AgentResponse> createAgent(
            @Valid @RequestBody CreateAgentRequest request,
            @Parameter(hidden = true) Authentication authentication
    ) {

        AgentResponse response =
                agentService.createAgent(request, authentication);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @GetMapping
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Operation(
            summary = "Get my tenant's agents",
            description = """
                Retrieves a paginated list of agents
                belonging to the authenticated tenant.
                Only tenant administrators can access this endpoint.
                """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Agents retrieved successfully",
                    useReturnTypeSchema = true
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid pagination parameters"
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Missing or invalid JWT token",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Access denied",
                    content = @Content
            )
    })
    public ResponseEntity<PageResponse<AgentResponse>> getMyAgents(

            @Parameter(description = "Page number", example = "0")
            @RequestParam(defaultValue = "0") int page,

            @Parameter(description = "Page size", example = "20")
            @RequestParam(defaultValue = "20") int size,

            @Parameter(hidden = true)
            Authentication authentication
    ) {

        return ResponseEntity.ok(
                agentService.getMyAgents(
                        authentication,
                        page,
                        size
                )
        );
    }
}