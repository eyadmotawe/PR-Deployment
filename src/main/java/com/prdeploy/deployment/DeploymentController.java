package com.prdeploy.deployment;

import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DeploymentController {

    public record CreateDeploymentRequest(
            @NotNull @Positive Integer prNumber,
            @NotBlank
            @Pattern(
                    regexp = DeploymentService.COMMIT_SHA_PATTERN,
                    message = "must be a 7-40 character hexadecimal Git SHA"
            )
            String commitSha
    ) {
    }

    private final UserService userService;
    private final DeploymentService deploymentService;

    public DeploymentController(UserService userService, DeploymentService deploymentService) {
        this.userService = userService;
        this.deploymentService = deploymentService;
    }

    @PostMapping("/api/projects/{projectId}/deployments")
    public ResponseEntity<Deployment> createDeployment(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID projectId,
            @Valid @RequestBody CreateDeploymentRequest request
    ) {
        User caller = userService.requireUser(principal);
        Deployment created = deploymentService.createDeployment(
                projectId,
                caller.id(),
                request.prNumber(),
                request.commitSha()
        );
        HttpStatus status = created.status() == DeploymentStatus.QUEUED
                ? HttpStatus.ACCEPTED
                : HttpStatus.CREATED;
        return ResponseEntity
                .status(status)
                .location(URI.create("/api/deployments/" + created.id()))
                .body(created);
    }

    @GetMapping("/api/projects/{projectId}/deployments")
    public List<Deployment> listByProject(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID projectId
    ) {
        User caller = userService.requireUser(principal);
        return deploymentService.listByProject(projectId, caller.id());
    }

    @GetMapping("/api/deployments/{id}")
    public Deployment getDeployment(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID id
    ) {
        User caller = userService.requireUser(principal);
        return deploymentService.getDeployment(id, caller.id());
    }

    @PostMapping("/api/deployments/{id}/approve")
    public ResponseEntity<Deployment> approve(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID id
    ) {
        User caller = userService.requireUser(principal);
        Deployment approved = deploymentService.approve(id, caller.id());
        return ResponseEntity
                .accepted()
                .location(URI.create("/api/deployments/" + approved.id()))
                .body(approved);
    }

    @PostMapping("/api/deployments/{id}/reject")
    public Deployment reject(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID id
    ) {
        User caller = userService.requireUser(principal);
        return deploymentService.reject(id, caller.id());
    }

    @DeleteMapping("/api/deployments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDeployment(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID id
    ) {
        User caller = userService.requireUser(principal);
        deploymentService.deleteDeployment(id, caller.id());
    }
}
