package com.inspection.platform.agent.persistence;

import com.inspection.platform.agent.domain.AgentHumanQuestionEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentHumanQuestionRepository extends JpaRepository<AgentHumanQuestionEntity, String> {
  Optional<AgentHumanQuestionEntity> findByIdAndRunId(String id, String runId);
}
