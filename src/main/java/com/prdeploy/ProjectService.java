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
    private final Object lock = new Object();
    private final Map<UUID, Project> projectsById = new HashMap<>();

    public ProjectService(OrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    public Project createProject(UUID orgId, UUID callerId, String name, String repoUrl) {
        organizationService.requireAdmin(orgId, callerId);
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }

        String cleanName = name.trim();
        String cleanRepoUrl = normalizeRepoUrl(repoUrl);

        synchronized (lock) {
            boolean duplicate = projectsById.values().stream()
                    .anyMatch(project -> project.organizationId().equals(orgId)
                            && project.repoUrl().equals(cleanRepoUrl));
            if (duplicate) {
                throw DomainException.conflict("Project with this repository URL already exists in the organization");
            }

            Project project = new Project(UUID.randomUUID(), orgId, cleanName, cleanRepoUrl, Instant.now());
            projectsById.put(project.id(), project);
            return project;
        }
    }

    public List<Project> listProjects(UUID orgId, UUID callerId) {
        organizationService.requireMember(orgId, callerId);
        synchronized (lock) {
            return projectsById.values().stream()
                    .filter(project -> project.organizationId().equals(orgId))
                    .sorted(Comparator.comparing(Project::createdAt))
                    .toList();
        }
    }

    public void deleteProject(UUID orgId, UUID callerId, UUID projectId) {
        organizationService.requireAdmin(orgId, callerId);
        synchronized (lock) {
            Project project = projectsById.get(projectId);
            if (project == null || !project.organizationId().equals(orgId)) {
                throw DomainException.notFound("Project not found");
            }
            projectsById.remove(projectId);
        }
    }

    public ProjectAccess requireProjectAccess(UUID projectId, UUID callerId) {
        Project project = findById(projectId)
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

    public Project requireProjectAdmin(UUID projectId, UUID callerId) {
        ProjectAccess access = requireProjectAccess(projectId, callerId);
        if (access.role() != OrgRole.ADMIN) {
            throw DomainException.forbidden("Admin role required");
        }
        return access.project();
    }

    private Optional<Project> findById(UUID projectId) {
        if (projectId == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            return Optional.ofNullable(projectsById.get(projectId));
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
