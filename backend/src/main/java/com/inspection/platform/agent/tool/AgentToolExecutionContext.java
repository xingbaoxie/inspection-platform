package com.inspection.platform.agent.tool;

import com.inspection.platform.user.UserEntity;

public record AgentToolExecutionContext(String caseId, String runId, UserEntity user) {
}
