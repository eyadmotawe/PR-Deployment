package com.prdeploy.organization;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@AutoConfigureMockMvc
class OrganizationControllerTest {

    private static final AtomicLong SEQ = new AtomicLong(10_000L);

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserService userService;

    @Autowired
    private OrganizationService organizationService;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
    }

    private User createUser(String prefix) {
        long id = SEQ.incrementAndGet();
        return userService.registerUser(
                id,
                prefix + "-" + id,
                prefix + " " + id,
                "https://avatars.githubusercontent.com/u/" + id
        );
    }

    private String uniqueSlug(String prefix) {
        return prefix + "-" + SEQ.incrementAndGet();
    }

    private RequestPostProcessor oauth(User user) {
        return oauth2Login().attributes(attrs -> attrs.put("id", user.githubId()));
    }

    @Test
    void createOrgRequiresCsrfToken() throws Exception {
        User alice = createUser("alice");
        String slug = uniqueSlug("csrf");

        mockMvc.perform(post("/api/orgs")
                        .with(oauth(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Acme", "slug": "%s"}
                                """.formatted(slug)))
                .andExpect(status().isForbidden());
    }

    @Test
    void createOrgValidatesRequestBody() throws Exception {
        User alice = createUser("alice");

        mockMvc.perform(post("/api/orgs")
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "   ", "slug": "Bad Slug!"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors.name").isNotEmpty())
                .andExpect(jsonPath("$.errors.slug").value("must be lowercase alphanumeric with single hyphens"));
    }

    @Test
    void createListAndGetOrganizationFlow() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        String slug = uniqueSlug("acme");

        String location = mockMvc.perform(post("/api/orgs")
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Acme Corp", "slug": "%s"}
                                """.formatted(slug)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Acme Corp"))
                .andExpect(jsonPath("$.slug").value(slug))
                .andReturn()
                .getResponse()
                .getHeader("Location");

        assertNotNull(location);
        assertTrue(location.startsWith("/api/orgs/"));

        mockMvc.perform(post("/api/orgs")
                        .with(oauth(bob))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Duplicate Acme", "slug": "%s"}
                                """.formatted(slug)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));

        mockMvc.perform(get("/api/orgs").with(oauth(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].slug").value(slug));

        mockMvc.perform(get("/api/orgs").with(oauth(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get(location).with(oauth(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(slug))
                .andExpect(jsonPath("$.myRole").value("ADMIN"))
                .andExpect(jsonPath("$.members.length()").value(1))
                .andExpect(jsonPath("$.members[0].username").value(alice.username()));

        mockMvc.perform(get(location).with(oauth(bob)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void getOrganizationRejectsMalformedUuid() throws Exception {
        User alice = createUser("alice");

        mockMvc.perform(get("/api/orgs/not-a-uuid").with(oauth(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Invalid value for parameter 'orgId'"));
    }

    @Test
    void memberLifecycleAndRoleEnforcement() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        User charlie = createUser("charlie");
        Organization org = organizationService.createOrganization(alice, "Team", uniqueSlug("team"));

        mockMvc.perform(post("/api/orgs/{orgId}/members", org.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "%s", "role": "MEMBER"}
                                """.formatted(bob.username())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(bob.id().toString()))
                .andExpect(jsonPath("$.username").value(bob.username()))
                .andExpect(jsonPath("$.displayName").value(bob.displayName()))
                .andExpect(jsonPath("$.role").value("MEMBER"));

        mockMvc.perform(get("/api/orgs/{orgId}", org.id()).with(oauth(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myRole").value("MEMBER"))
                .andExpect(jsonPath("$.members.length()").value(2));

        mockMvc.perform(post("/api/orgs/{orgId}/members", org.id())
                        .with(oauth(bob))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "%s", "role": "MEMBER"}
                                """.formatted(charlie.username())))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));

        mockMvc.perform(patch("/api/orgs/{orgId}/members/{userId}", org.id(), alice.id())
                        .with(oauth(bob))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role": "MEMBER"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/orgs/{orgId}/members/{userId}", org.id(), alice.id())
                        .with(oauth(bob))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/orgs/{orgId}/members", org.id())
                        .with(oauth(charlie))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "%s", "role": "MEMBER"}
                                """.formatted(charlie.username())))
                .andExpect(status().isNotFound());

        mockMvc.perform(patch("/api/orgs/{orgId}/members/{userId}", org.id(), alice.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role": "MEMBER"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(delete("/api/orgs/{orgId}/members/{userId}", org.id(), alice.id())
                        .with(oauth(alice))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(patch("/api/orgs/{orgId}/members/{userId}", org.id(), bob.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role": "ADMIN"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));

        mockMvc.perform(patch("/api/orgs/{orgId}/members/{userId}", org.id(), alice.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role": "MEMBER"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MEMBER"));

        mockMvc.perform(delete("/api/orgs/{orgId}/members/{userId}", org.id(), alice.id())
                        .with(oauth(bob))
                        .with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/orgs/{orgId}", org.id()).with(oauth(alice)))
                .andExpect(status().isNotFound());
    }

    @Test
    void addMemberRejectsInvalidRoleEnum() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        Organization org = organizationService.createOrganization(alice, "Team", uniqueSlug("enum"));

        mockMvc.perform(post("/api/orgs/{orgId}/members", org.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "%s", "role": "OWNER"}
                                """.formatted(bob.username())))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Malformed JSON request body"));
    }
}
