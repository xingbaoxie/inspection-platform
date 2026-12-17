package com.inspection.platform.agent.policy;

import com.inspection.platform.agent.domain.AgentCaseEntity;
import com.inspection.platform.agent.domain.AgentEvidenceEntity;
import com.inspection.platform.agent.domain.AgentRunEntity;
import com.inspection.platform.agent.planner.ActionProposal;
import com.inspection.platform.user.UserEntity;
import java.util.List;

public record AgentPolicyContext(
  UserEntity user,
  AgentCaseEntity agentCase,
  AgentRunEntity run,
  ActionProposal proposal,
  List<AgentEvidenceEntity> evidence,
  boolean autoExecutionEnabled
) {
  public AgentPolicyContext {
    evidence = evidence == null ? List.of() : List.copyOf(evidence);
  }
}
