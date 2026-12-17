package com.inspection.platform.task;

public enum TaskExecutionControlCommandStatus {
  PENDING_SEND,
  SENDING,
  QUEUED,
  ACKED,
  RECONCILING,
  CONFIRMED,
  FAILED;
}
