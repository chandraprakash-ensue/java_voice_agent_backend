package com.calling.agent_server.call.service;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;

@Component
public class CallObjectStore implements AutoCloseable {
    private static final int MAX_ARCHIVE_BYTES = 8 * 1024 * 1024;
    private final JsonMapper json = JsonMapper.builder().build();
    private final S3Client client;
    private final S3Presigner presigner;
    private final int ttl;

    public CallObjectStore(@Value("${RECORDING_S3_ENDPOINT:}") String endpoint,
                           @Value("${RECORDING_S3_REGION:}") String region,
                           @Value("${RECORDING_S3_ACCESS_KEY:}") String accessKey,
                           @Value("${RECORDING_S3_SECRET_KEY:}") String secretKey,
                           @Value("${PLAYBACK_TTL_SECONDS:120}") int ttl) {
        this.ttl = ttl;
        if (endpoint.isBlank() || region.isBlank() || accessKey.isBlank() || secretKey.isBlank()) {
            client = null;
            presigner = null;
            return;
        }
        URI uri = URI.create(endpoint);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("The S3 endpoint must be a trusted HTTPS URL");
        }
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        var config = S3Configuration.builder().pathStyleAccessEnabled(true).checksumValidationEnabled(false).build();
        presigner = S3Presigner.builder().endpointOverride(uri).region(Region.of(region))
                .credentialsProvider(credentials).serviceConfiguration(config).build();
        client = S3Client.builder().endpointOverride(uri).region(Region.of(region))
                .credentialsProvider(credentials).serviceConfiguration(config)
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(3))
                        .socketTimeout(Duration.ofSeconds(10)))
                .overrideConfiguration(options -> options.apiCallTimeout(Duration.ofSeconds(15)))
                .build();
    }

    public int ttl() {
        return ttl;
    }

    public String playbackUrl(String bucket, String key) {
        if (presigner == null || ttl < 1 || ttl > 300) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Playback storage unavailable");
        }
        var request = GetObjectRequest.builder().bucket(bucket).key(key).build();
        try {
            return presigner.presignGetObject(builder -> builder.getObjectRequest(request)
                    .signatureDuration(Duration.ofSeconds(ttl))).url().toExternalForm();
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Playback unavailable");
        }
    }

    public JsonNode readArchive(String bucket, String key) {
        if (client == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Archive storage unavailable");
        }
        try (var input = client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build())) {
            byte[] data = input.readNBytes(MAX_ARCHIVE_BYTES + 1);
            if (data.length > MAX_ARCHIVE_BYTES) {
                input.abort();
                throw new IOException("Archive too large");
            }
            return json.readTree(data);
        } catch (IOException | RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Call archive unavailable");
        }
    }

    @PreDestroy
    @Override
    public void close() {
        if (client != null) client.close();
        if (presigner != null) presigner.close();
    }
}
