package com.calling.agent_server.auth.controller;

import com.calling.agent_server.auth.service.ContactVerificationService;
import com.calling.agent_server.auth.service.ContactVerificationService.Channel;
import com.calling.agent_server.auth.service.ContactVerificationService.Progress;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth/verification")
@PreAuthorize("hasRole('TENANT_ADMIN')")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class ContactVerificationController {
    private final ContactVerificationService service;

    public ContactVerificationController(ContactVerificationService service) {
        this.service = service;
    }

    @PostMapping("/{channel}/send")
    public Progress send(Authentication auth, @PathVariable Channel channel) {
        return service.send(auth, channel);
    }

    @PostMapping("/{channel}/confirm")
    public Progress confirm(Authentication auth, @PathVariable Channel channel, @Valid @RequestBody Code body) {
        return service.confirm(auth, channel, body.code());
    }

    public record Code(@NotBlank @Pattern(regexp = "[0-9]{4,10}") String code) {}
}
