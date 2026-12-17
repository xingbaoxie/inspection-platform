package com.inspection.platform.agent.action;

import com.inspection.platform.agent.domain.AgentActionEntity;
import com.inspection.platform.agent.domain.AgentEnums;
import com.inspection.platform.user.UserEntity;
import java.util.Map;

public interface AgentActionHandler {
  boolean supports(AgentEnums.ActionType type);
  Map<String, Object> execute(AgentActionEntity action, UserEntity user);
}
