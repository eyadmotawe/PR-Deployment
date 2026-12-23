package com.prdeploy;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class DeploymentService {

    static final String COMMIT_SHA_PATTERN = "^[0-9a-fA-F]{7,40}$";

    private static final Pattern COMMIT_SHA = Pattern.compile(COMMIT_SHA_PATTERN);

    private final ProjectService projectService;
    private final Object lock = new Object();
    private final Map<UUID, Deployment> deploymentsById = new HashMap<>();

    public DeploymentService(ProjectService projectService) {
        this.projectService = projectService;
    }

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

        Deployment deployment = new Deployment(
                UUID.randomUUID(),
                projectId,
                prNumber,
                cleanSha,
                initialStatus,
                callerId,
                approvedBy,
                null,
                null,
                Instant.now()
        );

        synchronized (lock) {
            deploymentsById.put(deployment.id(), deployment);
            return deployment;
        }
    }

    public List<Deployment> listByProject(UUID projectId, UUID callerId) {
        projectService.requireProjectAccess(projectId, callerId);
        synchronized (lock) {
            return deploymentsById.values().stream()
                    .filter(deployment -> deployment.projectId().equals(projectId))
                    .sorted(Comparator.comparing(Deployment::createdAt).reversed())
                    .toList();
        }
    }

    public Deployment getDeployment(UUID deploymentId, UUID callerId) {
        Deployment deployment = findById(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAccess(deployment.projectId(), callerId);
        return deployment;
    }

    public Deployment approve(UUID deploymentId, UUID callerId) {
        Deployment snapshot = findById(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAdmin(snapshot.projectId(), callerId);

        synchronized (lock) {
            Deployment current = deploymentsById.get(deploymentId);
            if (current == null) {
                throw DomainException.notFound("Deployment not found");
            }
            if (current.status() != DeploymentStatus.PENDING_APPROVAL) {
                throw DomainException.conflict("Only pending deployments can be approved");
            }

            Deployment updated = new Deployment(
                    current.id(),
                    current.projectId(),
                    current.prNumber(),
                    current.commitSha(),
                    DeploymentStatus.QUEUED,
                    current.requestedBy(),
                    callerId,
                    current.previewUrl(),
                    current.buildLogs(),
                    current.createdAt()
            );
            deploymentsById.put(deploymentId, updated);
            return updated;
        }
    }

    public Deployment reject(UUID deploymentId, UUID callerId) {
        Deployment snapshot = findById(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAdmin(snapshot.projectId(), callerId);

        synchronized (lock) {
            Deployment current = deploymentsById.get(deploymentId);
            if (current == null) {
                throw DomainException.notFound("Deployment not found");
            }
            if (current.status() != DeploymentStatus.PENDING_APPROVAL) {
                throw DomainException.conflict("Only pending deployments can be rejected");
            }

            Deployment updated = new Deployment(
                    current.id(),
                    current.projectId(),
                    current.prNumber(),
                    current.commitSha(),
                    DeploymentStatus.REJECTED,
                    current.requestedBy(),
                    current.approvedBy(),
                    current.previewUrl(),
                    current.buildLogs(),
                    current.createdAt()
            );
            deploymentsById.put(deploymentId, updated);
            return updated;
        }
    }

    public void deleteDeployment(UUID deploymentId, UUID callerId) {
        Deployment snapshot = findById(deploymentId)
                .orElseThrow(() -> DomainException.notFound("Deployment not found"));
        requireDeploymentAdmin(snapshot.projectId(), callerId);

        synchronized (lock) {
            Deployment removed = deploymentsById.remove(deploymentId);
            if (removed == null) {
                throw DomainException.notFound("Deployment not found");
            }
        }
    }

    private Optional<Deployment> findById(UUID deploymentId) {
        if (deploymentId == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            return Optional.ofNullable(deploymentsById.get(deploymentId));
        }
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
