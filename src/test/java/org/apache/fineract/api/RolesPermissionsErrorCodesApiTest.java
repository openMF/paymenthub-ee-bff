package org.apache.fineract.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Optional;
import org.apache.fineract.operations.ErrorCode;
import org.apache.fineract.operations.ErrorCodeRepository;
import org.apache.fineract.organisation.permission.Permission;
import org.apache.fineract.organisation.permission.PermissionRepository;
import org.apache.fineract.organisation.role.Role;
import org.apache.fineract.organisation.role.RoleRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** PHEE-513: updates replaced whole entities, and unknown ids were 500s (Optional.get()). */
class RolesPermissionsErrorCodesApiTest {

    @Test
    void aRoleUpdateChangesOnlyTheFieldsGivenAndKeepsItsPermissions() throws Exception {
        RoleRepository roles = mock(RoleRepository.class);
        Role role = new Role();
        role.setId(3L);
        role.setName("Admin");
        role.setDescription("all rights");
        role.setDisabled(false);
        Permission permission = new Permission();
        role.setPermissions(List.of(permission));
        when(roles.findById(3L)).thenReturn(Optional.of(role));
        RolesApi api = new RolesApi();
        ReflectionTestUtils.setField(api, "roleRepository", roles);
        ReflectionTestUtils.setField(api, "permissionRepository", mock(PermissionRepository.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

        int status = mvc.perform(put("/api/v1/role/3").contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"ops\"}"))
                .andReturn().getResponse().getStatus();

        assertThat(status).isEqualTo(200);
        verify(roles).saveAndFlush(role);
        assertThat(role.getName()).isEqualTo("Admin");
        assertThat(role.getDescription()).isEqualTo("ops");
        assertThat(role.getDisabled()).isFalse();
        assertThat(role.getPermissions()).containsExactly(permission);
        assertThat(mvc.perform(get("/api/v1/role/4")).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void aPermissionUpdateChangesOnlyTheFieldsGiven() throws Exception {
        PermissionRepository permissions = mock(PermissionRepository.class);
        Permission permission = new Permission();
        permission.setId(5L);
        permission.setCode("READ_TRANSFER");
        permission.setGrouping("transfers");
        permission.setCanMakerChecker(true);
        when(permissions.findById(5L)).thenReturn(Optional.of(permission));
        PermissionsApi api = new PermissionsApi();
        ReflectionTestUtils.setField(api, "permissionRepository", permissions);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

        mvc.perform(put("/api/v1/permission/5").contentType(MediaType.APPLICATION_JSON).content("{\"actionName\":\"READ\"}"));

        verify(permissions).saveAndFlush(permission);
        assertThat(permission.getCode()).isEqualTo("READ_TRANSFER");
        assertThat(permission.getGrouping()).isEqualTo("transfers");
        assertThat(permission.getActionName()).isEqualTo("READ");
        assertThat(permission.isCanMakerChecker()).isTrue();
        assertThat(mvc.perform(get("/api/v1/permission/6")).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void anUnknownErrorCodeIs404AndAnUpdateDoesNotCreateIt() throws Exception {
        ErrorCodeRepository codes = mock(ErrorCodeRepository.class);
        when(codes.findById(9L)).thenReturn(Optional.empty());
        when(codes.existsById(9L)).thenReturn(false);
        ErrorCodesCRUDApi api = new ErrorCodesCRUDApi();
        ReflectionTestUtils.setField(api, "errorCodesRepository", codes);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

        assertThat(mvc.perform(get("/api/v1/errorcode/9")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(delete("/api/v1/errorcode/9")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(put("/api/v1/errorcode/9").contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn()
                .getResponse().getStatus()).isEqualTo(404);
        verify(codes, never()).save(ArgumentMatchers.any(ErrorCode.class));
        verify(codes, never()).deleteById(9L);
    }

    @Test
    void aRoleCreateNeedsANameAndADescriptionAndIgnoresUsersInTheBody() throws Exception {
        RoleRepository roles = mock(RoleRepository.class);
        RolesApi api = new RolesApi();
        ReflectionTestUtils.setField(api, "roleRepository", roles);
        ReflectionTestUtils.setField(api, "permissionRepository", mock(PermissionRepository.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

        var rejected = mvc.perform(post("/api/v1/role").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"ops\"}")).andReturn()
                .getResponse();
        assertThat(rejected.getStatus()).isEqualTo(400);
        assertThat(rejected.getContentAsString()).isEqualTo("Missing: description");

        mvc.perform(post("/api/v1/role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"ops\",\"description\":\"d\",\"appUsers\":[{\"username\":\"x\",\"password\":\"p\"}]}"));
        ArgumentCaptor<Role> saved = ArgumentCaptor.forClass(Role.class);
        verify(roles).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getDisabled()).isFalse();
        assertThat(saved.getValue().getAppusers()).isNull();
    }

    @Test
    void renamingARoleToAnotherRolesNameIsAConflict() throws Exception {
        RoleRepository roles = mock(RoleRepository.class);
        Role role = new Role();
        role.setName("ops");
        when(roles.findById(3L)).thenReturn(Optional.of(role));
        when(roles.getRoleByName("Admin")).thenReturn(new Role());
        RolesApi api = new RolesApi();
        ReflectionTestUtils.setField(api, "roleRepository", roles);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

        assertThat(mvc.perform(put("/api/v1/role/3").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Admin\"}")).andReturn()
                .getResponse().getStatus()).isEqualTo(409);
        verify(roles, never()).saveAndFlush(ArgumentMatchers.any(Role.class));
    }

    @Test
    void aPermissionCreateNeedsACode() throws Exception {
        PermissionRepository permissions = mock(PermissionRepository.class);
        PermissionsApi api = new PermissionsApi();
        ReflectionTestUtils.setField(api, "permissionRepository", permissions);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(api).build();

        assertThat(mvc.perform(post("/api/v1/permission").contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse()
                .getStatus()).isEqualTo(400);
        verify(permissions, never()).saveAndFlush(ArgumentMatchers.any(Permission.class));
    }
}
