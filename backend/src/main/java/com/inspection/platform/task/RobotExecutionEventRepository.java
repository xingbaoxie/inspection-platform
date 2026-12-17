package com.inspection.platform.task;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RobotExecutionEventRepository extends JpaRepository<RobotExecutionEventEntity, String> {
  Optional<RobotExecutionEventEntity> findByRobotIdAndSequence(String robotId, long sequence);
  java.util.List<RobotExecutionEventEntity> findByExecutionIdOrderBySequenceAsc(String executionId);
  Optional<RobotExecutionEventEntity> findByEventId(String eventId);
}
