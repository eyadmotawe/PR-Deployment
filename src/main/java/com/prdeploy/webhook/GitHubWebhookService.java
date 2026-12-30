package com.prdeploy.webhook;

import com.prdeploy.deployment.DeploymentService;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.OrganizationService;
import com.prdeploy.project.Project;
import com.prdeploy.project.ProjectService;
import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class GitHubWebhookService {

    record WebhookResult(String status, String event, int deploymentsAffected) {
    }

    private final ProcessedWebhookRepository processedWebhookRepository;
    private final ProjectService projectService;
    private final OrganizationService organizationService;
    private final UserService userService;
    private final DeploymentService deploymentService;
    private final ObjectMapper objectMapper;

    GitHubWebhookService(
            ProcessedWebhookRepository processedWebhookRepository,
            ProjectService projectService,
            OrganizationService organizationService,
            UserService userService,
            DeploymentService deploymentService,
            ObjectMapper objectMapper
    ) {
        this.processedWebhookRepository = processedWebhookRepository;
        this.projectService = projectService;
        this.organizationService = organizationService;
        this.userService = userService;
        this.deploymentService = deploymentService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public WebhookResult handleDelivery(String deliveryId, String eventType, byte[] rawPayload) {
        int inserted = processedWebhookRepository.insertIfAbsent(
                deliveryId.trim(),
                Instant.now().truncatedTo(ChronoUnit.MICROS)
        );
        if (inserted == 0) {
            return new WebhookResult("duplicate", eventType, 0);
        }

        if ("ping".equals(eventType)) {
            return new WebhookResult("pong", eventType, 0);
        }
        if (!"pull_request".equals(eventType)) {
            return new WebhookResult("ignored", eventType, 0);
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("Malformed webhook JSON payload", ex);
        }

        String action = root.path("action").asString("");
        JsonNode pullRequest = root.path("pull_request");
        int prNumber = pullRequest.path("number").asInt(0);
        String commitSha = pullRequest.path("head").path("sha").asString("");
        String repoUrl = root.path("repository").path("html_url").asString("");

        if (prNumber <= 0 || repoUrl.isBlank()) {
            throw new IllegalArgumentException("Missing required pull_request or repository fields");
        }

        List<Project> projects = projectService.findByRepoUrl(repoUrl);
        if (projects.isEmpty()) {
            return new WebhookResult("ignored_unknown_repo", eventType, 0);
        }

        if ("closed".equals(action)) {
            int closedCount = 0;
            for (Project project : projects) {
                closedCount += deploymentService.closePullRequestDeployments(project.id(), prNumber);
            }
            return new WebhookResult("closed", eventType, closedCount);
        }

        if (!"opened".equals(action) && !"reopened".equals(action) && !"synchronize".equals(action)) {
            return new WebhookResult("ignored_action", eventType, 0);
        }

        if (commitSha.isBlank()) {
            throw new IllegalArgumentException("Missing pull_request.head.sha");
        }

        Optional<User> senderUser = resolveSenderUser(root);
        UUID senderUserId = senderUser.map(User::id).orElse(null);

        int createdCount = 0;
        for (Project project : projects) {
            boolean isAdmin = senderUserId != null
                    && organizationService.findRole(project.organizationId(), senderUserId)
                            .map(role -> role == OrgRole.ADMIN)
                            .orElse(false);

            if ("synchronize".equals(action)) {
                // If awaiting approval, immediately tear down the stale preview; if auto-queued, the new build replaces it.
                deploymentService.supersedePullRequestDeployments(project.id(), prNumber, !isAdmin);
            }

            deploymentService.createWebhookDeployment(
                    project.id(),
                    prNumber,
                    commitSha,
                    senderUserId,
                    isAdmin
            );
            createdCount++;
        }

        return new WebhookResult("processed", eventType, createdCount);
    }

    private Optional<User> resolveSenderUser(JsonNode root) {
        JsonNode senderIdNode = root.path("sender").path("id");
        if (senderIdNode.isIntegralNumber()) {
            return userService.findByGithubId(senderIdNode.asLong());
        }
        JsonNode authorIdNode = root.path("pull_request").path("user").path("id");
        if (authorIdNode.isIntegralNumber()) {
            return userService.findByGithubId(authorIdNode.asLong());
        }
        return Optional.empty();
    }
}
