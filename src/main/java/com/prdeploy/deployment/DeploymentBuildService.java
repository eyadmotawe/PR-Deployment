package com.prdeploy.deployment;

import com.prdeploy.AsyncConfig;
import com.prdeploy.project.Project;
import com.prdeploy.project.ProjectDeletedEvent;
import com.prdeploy.project.ProjectService;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class DeploymentBuildService {

    private static final Logger log = LoggerFactory.getLogger(DeploymentBuildService.class);

    private record BuildTarget(
            UUID deploymentId,
            UUID projectId,
            String repoUrl,
            int prNumber,
            String commitSha
    ) {
    }

    private final DeploymentRepository deploymentRepository;
    private final ProjectService projectService;
    private final DockerBuildRunner dockerBuildRunner;
    private final NginxRouteManager nginxRouteManager;
    private final TransactionTemplate transactionTemplate;
    private final boolean buildsEnabled;
    private final String previewBaseDomain;
    private final int previewPublicPort;

    DeploymentBuildService(
            DeploymentRepository deploymentRepository,
            ProjectService projectService,
            DockerBuildRunner dockerBuildRunner,
            NginxRouteManager nginxRouteManager,
            TransactionTemplate transactionTemplate,
            @Value("${app.builds.enabled:true}") boolean buildsEnabled,
            @Value("${app.preview.base-domain:localhost}") String previewBaseDomain,
            @Value("${app.preview.public-port:80}") int previewPublicPort
    ) {
        this.deploymentRepository = deploymentRepository;
        this.projectService = projectService;
        this.dockerBuildRunner = dockerBuildRunner;
        this.nginxRouteManager = nginxRouteManager;
        this.transactionTemplate = transactionTemplate;
        this.buildsEnabled = buildsEnabled;
        this.previewBaseDomain = previewBaseDomain;
        this.previewPublicPort = previewPublicPort;
    }

    @Async(AsyncConfig.BUILD_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDeploymentQueued(DeploymentService.QueuedEvent event) {
        if (!buildsEnabled) {
            return;
        }
        executeBuild(event.deploymentId());
    }

    @Async(AsyncConfig.BUILD_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDeploymentTeardown(DeploymentService.TeardownEvent event) {
        if (!buildsEnabled) {
            return;
        }
        teardownPreview(event.projectId(), event.prNumber());
    }

    @Async(AsyncConfig.BUILD_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onProjectDeleted(ProjectDeletedEvent event) {
        if (!buildsEnabled) {
            return;
        }
        try {
            nginxRouteManager.removeProjectRoutes(event.projectId());
        } catch (Exception ex) {
            log.warn("Failed removing Nginx routes for deleted project {}: {}", event.projectId(), ex.getMessage());
        }
        dockerBuildRunner.teardownProject(event.projectId());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverOrphanedBuilds() {
        if (!buildsEnabled) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            List<DeploymentEntity> stuck = deploymentRepository.findByStatus(DeploymentStatus.BUILDING);
            for (DeploymentEntity entity : stuck) {
                entity.transitionTo(DeploymentStatus.FAILED);
                String existingLogs = entity.getBuildLogs() == null ? "" : entity.getBuildLogs() + "\n";
                entity.setBuildLogs(existingLogs + "==> Build interrupted by server restart\n");
            }
            if (!stuck.isEmpty()) {
                log.warn("Marked {} orphaned BUILDING deployment(s) as FAILED on startup", stuck.size());
            }
        });
    }

    void executeBuild(UUID deploymentId) {
        BuildTarget target = transactionTemplate.execute(status -> claimQueuedDeployment(deploymentId));
        if (target == null) {
            return;
        }

        DockerBuildRunner.BuildResult result = dockerBuildRunner.buildAndStart(
                target.deploymentId(),
                target.projectId(),
                target.repoUrl(),
                target.prNumber(),
                target.commitSha()
        );

        boolean succeeded = result.succeeded();
        String logs = result.buildLogs();
        String previewUrl = null;

        if (succeeded) {
            try {
                nginxRouteManager.upsertRoute(target.projectId(), target.prNumber());
                previewUrl = PreviewNaming.previewUrl(
                        target.projectId(),
                        target.prNumber(),
                        previewBaseDomain,
                        previewPublicPort
                );
            } catch (Exception ex) {
                succeeded = false;
                logs = logs + "\n==> ERROR: Failed configuring Nginx route: " + ex.getMessage() + "\n";
                dockerBuildRunner.teardownPreview(target.projectId(), target.prNumber());
            }
        }

        final boolean finalSucceeded = succeeded;
        final String finalLogs = logs;
        final String finalPreviewUrl = previewUrl;

        Boolean committed = transactionTemplate.execute(status ->
                finishBuild(target, finalSucceeded, finalPreviewUrl, finalLogs)
        );

        // If the deployment was deleted or destroyed while building, clean up the container/route we just created.
        if (Boolean.FALSE.equals(committed) && finalSucceeded) {
            teardownPreview(target.projectId(), target.prNumber());
        }
    }

    private void teardownPreview(UUID projectId, int prNumber) {
        try {
            nginxRouteManager.removeRoute(projectId, prNumber);
        } catch (Exception ex) {
            log.warn("Failed removing Nginx route for project {} PR #{}: {}", projectId, prNumber, ex.getMessage());
        }
        dockerBuildRunner.teardownPreview(projectId, prNumber);
    }

    private BuildTarget claimQueuedDeployment(UUID deploymentId) {
        Optional<DeploymentEntity> opt = deploymentRepository.findByIdForUpdate(deploymentId);
        if (opt.isEmpty()) {
            return null;
        }
        DeploymentEntity entity = opt.get();
        if (entity.getStatus() != DeploymentStatus.QUEUED) {
            return null;
        }

        Optional<Project> project = projectService.findById(entity.getProjectId());
        if (project.isEmpty()) {
            entity.transitionTo(DeploymentStatus.FAILED);
            entity.setBuildLogs("==> ERROR: Project no longer exists\n");
            return null;
        }

        entity.transitionTo(DeploymentStatus.BUILDING);
        return new BuildTarget(
                entity.getId(),
                entity.getProjectId(),
                project.get().repoUrl(),
                entity.getPrNumber(),
                entity.getCommitSha()
        );
    }

    private boolean finishBuild(BuildTarget target, boolean succeeded, String previewUrl, String buildLogs) {
        Optional<DeploymentEntity> opt = deploymentRepository.findByIdForUpdate(target.deploymentId());
        if (opt.isEmpty()) {
            return false;
        }
        DeploymentEntity entity = opt.get();
        if (entity.getStatus() != DeploymentStatus.BUILDING) {
            return false;
        }

        entity.setBuildLogs(buildLogs);
        if (succeeded) {
            // Supersede any previously READY deployment for this (project, PR) pair.
            List<DeploymentEntity> existingReady = deploymentRepository
                    .findByProjectIdAndPrNumberAndStatusInForUpdate(
                            target.projectId(),
                            target.prNumber(),
                            Set.of(DeploymentStatus.READY)
                    );
            for (DeploymentEntity prev : existingReady) {
                if (!prev.getId().equals(entity.getId())) {
                    prev.transitionTo(DeploymentStatus.DESTROYED);
                }
            }
            entity.setPreviewUrl(previewUrl);
            entity.transitionTo(DeploymentStatus.READY);
        } else {
            entity.transitionTo(DeploymentStatus.FAILED);
        }
        return true;
    }
}
