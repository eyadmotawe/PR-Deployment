package com.prdeploy.project;

import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orgs/{orgId}/projects")
class ProjectController {

    public record CreateProjectRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank
            @Size(max = 255)
            @Pattern(
                    regexp = ProjectService.GITHUB_REPO_URL_PATTERN,
                    message = "must be a valid https://github.com/<owner>/<repo> URL"
            )
            String repoUrl
    ) {
    }

    private final UserService userService;
    private final ProjectService projectService;

    public ProjectController(UserService userService, ProjectService projectService) {
        this.userService = userService;
        this.projectService = projectService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Project createProject(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId,
            @Valid @RequestBody CreateProjectRequest request
    ) {
        User caller = userService.requireUser(principal);
        return projectService.createProject(orgId, caller.id(), request.name(), request.repoUrl());
    }

    @GetMapping
    public List<Project> listProjects(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId
    ) {
        User caller = userService.requireUser(principal);
        return projectService.listProjects(orgId, caller.id());
    }

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProject(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId,
            @PathVariable UUID projectId
    ) {
        User caller = userService.requireUser(principal);
        projectService.deleteProject(orgId, caller.id(), projectId);
    }
}
