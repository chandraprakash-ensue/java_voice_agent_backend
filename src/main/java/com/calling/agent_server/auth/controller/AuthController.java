package com.calling.agent_server.auth.controller;

import com.calling.agent_server.auth.dto.LoginRequest;
import com.calling.agent_server.auth.dto.LoginResponse;
import com.calling.agent_server.auth.dto.RegisterRequest;
import com.calling.agent_server.auth.dto.RegisterResponse;
import com.calling.agent_server.auth.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService authSerivce;
    public AuthController(AuthService authService){
        this.authSerivce = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request
            ) {
        RegisterResponse response = authSerivce.register(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
            ) {
        return ResponseEntity.ok(
                authSerivce.login(request)
        );
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, String>> me(
            @AuthenticationPrincipal Jwt jwt
    ) {
        return ResponseEntity.ok(
                Map.of("userId", jwt.getSubject())
        );
    }
}
