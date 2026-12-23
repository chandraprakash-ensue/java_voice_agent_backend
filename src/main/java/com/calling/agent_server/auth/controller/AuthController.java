package com.calling.agent_server.auth.controller;

import com.calling.agent_server.auth.dto.LoginRequest;
import com.calling.agent_server.auth.dto.LoginResponse;
import com.calling.agent_server.auth.dto.RegisterRequest;
import com.calling.agent_server.auth.dto.RegisterResponse;
import com.calling.agent_server.auth.service.AuthService;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {
    private final AuthService authSerivce;
    public AuthController(AuthService authService){
        this.authSerivce = authService;
    }

    @PostMapping("/register")
    @Operation(summary = "Register a tenant and tenant administrator")
    @ApiResponse(responseCode = "201", description = "Tenant and administrator created", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Request validation failed",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Email already registered",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request
            ) {
        RegisterResponse response = authSerivce.register(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate and obtain a JWT access token")
    @ApiResponse(responseCode = "200", description = "Authentication successful", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Request validation failed",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Invalid credentials or account unavailable",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
            ) {
        return ResponseEntity.ok(
                authSerivce.login(request)
        );
    }

    @GetMapping("/me")
    @Operation(summary = "Get the authenticated user's ID",
            description = "Returns an object containing userId. Requires a JWT with the identity scope.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    @ApiResponse(responseCode = "200", description = "Authenticated user ID", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required", content = @Content)
    @ApiResponse(responseCode = "403", description = "Identity scope required", content = @Content)
    public ResponseEntity<Map<String, String>> me(
            @Parameter(hidden = true)
            @AuthenticationPrincipal Jwt jwt
    ) {
        return ResponseEntity.ok(
                Map.of("userId", jwt.getSubject())
        );
    }
}
