package com.calling.agent_server.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Component
public class VerificationDelivery {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json;
    private final String resendKey, sender, account, token, service;

    public VerificationDelivery(JsonMapper json, @Value("${RESEND_API_KEY:}") String resendKey,
            @Value("${RESEND_FROM_EMAIL:}") String sender, @Value("${TWILIO_ACCOUNT_SID:}") String account,
            @Value("${TWILIO_AUTH_TOKEN:}") String token, @Value("${TWILIO_VERIFY_SERVICE_SID:}") String service) {
        this.json = json;
        this.resendKey = resendKey;
        this.sender = sender;
        this.account = account;
        this.token = token;
        this.service = service;
    }

    public void email(String address, String code) {
        if (resendKey.isBlank() || sender.isBlank()) throw unavailable();
        String body = json.writeValueAsString(Map.of("from", sender, "to", List.of(address),
                "subject", "Verify your Voice Platform email",
                "text", "Your verification code is " + code + ". It expires in 10 minutes."));
        if (send("https://api.resend.com/emails", "Bearer " + resendKey, "application/json", body) == null) throw unavailable();
    }

    public String sms(String phone) {
        var result = verify("Verifications", "To=" + encode(phone) + "&Channel=sms");
        if (result == null || !result.path("sid").asText().matches("VE[a-fA-F0-9]{32}")) throw unavailable();
        return result.path("sid").asText();
    }

    public boolean checkSms(String sid, String code) {
        var result = verify("VerificationCheck", "VerificationSid=" + encode(sid) + "&Code=" + encode(code));
        return result != null && "approved".equals(result.path("status").asText());
    }

    private tools.jackson.databind.JsonNode verify(String path, String data) {
        if (account.isBlank() || token.isBlank() || !service.matches("VA[a-fA-F0-9]{32}")) throw unavailable();
        String credentials = Base64.getEncoder().encodeToString((account + ":" + token).getBytes(StandardCharsets.UTF_8));
        return send("https://verify.twilio.com/v2/Services/" + service + "/" + path,
                "Basic " + credentials, "application/x-www-form-urlencoded", data);
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private tools.jackson.databind.JsonNode send(String url, String auth, String type, String body) {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Authorization", auth).header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Wait before retrying");
            if (response.statusCode() == 404 || response.statusCode() == 400) return null;
            if (response.statusCode() / 100 != 2) throw unavailable();
            return json.readTree(response.body());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Verification delivery unavailable");
    }
}
