package com.inspection.platform.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inspection.platform.user.Permission;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RbacIntegrationTests {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;

  @Test
  void provisioningUsesRolesAndRevocationAppliesToExistingAccessTokens() throws Exception {
    String admin = login("admin", "Aa123456");
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String role = data(ok(post("/api/v1/roles"), admin,
        Map.of("name", "巡检计划", "code", "PLAN_" + suffix))).path("role").path("id").asText();
    data(ok(put("/api/v1/roles/" + role + "/permissions"), admin, Map.of("permissions", List.of("task:create"))));
    String username = "staff_" + suffix;
    String user = data(ok(post("/api/v1/users"), admin, Map.of("username", username, "password", "TestPass123",
        "displayName", "联调账号", "roleIds", List.of(role, "VIEWER")))).path("user").path("id").asText();
    String token = login(username, "TestPass123");
    var session = data(ok(get("/api/v1/auth/me"), token, null));
    assertThat(session.path("permissions").toString()).contains("task:create", "page:tasks", "workorder:view-all");
    assertThat(session.path("menus").toString()).contains("/tasks").doesNotContain("/permissions");
    assertThat(data(ok(get("/api/v1/users/" + user + "/access"), admin, null))
        .path("sources").path("task:create").get(0).asText()).isEqualTo("巡检计划");
    mvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    mvc.perform(delete("/api/v1/roles/" + role).header("Authorization", "Bearer " + admin)).andExpect(status().isConflict());

    ok(put("/api/v1/users/" + user + "/roles"), admin, Map.of("roleIds", List.of(role)));
    ok(put("/api/v1/roles/" + role + "/permissions"), admin, Map.of("permissions", List.of()));
    session = data(ok(get("/api/v1/auth/me"), token, null));
    assertThat(session.path("permissions").size()).isZero();
    assertThat(session.path("menus").size()).isZero();
    mvc.perform(get("/api/v1/tasks").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    mvc.perform(patch("/api/v1/users/user_admin/enabled").header("Authorization", "Bearer " + admin)
        .contentType("application/json").content("{\"enabled\":false}")).andExpect(status().isConflict());

    ok(post("/api/v1/users/" + user + "/password-reset"), admin, Map.of("password", "NewPass123"));
    mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    assertThat(login(username, "NewPass123")).isNotBlank();
    ok(put("/api/v1/users/" + user + "/roles"), admin, Map.of("roleIds", List.of()));
    ok(delete("/api/v1/roles/" + role), admin, null);
    ok(patch("/api/v1/users/" + user + "/enabled"), admin, Map.of("enabled", false));
    var audit = data(ok(get("/api/v1/rbac/audit-events"), admin, null)).toString();
    assertThat(audit).contains("USER_PASSWORD_RESET", "ROLE_GRANTS").doesNotContain("TestPass123", "NewPass123");
    assertThat(data(ok(get("/api/v1/auth/me"), admin, null)).path("permissions").size())
        .isEqualTo(Permission.values().length);
  }

  @Test
  void standalonePermissionPageIsRemovedButRoleGrantCatalogRemains() throws Exception {
    String admin = login("admin", "Aa123456");
    var session = data(ok(get("/api/v1/auth/me"), admin, null));
    assertThat(session.path("menus").toString()).contains("/users", "/roles", "/menus").doesNotContain("/permissions");
    assertThat(session.path("permissions").toString()).contains("user:manage", "page:roles").doesNotContain("page:permissions");
    assertThat(data(ok(get("/api/v1/menus/routes"), admin, null)).toString()).doesNotContain("page:permissions");
    assertThat(data(ok(get("/api/v1/permissions"), admin, null)).toString()).contains("task:view").doesNotContain("page:permissions");
  }

  @Test
  void hidingMenusDoesNotRevokePageGrantsAndRegistrationStaysClosed() throws Exception {
    String admin = login("admin", "Aa123456");
    String token = login("viewer", "Aa123456");
    var body = Map.of("name", "巡检记录", "parentId", "data", "icon", "Document", "routeKey", "records",
        "sortOrder", 13, "visible", false);
    try {
      ok(patch("/api/v1/menus/records"), admin, body);
      var session = data(ok(get("/api/v1/auth/me"), token, null));
      assertThat(session.path("menus").toString()).doesNotContain("/records");
      assertThat(session.path("permissions").toString()).contains("page:records");
      ok(get("/api/v1/records"), token, null);
      mvc.perform(delete("/api/v1/menus/users").header("Authorization", "Bearer " + admin)).andExpect(status().isConflict());
      mvc.perform(post("/api/v1/auth/register").contentType("application/json").content("{}")).andExpect(status().isForbidden());
      mvc.perform(post("/api/v1/auth/sms/send").contentType("application/json")
          .content("{\"purpose\":\"REGISTER\",\"phone\":\"13800000333\"}")).andExpect(status().isForbidden());
    } finally {
      ok(patch("/api/v1/menus/records"), admin, Map.of("name", "巡检记录", "parentId", "data", "icon", "Document",
          "routeKey", "records", "sortOrder", 11, "visible", true));
    }
  }

  private String login(String username, String password) throws Exception {
    return data(ok(post("/api/v1/auth/login"), null, Map.of("username", username, "password", password))).path("token").asText();
  }

  private ResultActions ok(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
    if (token != null) request.header("Authorization", "Bearer " + token);
    if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
    return mvc.perform(request).andExpect(status().isOk());
  }

  private JsonNode data(ResultActions result) throws Exception {
    return json.readTree(result.andReturn().getResponse().getContentAsByteArray()).path("data");
  }
}
