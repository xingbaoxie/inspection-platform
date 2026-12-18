package com.inspection.platform.robot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.inspection.platform.common.ApiException;
import com.inspection.platform.security.CurrentUser;
import com.inspection.platform.user.Permission;
import com.inspection.platform.user.PermissionService;
import com.inspection.platform.user.UserEntity;
import org.junit.jupiter.api.Test;

class RobotConnectionControllerTests {
  private final CurrentUser current = mock(CurrentUser.class);
  private final PermissionService permissions = mock(PermissionService.class);
  private final RobotBridgeIdMapper ids = mock(RobotBridgeIdMapper.class);
  private final UserEntity operator = mock(UserEntity.class);
  private final RobotConnectionController controller = new RobotConnectionController(
      current, permissions, ids, "unit", new RobotEndpoint(null, ids, "", "http://user:secret@robot.local:18086/preview.jpg?key=hidden"));

  @Test
  void onlyReturnsMappedIdentityAndHostOfConfiguredDevice() {
    when(current.get()).thenReturn(operator);
    when(ids.toBridgeId("unit")).thenReturn("device");
    var response = controller.connection("unit");
    verify(permissions).require(operator, Permission.ROBOT_MANAGE);
    verify(permissions).requireAdmin(operator);
    assertEquals("no-store", response.getHeaders().getCacheControl());
    assertEquals(new RobotConnectionController.Connection("device", "robot.local"), response.getBody().data());
    assertThrows(ApiException.class, () -> controller.connection("unknown"));
  }

  @Test
  void nonAdminCannotReadMapping() {
    when(current.get()).thenReturn(operator);
    doThrow(new SecurityException()).when(permissions).requireAdmin(operator);
    assertThrows(SecurityException.class, () -> controller.connection("unit"));
    verifyNoInteractions(ids);
  }
}
