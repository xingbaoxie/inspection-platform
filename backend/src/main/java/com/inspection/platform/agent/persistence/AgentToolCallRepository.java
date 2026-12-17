package com.inspection.platform.agent.persistence;

import com.inspection.platform.agent.domain.AgentToolCallEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentToolCallRepository extends JpaRepository<AgentToolCallEntity, String> {
  List<AgentToolCallEntity> findByRunIdOrderByCreatedAtAsc(String runId);

  boolean existsByRunIdAndToolNameAndArgumentsHashAndStatus(String runId, String toolName, String argumentsHash, com.inspection.platform.agent.domain.AgentEnums.ToolCallStatus status);
}
