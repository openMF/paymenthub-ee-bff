package org.apache.fineract.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.apache.fineract.organisation.office.Office;
import org.apache.fineract.organisation.role.RoleRepository;
import org.apache.fineract.organisation.user.AppUser;
import org.apache.fineract.organisation.user.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * PHEE-513: GET /users and /user/{id} returned every user's bcrypt password hash. PHEE-513: PUT /user/{id} saved
 * the body as the whole user, so it wiped the office, set omitted flags to false and re-encoded the password on every
 * call (a round-tripped GET body stored a hash of the hash).
 */
class UsersApiTest {

    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuuJ1K8yJ0n6C2m0d8gYkqzVQ5ZfV0m1e";

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();
    private MockMvc mvc;
    private UsersApi apiUnderTest;
    private AppUser alice;
    private Office office;

    @BeforeEach
    void setUp() {
        UsersApi api = new UsersApi();
        ReflectionTestUtils.setField(api, "appuserRepository", users);
        ReflectionTestUtils.setField(api, "passwordEncoder", encoder);
        ReflectionTestUtils.setField(api, "roleRepository", mock(RoleRepository.class));
        apiUnderTest = api;
        mvc = MockMvcBuilders.standaloneSetup(api).build();

        office = new Office();
        alice = new AppUser();
        alice.setId(7L);
        alice.setUsername("alice");
        alice.setFirstname("Alice");
        alice.setPassword(HASH);
        alice.setEnabled(true);
        alice.setAccountNonLocked(true);
        alice.setOffice(office);
        when(users.findById(7L)).thenReturn(Optional.of(alice));
        when(users.findById(8L)).thenReturn(Optional.empty());
        when(users.findAll()).thenReturn(List.of(alice));
    }

    @Test
    void neitherUserEndpointReturnsThePasswordHash() throws Exception {
        String all = mvc.perform(get("/api/v1/users")).andReturn().getResponse().getContentAsString();
        String one = mvc.perform(get("/api/v1/user/7")).andReturn().getResponse().getContentAsString();

        assertThat(all).contains("\"username\":\"alice\"").doesNotContain("password\"").doesNotContain(HASH);
        assertThat(one).contains("\"username\":\"alice\"").doesNotContain("password\"").doesNotContain(HASH);
    }

    @Test
    void theEntityItselfNeverSerialisesItsPasswordButStillReadsOne() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        assertThat(mapper.writeValueAsString(alice)).doesNotContain(HASH).doesNotContain("\"password\"");
        assertThat(mapper.readValue("{\"username\":\"bob\",\"password\":\"secret\"}", AppUser.class).getPassword()).isEqualTo("secret");
    }

    @Test
    void anUnknownUserIs404NotA500() throws Exception {
        assertThat(mvc.perform(get("/api/v1/user/8")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(json(put("/api/v1/user/8"), "{\"firstname\":\"X\"}")).andReturn().getResponse().getStatus())
                .isEqualTo(404);
    }

    @Test
    void anUpdateOfOneFieldKeepsTheOfficeTheFlagsAndThePassword() throws Exception {
        MockHttpServletResponse response = mvc.perform(json(put("/api/v1/user/7"), "{\"firstname\":\"Alicia\"}")).andReturn()
                .getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        AppUser saved = saved();
        assertThat(saved.getFirstname()).isEqualTo("Alicia");
        assertThat(saved.getUsername()).isEqualTo("alice");
        assertThat(saved.getOffice()).isSameAs(office);
        assertThat(saved.isEnabled()).isTrue();
        assertThat(saved.isAccountNonLocked()).isTrue();
        assertThat(saved.getPassword()).isEqualTo(HASH);
    }

    @Test
    void aGivenPasswordIsEncodedOnce() throws Exception {
        mvc.perform(json(put("/api/v1/user/7"), "{\"password\":\"n3w-pass\"}"));

        AppUser saved = saved();
        assertThat(saved.getPassword()).isNotEqualTo(HASH).startsWith("$2a$");
        assertThat(encoder.matches("n3w-pass", saved.getPassword())).isTrue();
        assertThat(saved.getLastTimePasswordUpdated()).isNotNull();
    }

    @Test
    void aGetBodySentBackAsAnUpdateChangesNothingAndKeepsThePassword() throws Exception {
        String body = mvc.perform(get("/api/v1/user/7")).andReturn().getResponse().getContentAsString();
        // reject unknown fields, as the application's ObjectMapper does
        MockMvc strict = MockMvcBuilders.standaloneSetup(apiUnderTest).setMessageConverters(
                new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(new ObjectMapper())).build();

        assertThat(strict.perform(json(put("/api/v1/user/7"), body)).andReturn().getResponse().getStatus()).isEqualTo(200);
        AppUser saved = saved();
        assertThat(saved.getPassword()).isEqualTo(HASH);
        assertThat(saved.getFirstname()).isEqualTo("Alice");
        assertThat(saved.getOffice()).isSameAs(office);
    }

    @Test
    void anUpdateRejectsABlankRequiredField() throws Exception {
        MockHttpServletResponse response = mvc.perform(json(put("/api/v1/user/7"), "{\"username\":\"\",\"email\":\" \"}")).andReturn()
                .getResponse();

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).isEqualTo("Blank: username, email");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void aCreateNeedsTheRequiredFieldsAndNamesTheMissingOnes() throws Exception {
        MockHttpServletResponse rejected = mvc.perform(json(post("/api/v1/user"), "{\"username\":\"bob\"}")).andReturn().getResponse();
        assertThat(rejected.getStatus()).isEqualTo(400);
        assertThat(rejected.getContentAsString()).isEqualTo("Missing: password, email, firstname, lastname");
        verify(users, never()).saveAndFlush(any());

        assertThat(mvc.perform(json(post("/api/v1/user"),
                "{\"username\":\"bob\",\"password\":\"pw\",\"email\":\"b@x\",\"firstname\":\"B\",\"lastname\":\"O\",\"enabled\":true}"))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        AppUser created = saved();
        assertThat(created.getUsername()).isEqualTo("bob");
        assertThat(created.isEnabled()).isTrue();
        assertThat(encoder.matches("pw", created.getPassword())).isTrue();
    }

    @Test
    void anExistingUsernameIsAConflict() throws Exception {
        when(users.findAppUserByName("alice")).thenReturn(alice);

        assertThat(mvc.perform(json(post("/api/v1/user"),
                "{\"username\":\"alice\",\"password\":\"pw\",\"email\":\"a@x\",\"firstname\":\"A\",\"lastname\":\"L\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(409);
    }

    private AppUser saved() {
        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(users).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
