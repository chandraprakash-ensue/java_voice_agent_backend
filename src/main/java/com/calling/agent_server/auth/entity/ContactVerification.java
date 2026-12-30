package com.calling.agent_server.auth.entity;

import jakarta.persistence.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "contact_verifications")
public class ContactVerification {
    @Id private UUID userId;
    private String emailHash;
    private Instant emailSentAt;
    private int emailAttempts;
    private String smsSid;
    private Instant smsSentAt;
    private int smsAttempts;

    protected ContactVerification() {}
    public ContactVerification(UUID id) { userId = id; }
    public String getEmailHash() { return emailHash; }
    public String getSmsSid() { return smsSid; }

    public void checkCooldown(boolean email, Instant now) {
        var sent = email ? emailSentAt : smsSentAt;
        if (sent != null && sent.plusSeconds(60).isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Wait one minute before resending");
        }
    }

    public void sentEmail(String hash, Instant now) {
        emailHash = hash;
        emailSentAt = now;
        emailAttempts = 0;
    }

    public void sentSms(String sid, Instant now) {
        smsSid = sid;
        smsSentAt = now;
        smsAttempts = 0;
    }

    public boolean tryCode(boolean email, Instant now) {
        var sent = email ? emailSentAt : smsSentAt;
        if (sent == null || !sent.plusSeconds(600).isAfter(now) || (email ? emailAttempts : smsAttempts) >= 5) return false;
        if (email) emailAttempts++;
        else smsAttempts++;
        return true;
    }

    public void consume(boolean email) {
        if (email) { emailHash = null; emailSentAt = null; }
        else { smsSid = null; smsSentAt = null; }
    }
}
