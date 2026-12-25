package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.Organization;
import com.prdeploy.organization.OrganizationService;
import com.prdeploy.project.Project;
import com.prdeploy.project.ProjectService;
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
class DeploymentControllerTest {

    private static final AtomicLong SEQ = new AtomicLong(30_000L);

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserService userService;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private ProjectService projectService;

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

    private Project createProjectFixture(User admin, User member, String prefix) {
        long id = SEQ.incrementAndGet();
        Organization org = organizationService.createOrganization(admin, prefix + " " + id, prefix + "-" + id);
        if (member != null) {
            organizationService.addMember(org.id(), admin.id(), member.username(), OrgRole.MEMBER);
        }
        return projectService.createProject(org.id(), admin.id(), "App " + id, "https://github.com/acme/app-" + id);
    }

    private RequestPostProcessor oauth(User user) {
        return oauth2Login().attributes(attrs -> attrs.put("id", user.githubId()));
    }

    @Test
    void createDeploymentRequiresCsrfToken() throws Exception {
        User alice = createUser("alice");
        Project project = createProjectFixture(alice, null, "dep-csrf");

        mockMvc.perform(post("/api/projects/{projectId}/deployments", project.id())
                        .with(oauth(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"prNumber": 42, "commitSha": "deadbeef"}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void createDeploymentValidatesPrNumberAndCommitSha() throws Exception {
        User alice = createUser("alice");
        Project project = createProjectFixture(alice, null, "dep-val");

        mockMvc.perform(post("/api/projects/{projectId}/deployments", project.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"prNumber": 0, "commitSha": "not-a-sha"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors.prNumber").isNotEmpty())
                .andExpect(jsonPath("$.errors.commitSha").value("must be a 7-40 character hexadecimal Git SHA"));
    }

    @Test
    void memberSubmitThenAdminApproveFlow() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        User charlie = createUser("charlie");
        Project project = createProjectFixture(alice, bob, "dep-approve");

        String location = mockMvc.perform(post("/api/projects/{projectId}/deployments", project.id())
                        .with(oauth(bob))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"prNumber": 42, "commitSha": "ABCDEF1234"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.prNumber").value(42))
                .andExpect(jsonPath("$.commitSha").value("abcdef1234"))
                .andExpect(jsonPath("$.requestedBy").value(bob.id().toString()))
                .andExpect(jsonPath("$.approvedBy").isEmpty())
                .andReturn()
                .getResponse()
                .getHeader("Location");

        assertNotNull(location);
        assertTrue(location.startsWith("/api/deployments/"));

        mockMvc.perform(get(location).with(oauth(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        mockMvc.perform(post(location + "/approve").with(oauth(bob)).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post(location + "/reject").with(oauth(bob)).with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete(location).with(oauth(bob)).with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(location).with(oauth(charlie)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post(location + "/approve").with(oauth(charlie)).with(csrf()))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete(location).with(oauth(charlie)).with(csrf()))
                .andExpect(status().isNotFound());

        String approvedLocation = mockMvc.perform(post(location + "/approve")
                        .with(oauth(alice))
                        .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", location))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.approvedBy").value(alice.id().toString()))
                .andReturn()
                .getResponse()
                .getHeader("Location");

        assertEquals(location, approvedLocation);

        mockMvc.perform(post(location + "/approve").with(oauth(alice)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post(location + "/reject").with(oauth(alice)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void adminSubmitQueuesImmediatelyAndSupportsDelete() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        Project project = createProjectFixture(alice, bob, "dep-admin");

        String location = mockMvc.perform(post("/api/projects/{projectId}/deployments", project.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"prNumber": 7, "commitSha": "1234567"}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.requestedBy").value(alice.id().toString()))
                .andExpect(jsonPath("$.approvedBy").value(alice.id().toString()))
                .andReturn()
                .getResponse()
                .getHeader("Location");

        assertNotNull(location);
        assertTrue(location.startsWith("/api/deployments/"));

        mockMvc.perform(get("/api/projects/{projectId}/deployments", project.id()).with(oauth(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("QUEUED"));

        mockMvc.perform(delete(location).with(oauth(alice)).with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get(location).with(oauth(alice)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void adminRejectFlowAndConflictOnReApprove() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        Project project = createProjectFixture(alice, bob, "dep-reject");

        String location = mockMvc.perform(post("/api/projects/{projectId}/deployments", project.id())
                        .with(oauth(bob))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"prNumber": 99, "commitSha": "cafebabe"}
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getHeader("Location");

        assertNotNull(location);

        mockMvc.perform(post(location + "/reject").with(oauth(alice)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.approvedBy").isEmpty());

        mockMvc.perform(post(location + "/approve").with(oauth(alice)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
