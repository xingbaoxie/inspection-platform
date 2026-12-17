package com.inspection.platform.agent.persistence;

import com.inspection.platform.agent.domain.AgentActionExecutionClaimEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentActionExecutionClaimRepository extends JpaRepository<AgentActionExecutionClaimEntity, String> {
  Optional<AgentActionExecutionClaimEntity> findByIdempotencyKey(String idempotencyKey);
}
