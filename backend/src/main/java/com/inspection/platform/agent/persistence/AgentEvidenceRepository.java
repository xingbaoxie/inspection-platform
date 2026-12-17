package com.inspection.platform.agent.persistence;

import com.inspection.platform.agent.domain.AgentEvidenceEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentEvidenceRepository extends JpaRepository<AgentEvidenceEntity, String> {
  List<AgentEvidenceEntity> findByRunIdOrderByCreatedAtAsc(String runId);
}
