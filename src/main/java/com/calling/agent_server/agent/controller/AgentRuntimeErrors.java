package com.calling.agent_server.agent.controller;

import com.calling.agent_server.call.controller.CallHistoryController;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = {AgentController.class, CallHistoryController.class})
public class AgentRuntimeErrors {
    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail error(ResponseStatusException exception) {
        return exception.getBody();
    }
}
