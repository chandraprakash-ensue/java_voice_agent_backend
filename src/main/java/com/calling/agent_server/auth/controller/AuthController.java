package com.calling.agent_server.auth.controller;

import com.calling.agent_server.auth.dto.LoginRequest;
import com.calling.agent_server.auth.dto.LoginResponse;
import com.calling.agent_server.auth.dto.RegisterRequest;
import com.calling.agent_server.auth.dto.RegisterResponse;
import com.calling.agent_server.auth.service.AuthService;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {
    private static final String REFRESH_COOKIE = "refresh_token";
    public static final String CSRF_HEADER = "X-CSRF-Protection";
    private final AuthService authSerivce;
    private final boolean secureCookie;

    public AuthController(AuthService authService, @Value("${app.auth.cookie-secure:true}") boolean secureCookie) {
        this.authSerivce = authService;
        this.secureCookie = secureCookie;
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

    @PostMapping(value = "/login", consumes = {MediaType.APPLICATION_JSON_VALUE, "application/*+json"})
    @Operation(summary = "Start a login session and obtain a JWT access token")
    @ApiResponse(responseCode = "200", description = "Authentication successful", useReturnTypeSchema = true,
            headers = @Header(name = HttpHeaders.SET_COOKIE, description = "Sets the HttpOnly refresh_token cookie"))
    @ApiResponse(responseCode = "400", description = "Request validation failed",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Invalid credentials or account unavailable",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
            ) {
        return sessionResponse(authSerivce.loginWithSession(request));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate the refresh cookie and obtain a new JWT",
            description = "Send the refresh_token cookie automatically and set X-CSRF-Protection to 1.")
    @ApiResponse(responseCode = "200", description = "Refresh successful", useReturnTypeSchema = true,
            headers = @Header(name = HttpHeaders.SET_COOKIE, description = "Replaces the HttpOnly refresh_token cookie"))
    @ApiResponse(responseCode = "401", description = "Refresh token missing, invalid, expired, revoked or reused",
            content = @Content)
    @ApiResponse(responseCode = "403", description = "Missing CSRF header or untrusted browser origin", content = @Content)
    public ResponseEntity<LoginResponse> refresh(
            @Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) String token,
            @Parameter(required = true, description = "Send the value 1")
            @RequestHeader(name = CSRF_HEADER, required = false) String csrf) {
        verifyCsrfHeader(csrf);
        return authSerivce.refresh(token).map(this::sessionResponse)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .cacheControl(CacheControl.noStore())
                        .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO)).build());
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke the login session and clear its refresh cookie",
            description = "Set X-CSRF-Protection to 1. Repeated requests are safe. Existing access JWTs expire normally.")
    @ApiResponse(responseCode = "204", description = "Refresh cookie cleared", content = @Content,
            headers = @Header(name = HttpHeaders.SET_COOKIE, description = "Clears the HttpOnly refresh_token cookie"))
    @ApiResponse(responseCode = "403", description = "Missing CSRF header or untrusted browser origin", content = @Content)
    public ResponseEntity<Void> logout(
            @Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) String token,
            @Parameter(required = true, description = "Send the value 1")
            @RequestHeader(name = CSRF_HEADER, required = false) String csrf) {
        verifyCsrfHeader(csrf);
        authSerivce.logout(token);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO)).build();
    }

    private void verifyCsrfHeader(String csrf) {
        if (!"1".equals(csrf)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Required CSRF header missing or invalid");
        }
    }

    private ResponseEntity<LoginResponse> sessionResponse(AuthService.SessionLogin login) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, refreshCookie(login.refreshToken(), login.cookieAge()))
                .body(login.response());
    }

    private String refreshCookie(String value, Duration age) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true).secure(secureCookie).sameSite("Lax").path("/api/v1/auth")
                .maxAge(age).build().toString();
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
