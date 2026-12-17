package com.inspection.platform.user;

public record UserPreferencesDto(
  boolean notifyAlarm,
  boolean notifyTask,
  boolean notifySystem,
  boolean sidebarCollapsed
) {
  public static UserPreferencesDto from(UserPreferenceEntity entity) {
    return new UserPreferencesDto(
      entity.isNotifyAlarm(),
      entity.isNotifyTask(),
      entity.isNotifySystem(),
      entity.isSidebarCollapsed()
    );
  }
}
