package com.prdeploy.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.deployment.Deployment;
import com.prdeploy.deployment.DeploymentService;
import com.prdeploy.deployment.DeploymentStatus;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.Organization;
import com.prdeploy.organization.OrganizationService;
import com.prdeploy.project.Project;
import com.prdeploy.project.ProjectService;
import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class GitHubWebhookControllerTest {

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private WebhookSignatureVerifier signatureVerifier;

    @Autowired
    private UserService userService;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private DeploymentService deploymentService;

    private User admin;
    private User member;
    private Project project;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
        admin = userService.registerUser(9001L, "wh-admin", "WH Admin", null);
        member = userService.registerUser(9002L, "wh-member", "WH Member", null);
        Organization org = organizationService.createOrganization(admin, "Webhook Org", "wh-org");
        organizationService.addMember(org.id(), admin.id(), member.username(), OrgRole.MEMBER);
        project = projectService.createProject(org.id(), admin.id(), "Demo", "https://github.com/acme/demo");
    }

    @Test
    void rejectsMissingOrInvalidSignatureWith401WithoutCsrfOrSession() throws Exception {
        byte[] body = "{\"zen\":\"keep it simple\"}".getBytes(StandardCharsets.UTF_8);

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", "del-unauth-1")
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", "del-unauth-2")
                        .header("X-Hub-Signature-256", "sha256=" + "a".repeat(64))
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void handlesPingAndEnforcesIdempotencyByDeliveryId() throws Exception {
        byte[] body = "{\"zen\":\"keep it simple\"}".getBytes(StandardCharsets.UTF_8);
        String sig = signatureVerifier.sign(body);

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", "del-ping-1")
                        .header("X-Hub-Signature-256", sig)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("pong"));

        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "ping")
                        .header("X-GitHub-Delivery", "del-ping-1")
                        .header("X-Hub-Signature-256", sig)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("duplicate"));
    }

    @Test
    void openedPrAutoQueuesForOrgAdminAndPendingApprovalForMemberAndUnknownUser() throws Exception {
        byte[] adminPayload = prPayload("opened", 42, "1111111", "https://github.com/acme/demo", admin.githubId());
        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "del-open-admin")
                        .header("X-Hub-Signature-256", signatureVerifier.sign(adminPayload))
                        .content(adminPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processed"))
                .andExpect(jsonPath("$.deploymentsAffected").value(1));

        byte[] memberPayload = prPayload("opened", 43, "2222222", "https://github.com/acme/demo", member.githubId());
        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "del-open-member")
                        .header("X-Hub-Signature-256", signatureVerifier.sign(memberPayload))
                        .content(memberPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentsAffected").value(1));

        byte[] externalPayload = prPayload("opened", 44, "3333333", "https://github.com/acme/demo", 999_999L);
        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "del-open-external")
                        .header("X-Hub-Signature-256", signatureVerifier.sign(externalPayload))
                        .content(externalPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentsAffected").value(1));

        List<Deployment> deployments = deploymentService.listByProject(project.id(), admin.id());
        assertEquals(3, deployments.size());

        Deployment adminDep = deployments.stream().filter(d -> d.prNumber() == 42).findFirst().orElseThrow();
        assertEquals(DeploymentStatus.QUEUED, adminDep.status());
        assertEquals(admin.id(), adminDep.requestedBy());
        assertEquals(admin.id(), adminDep.approvedBy());

        Deployment memberDep = deployments.stream().filter(d -> d.prNumber() == 43).findFirst().orElseThrow();
        assertEquals(DeploymentStatus.PENDING_APPROVAL, memberDep.status());
        assertEquals(member.id(), memberDep.requestedBy());
        assertNull(memberDep.approvedBy());

        Deployment externalDep = deployments.stream().filter(d -> d.prNumber() == 44).findFirst().orElseThrow();
        assertEquals(DeploymentStatus.PENDING_APPROVAL, externalDep.status());
        assertNull(externalDep.requestedBy());
        assertNull(externalDep.approvedBy());
    }

    @Test
    void synchronizeSupersedesPreviousAndClosedTransitionsToTerminalStates() throws Exception {
        byte[] openPayload = prPayload("opened", 10, "aaaaaaa", "https://github.com/acme/demo", admin.githubId());
        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "del-life-1")
                        .header("X-Hub-Signature-256", signatureVerifier.sign(openPayload))
                        .content(openPayload))
                .andExpect(status().isOk());

        byte[] syncPayload = prPayload("synchronize", 10, "bbbbbbb", "https://github.com/acme/demo", admin.githubId());
        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "del-life-2")
                        .header("X-Hub-Signature-256", signatureVerifier.sign(syncPayload))
                        .content(syncPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentsAffected").value(1));

        List<Deployment> afterSync = deploymentService.listByProject(project.id(), admin.id());
        assertEquals(2, afterSync.size());
        Deployment first = afterSync.stream().filter(d -> d.commitSha().equals("aaaaaaa")).findFirst().orElseThrow();
        Deployment second = afterSync.stream().filter(d -> d.commitSha().equals("bbbbbbb")).findFirst().orElseThrow();
        assertEquals(DeploymentStatus.DESTROYED, first.status());
        assertEquals(DeploymentStatus.QUEUED, second.status());

        byte[] closePayload = prPayload("closed", 10, "bbbbbbb", "https://github.com/acme/demo", admin.githubId());
        mockMvc.perform(post("/api/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "del-life-3")
                        .header("X-Hub-Signature-256", signatureVerifier.sign(closePayload))
                        .content(closePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("closed"))
                .andExpect(jsonPath("$.deploymentsAffected").value(1));

        Deployment closedSecond = deploymentService.getDeployment(second.id(), admin.id());
        assertEquals(DeploymentStatus.DESTROYED, closedSecond.status());
    }

    private static byte[] prPayload(String action, int prNumber, String sha, String repoUrl, long senderGithubId) {
        String json = """
                {
                  "action": "%s",
                  "pull_request": {
                    "number": %d,
                    "head": { "sha": "%s" },
                    "user": { "id": %d }
                  },
                  "repository": {
                    "html_url": "%s"
                  },
                  "sender": {
                    "id": %d
                  }
                }
                """.formatted(action, prNumber, sha, senderGithubId, repoUrl, senderGithubId);
        return json.getBytes(StandardCharsets.UTF_8);
    }
}
