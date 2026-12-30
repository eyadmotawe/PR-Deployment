package com.prdeploy.deployment;

import com.prdeploy.DomainException;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.project.ProjectService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeploymentService {

    static final String COMMIT_SHA_PATTERN = "^[0-9a-fA-F]{7,40}$";

    private static final Pattern COMMIT_SHA = Pattern.compile(COMMIT_SHA_PATTERN);

    private static final Set<DeploymentStatus> ACTIVE_RUNTIME_STATUSES = Set.of(
            DeploymentStatus.QUEUED,
            DeploymentStatus.BUILDING,
            DeploymentStatus.READY
    );

    private static final Set<DeploymentStatus> OPEN_PR_STATUSES = Set.of(
            DeploymentStatus.PENDING_APPROVAL,
            DeploymentStatus.QUEUED,
            DeploymentStatus.BUILDING,
            DeploymentStatus.READY
    );

    record QueuedEvent(UUID deploymentId) {
    }

    record TeardownEvent(UUID projectId, int prNumber) {
    }

    private final ProjectService projectService;
    private final DeploymentRepository deploymentRepository;
    private final ApplicationEventPublisher eventPublisher;

    public DeploymentService(
            ProjectService projectService,
            DeploymentRepository deploymentRepository,
            ApplicationEventPublisher eventPublisher
    ) {
        this.projectService = projectService;
        this.deploymentRepository = deploymentRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Deployment createDeployment(UUID projectId, UUID callerId, int prNumber, String commitSha) {
        ProjectService.ProjectAccess access = projectService.requireProjectAccess(projectId, callerId);
        if (prNumber <= 0) {
            throw new IllegalArgumentException("prNumber must be positive");
        }
        String cleanSha = normalizeCommitSha(commitSha);

        boolean autoApproved = access.role() == OrgRole.ADMIN;
        DeploymentStatus initialStatus = autoApproved
                ? DeploymentStatus.QUEUED
                : DeploymentStatus.PENDING_APPROVAL;
        UUID approvedBy = autoApproved ? callerId : null;

        DeploymentEntity entity = new DeploymentEntity(
                UUID.randomUUID(),
                projectId,
                prNumber,
                cleanSha,
                initialStatus,
                callerId,
                approvedBy,
                null,
                null,
                Instant.now().truncatedTo(ChronoUnit.MICROS)
        );
        Deployment saved = deploymentRepository.save(entity).toDeployment();
        if (saved.status() == DeploymentStatus.QUEUED) {
            eventPublisher.publishEvent(new QueuedEvent(saved.id()));
        }
        return saved;
    }

    @Transactional
    public Deployment createWebhookDeployment(
            UUID projectId,
            int prNumber,
            String commitSha,
            UUID requestedBy,
            boolean autoApprove
    ) {
        if (projectId == null) {
            throw new IllegalArgumentException("projectId must not be null");
        }
        if (prNumber <= 0) {
            throw new IllegalArgumentException("prNumber must be positive");
        }
        String cleanSha = normalizeCommitSha(commitSha);

        DeploymentStatus initialStatus = autoApprove
                ? DeploymentStatus.QUEUED
                : DeploymentStatus.PENDING_APPROVAL;
        UUID approvedBy = autoApprove ? requestedBy : null;

        DeploymentEntity entity = new DeploymentEntity(
                UUID.randomUUID(),
                projectId,
                prNumber,
                cleanSha,
                initialStatus,
                requestedBy,
                approvedBy,
                null,
                null,
                Instant.now().truncatedTo(ChronoUnit.MICROS)
        );
        Deployment saved = deploymentRepository.save(entity).toDeployment();
        if (saved.status() == DeploymentStatus.QUEUED) {
            eventPublisher.publishEvent(new QueuedEvent(saved.id()));
        }
        return saved;
    }

    @Transactional
    public int closePullRequestDeployments(UUID projectId, int prNumber) {
        return deactivatePullRequestDeployments(projectId, prNumber, true);
    }

    @Transactional
    public int supersedePullRequestDeployments(UUID projectId, int prNumber, boolean teardownNow) {
        return deactivatePullRequestDeployments(projectId, prNumber, teardownNow);
    }

    @Transactional(readOnly = true)
    public List<Deployment> listByProject(UUID projectId, UUID callerId) {
        projectService.requireProjectAccess(projectId, callerId);
        return deploymentRepository.findByProjectIdOrderByCreatedAtDescIdDesc(projectId).stream()
                .map(DeploymentEntity::toDeployment)
                .toList();
    }

    @Transactional(readOnly = true)
    public Deployment getDeployment(UUID deploymentId, UUID callerId) {
        if (deploymentId == null) {
            throw DomainException.notFound("Deployment not found");
        }
        DeploymentEntity entity = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAccess(entity.getProjectId(), callerId);
        return entity.toDeployment();
    }

    @Transactional
    public Deployment approve(UUID deploymentId, UUID callerId) {
        if (deploymentId == null) {
            throw DomainException.notFound("Deployment not found");
        }
        DeploymentEntity entity = deploymentRepository.findByIdForUpdate(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAdmin(entity.getProjectId(), callerId);

        entity.transitionTo(DeploymentStatus.QUEUED);
        entity.setApprovedBy(callerId);
        eventPublisher.publishEvent(new QueuedEvent(entity.getId()));
        return entity.toDeployment();
    }

    @Transactional
    public Deployment reject(UUID deploymentId, UUID callerId) {
        if (deploymentId == null) {
            throw DomainException.notFound("Deployment not found");
        }
        DeploymentEntity entity = deploymentRepository.findByIdForUpdate(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAdmin(entity.getProjectId(), callerId);

        entity.transitionTo(DeploymentStatus.REJECTED);
        return entity.toDeployment();
    }

    @Transactional
    public void deleteDeployment(UUID deploymentId, UUID callerId) {
        if (deploymentId == null) {
            throw DomainException.notFound("Deployment not found");
        }
        DeploymentEntity entity = deploymentRepository.findByIdForUpdate(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAdmin(entity.getProjectId(), callerId);

        UUID projectId = entity.getProjectId();
        int prNumber = entity.getPrNumber();
        boolean hadRuntimeState = ACTIVE_RUNTIME_STATUSES.contains(entity.getStatus());

        deploymentRepository.delete(entity);
        deploymentRepository.flush();

        if (hadRuntimeState
                && !deploymentRepository.existsByProjectIdAndPrNumberAndStatusIn(
                        projectId, prNumber, ACTIVE_RUNTIME_STATUSES)) {
            eventPublisher.publishEvent(new TeardownEvent(projectId, prNumber));
        }
    }

    private int deactivatePullRequestDeployments(UUID projectId, int prNumber, boolean teardownRuntime) {
        List<DeploymentEntity> active = deploymentRepository.findByProjectIdAndPrNumberAndStatusInForUpdate(
                projectId, prNumber, OPEN_PR_STATUSES
        );
        boolean hadRuntime = false;
        for (DeploymentEntity entity : active) {
            if (entity.getStatus() == DeploymentStatus.PENDING_APPROVAL) {
                entity.transitionTo(DeploymentStatus.REJECTED);
            } else {
                hadRuntime = true;
                entity.transitionTo(DeploymentStatus.DESTROYED);
            }
        }
        if (hadRuntime && teardownRuntime) {
            eventPublisher.publishEvent(new TeardownEvent(projectId, prNumber));
        }
        return active.size();
    }

    private void requireDeploymentAccess(UUID projectId, UUID callerId) {
        try {
            projectService.requireProjectAccess(projectId, callerId);
        } catch (DomainException ex) {
            if (ex.reason() == DomainException.Reason.NOT_FOUND) {
                throw DomainException.notFound("Deployment not found");
            }
            throw ex;
        }
    }

    private void requireDeploymentAdmin(UUID projectId, UUID callerId) {
        try {
            projectService.requireProjectAdmin(projectId, callerId);
        } catch (DomainException ex) {
            if (ex.reason() == DomainException.Reason.NOT_FOUND) {
                throw DomainException.notFound("Deployment not found");
            }
            throw ex;
        }
    }

    static String normalizeCommitSha(String commitSha) {
        if (commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException("commitSha must not be blank");
        }
        String trimmed = commitSha.trim();
        if (!COMMIT_SHA.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("commitSha must be a 7-40 character hexadecimal Git SHA");
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
