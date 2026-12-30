package com.prdeploy.project;

import com.prdeploy.DomainException;
import com.prdeploy.organization.OrgRole;
import com.prdeploy.organization.OrganizationMember;
import com.prdeploy.organization.OrganizationService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    static final String GITHUB_REPO_URL_PATTERN =
            "^https://github\\.com/[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?/[A-Za-z0-9_][A-Za-z0-9_.-]*/?$";

    private static final Pattern GITHUB_REPO_URL = Pattern.compile(GITHUB_REPO_URL_PATTERN);

    public record ProjectAccess(
            Project project,
            OrgRole role
    ) {
    }

    private final OrganizationService organizationService;
    private final ProjectRepository projectRepository;
    private final ApplicationEventPublisher eventPublisher;

    public ProjectService(
            OrganizationService organizationService,
            ProjectRepository projectRepository,
            ApplicationEventPublisher eventPublisher
    ) {
        this.organizationService = organizationService;
        this.projectRepository = projectRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Project createProject(UUID orgId, UUID callerId, String name, String repoUrl) {
        organizationService.requireAdmin(orgId, callerId);
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }

        String cleanName = name.trim();
        String cleanRepoUrl = normalizeRepoUrl(repoUrl);

        if (projectRepository.existsByOrganizationIdAndRepoUrl(orgId, cleanRepoUrl)) {
            throw DomainException.conflict("Project with this repository URL already exists in the organization");
        }

        ProjectEntity entity = new ProjectEntity(
                UUID.randomUUID(),
                orgId,
                cleanName,
                cleanRepoUrl,
                Instant.now().truncatedTo(ChronoUnit.MICROS)
        );
        return projectRepository.save(entity).toProject();
    }

    @Transactional(readOnly = true)
    public List<Project> listProjects(UUID orgId, UUID callerId) {
        organizationService.requireMember(orgId, callerId);
        return projectRepository.findByOrganizationIdOrderByCreatedAtAscIdAsc(orgId).stream()
                .map(ProjectEntity::toProject)
                .toList();
    }

    @Transactional
    public void deleteProject(UUID orgId, UUID callerId, UUID projectId) {
        organizationService.requireAdmin(orgId, callerId);
        if (projectId == null) {
            throw DomainException.notFound("Project not found");
        }
        ProjectEntity project = projectRepository.findByIdAndOrganizationId(projectId, orgId)
                .orElseThrow(() -> DomainException.notFound("Project not found"));
        projectRepository.delete(project);
        eventPublisher.publishEvent(new ProjectDeletedEvent(project.getId()));
    }

    @Transactional(readOnly = true)
    public Optional<Project> findById(UUID projectId) {
        if (projectId == null) {
            return Optional.empty();
        }
        return projectRepository.findById(projectId).map(ProjectEntity::toProject);
    }

    @Transactional(readOnly = true)
    public List<Project> findByRepoUrl(String repoUrl) {
        if (repoUrl == null || repoUrl.isBlank()) {
            return List.of();
        }
        String normalized;
        try {
            normalized = normalizeRepoUrl(repoUrl);
        } catch (IllegalArgumentException ex) {
            return List.of();
        }
        return projectRepository.findAllByRepoUrl(normalized).stream()
                .map(ProjectEntity::toProject)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProjectAccess requireProjectAccess(UUID projectId, UUID callerId) {
        return loadProjectAccess(projectId, callerId);
    }

    @Transactional(readOnly = true)
    public Project requireProjectAdmin(UUID projectId, UUID callerId) {
        ProjectAccess access = loadProjectAccess(projectId, callerId);
        if (access.role() != OrgRole.ADMIN) {
            throw DomainException.forbidden("Admin role required");
        }
        return access.project();
    }

    private ProjectAccess loadProjectAccess(UUID projectId, UUID callerId) {
        if (projectId == null) {
            throw DomainException.notFound("Project not found");
        }
        Project project = projectRepository.findById(projectId)
                .map(ProjectEntity::toProject)
                .orElseThrow(() -> DomainException.notFound("Project not found"));
        try {
            OrganizationMember membership = organizationService.requireMember(project.organizationId(), callerId);
            return new ProjectAccess(project, membership.role());
        } catch (DomainException ex) {
            if (ex.reason() == DomainException.Reason.NOT_FOUND) {
                throw DomainException.notFound("Project not found");
            }
            throw ex;
        }
    }

    static String normalizeRepoUrl(String repoUrl) {
        if (repoUrl == null || repoUrl.isBlank()) {
            throw new IllegalArgumentException("repoUrl must not be blank");
        }
        String trimmed = repoUrl.trim();
        if (!GITHUB_REPO_URL.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("repoUrl must be a valid https://github.com/<owner>/<repo> URL");
        }
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".git")) {
            lower = lower.substring(0, lower.length() - 4);
        }
        return lower;
    }
}
