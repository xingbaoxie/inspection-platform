package com.inspection.platform.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "user_preferences")
public class UserPreferenceEntity {
  @Id
  @Column(name = "user_id")
  private String userId;

  @Column(name = "notify_alarm", nullable = false)
  private boolean notifyAlarm = true;

  @Column(name = "notify_task", nullable = false)
  private boolean notifyTask = true;

  @Column(name = "notify_system", nullable = false)
  private boolean notifySystem = true;

  @Column(name = "sidebar_collapsed", nullable = false)
  private boolean sidebarCollapsed;

  public String getUserId() {
    return userId;
  }

  public void setUserId(String userId) {
    this.userId = userId;
  }

  public boolean isNotifyAlarm() {
    return notifyAlarm;
  }

  public void setNotifyAlarm(boolean notifyAlarm) {
    this.notifyAlarm = notifyAlarm;
  }

  public boolean isNotifyTask() {
    return notifyTask;
  }

  public void setNotifyTask(boolean notifyTask) {
    this.notifyTask = notifyTask;
  }

  public boolean isNotifySystem() {
    return notifySystem;
  }

  public void setNotifySystem(boolean notifySystem) {
    this.notifySystem = notifySystem;
  }

  public boolean isSidebarCollapsed() {
    return sidebarCollapsed;
  }

  public void setSidebarCollapsed(boolean sidebarCollapsed) {
    this.sidebarCollapsed = sidebarCollapsed;
  }
}
