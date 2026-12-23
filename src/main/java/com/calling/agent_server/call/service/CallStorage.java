package com.calling.agent_server.call.service;

import com.calling.agent_server.call.entity.CallLog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class CallStorage {
    private final String bucket;

    public CallStorage(@Value("${app.calls.bucket:${RECORDING_S3_BUCKET:}}") String bucket) {
        this.bucket = bucket;
    }

    public void validateRecording(CallLog call, String sid, String requestedBucket, String key) {
        if (sid == null || !sid.matches("RE[0-9a-fA-F]{32}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid recording SID");
        }
        validate(call, requestedBucket, key, "recordings/" + sid + ".wav");
    }

    public void validateJson(CallLog call, String requestedBucket, String key) {
        validate(call, requestedBucket, key, "call.json");
    }

    private void validate(CallLog call, String requestedBucket, String key, String filename) {
        String expected = "tenants/" + call.getTenant().getId() + "/agents/" + call.getAgent().getId()
                + "/calls/" + call.getId() + "/" + filename;
        if (bucket.isBlank() || !bucket.equals(requestedBucket) || !expected.equals(key)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid call storage reference");
        }
    }
}
