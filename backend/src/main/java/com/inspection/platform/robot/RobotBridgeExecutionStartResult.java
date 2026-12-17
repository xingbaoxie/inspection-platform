package com.inspection.platform.robot;

public record RobotBridgeExecutionStartResult(boolean accepted, String commandId, String state, String executionId) {}
