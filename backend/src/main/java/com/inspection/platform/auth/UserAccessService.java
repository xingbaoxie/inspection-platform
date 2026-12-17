package com.inspection.platform.auth;

import com.inspection.platform.auth.AuthDtos.MeResponse;
import com.inspection.platform.robot.RobotProperties;
import com.inspection.platform.rbac.RbacService;
import com.inspection.platform.user.PermissionService;
import com.inspection.platform.user.UserDto;
import com.inspection.platform.user.UserEntity;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class UserAccessService {
  private final PermissionService permissionService;
  private final RobotProperties robotProperties;
  private final RbacService rbac;

  public UserAccessService(
    PermissionService permissionService,
    RobotProperties robotProperties, RbacService rbac
  ) {
    this.permissionService = permissionService;
    this.robotProperties = robotProperties;
    this.rbac = rbac;
  }

  public MeResponse me(UserEntity user) {
    var grants = permissionService.permissionValuesFor(user);
    return new MeResponse(
      UserDto.from(user),
      permissionService.rolesFor(user.getId()),
      grants,
      rbac.visibleMenus(grants),
      Map.of(),
      features()
    );
  }

  private Map<String, Object> features() {
    Map<String, Object> features = new LinkedHashMap<>();
    features.put("robotRegistration", robotProperties.isAllowRegistration());
    features.put("agentEnabled", true);
    return features;
  }
}
