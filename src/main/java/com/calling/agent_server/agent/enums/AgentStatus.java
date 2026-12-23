package com.calling.agent_server.agent.enums;

public enum AgentStatus {
    DRAFT,
    PUBLISHED,
    ARCHIVED;

    public boolean canTransitionTo(AgentStatus target) {
        return switch (this) {
            case DRAFT -> target == PUBLISHED || target == ARCHIVED;
            case PUBLISHED -> target == DRAFT || target == ARCHIVED;
            case ARCHIVED -> target == DRAFT;
        };
    }
}
