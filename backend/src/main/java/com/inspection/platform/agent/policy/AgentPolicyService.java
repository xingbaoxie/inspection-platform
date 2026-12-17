package com.inspection.platform.agent.policy;

import com.inspection.platform.agent.domain.AgentEnums;
import com.inspection.platform.agent.planner.ActionProposal;
import com.inspection.platform.user.UserEntity;

public interface AgentPolicyService {
  AgentPolicyDecision evaluate(AgentPolicyContext context);

  default AgentPolicyDecision evaluate(AgentEnums.ActionType type, UserEntity user) {
    return evaluate(new AgentPolicyContext(user, null, null, new ActionProposal(type.name(), "兼容动作", "兼容策略评估", java.util.Map.of(), java.util.List.of(), 1), java.util.List.of(), true));
  }
}
