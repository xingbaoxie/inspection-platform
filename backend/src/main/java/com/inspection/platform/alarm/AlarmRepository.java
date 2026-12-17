package com.inspection.platform.alarm;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AlarmRepository extends JpaRepository<AlarmEntity, String>, JpaSpecificationExecutor<AlarmEntity> {
  java.util.List<AlarmEntity> findByDetectionRunIdInOrderByCreatedAtAsc(java.util.List<String> ids);

  @org.springframework.data.jpa.repository.Query("select count(a) from AlarmEntity a where a.detectionRunId in "
      + "(select r.id from DetectionRunEntity r, RobotInspectionImageEntity i where r.imageId=i.id "
      + "and r.sourceType='ROUTE_SNAPSHOT' and i.executionId=:executionId)")
  long countForExecution(@org.springframework.data.repository.query.Param("executionId") String executionId);

  boolean existsByFindingKey(String findingKey);

  long countByDetectionRunId(String detectionRunId);
}
