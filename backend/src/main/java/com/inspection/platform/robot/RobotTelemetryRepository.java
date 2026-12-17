package com.inspection.platform.robot;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RobotTelemetryRepository extends JpaRepository<RobotTelemetryEntity, String> {
}
