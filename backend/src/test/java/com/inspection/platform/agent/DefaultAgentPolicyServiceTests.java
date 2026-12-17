package com.inspection.platform.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.inspection.platform.agent.domain.AgentEnums;
import com.inspection.platform.agent.policy.DefaultAgentPolicyService;
import com.inspection.platform.data.DataStoreService;
import com.inspection.platform.user.PermissionService;
import org.junit.jupiter.api.Test;

class DefaultAgentPolicyServiceTests {
  private final DefaultAgentPolicyService policy = new DefaultAgentPolicyService(org.mockito.Mockito.mock(PermissionService.class), null);

  @Test
  void deniesUnknownActionsAndRequiresApprovalForWhitelistedActionsWithNullUser() {
    assertThat(policy.evaluate(AgentEnums.ActionType.CREATE_WORK_ORDER_DRAFT, null).decision())
      .isEqualTo(AgentEnums.PolicyDecisionType.REQUIRE_APPROVAL);
    assertThat(policy.evaluate(AgentEnums.ActionType.PUSH_NOTIFICATION, null).decision())
      .isEqualTo(AgentEnums.PolicyDecisionType.REQUIRE_APPROVAL);
    assertThat(policy.evaluate(AgentEnums.ActionType.ROBOT_MANUAL_CONTROL, null).decision())
      .isEqualTo(AgentEnums.PolicyDecisionType.DENY);
  }
}
