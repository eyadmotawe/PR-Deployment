package com.prdeploy.project;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.Organization;
import com.prdeploy.organization.OrganizationService;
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
class ProjectControllerTest {

    private static final AtomicLong SEQ = new AtomicLong(20_000L);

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

    private Organization createOrg(User owner, String prefix) {
        long id = SEQ.incrementAndGet();
        return organizationService.createOrganization(owner, prefix + " " + id, prefix + "-" + id);
    }

    private RequestPostProcessor oauth(User user) {
        return oauth2Login().attributes(attrs -> attrs.put("id", user.githubId()));
    }

    @Test
    void createProjectRequiresCsrfToken() throws Exception {
        User alice = createUser("alice");
        Organization org = createOrg(alice, "csrf-proj");

        mockMvc.perform(post("/api/orgs/{orgId}/projects", org.id())
                        .with(oauth(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Web", "repoUrl": "https://github.com/acme/web"}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void createProjectValidatesNameAndRepoUrl() throws Exception {
        User alice = createUser("alice");
        Organization org = createOrg(alice, "val-proj");

        mockMvc.perform(post("/api/orgs/{orgId}/projects", org.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "   ", "repoUrl": "file:///etc/passwd"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors.name").isNotEmpty())
                .andExpect(jsonPath("$.errors.repoUrl").value("must be a valid https://github.com/<owner>/<repo> URL"));
    }

    @Test
    void createListAndDeleteProjectLifecycle() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        User charlie = createUser("charlie");
        Organization org = createOrg(alice, "proj-life");
        organizationService.addMember(org.id(), alice.id(), bob.username(), OrgRole.MEMBER);

        mockMvc.perform(post("/api/orgs/{orgId}/projects", org.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Web App", "repoUrl": "https://github.com/Acme/Web-App.git"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.organizationId").value(org.id().toString()))
                .andExpect(jsonPath("$.name").value("Web App"))
                .andExpect(jsonPath("$.repoUrl").value("https://github.com/acme/web-app"));

        mockMvc.perform(post("/api/orgs/{orgId}/projects", org.id())
                        .with(oauth(alice))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Duplicate", "repoUrl": "https://github.com/acme/web-app/"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));

        Project project = projectService.listProjects(org.id(), alice.id()).getFirst();

        mockMvc.perform(get("/api/orgs/{orgId}/projects", org.id()).with(oauth(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(project.id().toString()));

        mockMvc.perform(post("/api/orgs/{orgId}/projects", org.id())
                        .with(oauth(bob))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Other", "repoUrl": "https://github.com/acme/other"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(delete("/api/orgs/{orgId}/projects/{projectId}", org.id(), project.id())
                        .with(oauth(bob))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orgs/{orgId}/projects", org.id()).with(oauth(charlie)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(delete("/api/orgs/{orgId}/projects/{projectId}", org.id(), project.id())
                        .with(oauth(alice))
                        .with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/orgs/{orgId}/projects", org.id()).with(oauth(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void deleteProjectReturns404ForCrossOrgProjectId() throws Exception {
        User alice = createUser("alice");
        User bob = createUser("bob");
        Organization orgA = createOrg(alice, "org-a");
        Organization orgB = createOrg(bob, "org-b");
        Project orgBProject = projectService.createProject(orgB.id(), bob.id(), "Secret App", "https://github.com/orgb/secret");

        mockMvc.perform(delete("/api/orgs/{orgId}/projects/{projectId}", orgA.id(), orgBProject.id())
                        .with(oauth(alice))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/api/orgs/{orgId}/projects", orgB.id()).with(oauth(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }
}
