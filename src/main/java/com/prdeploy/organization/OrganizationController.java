package com.prdeploy.organization;

import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orgs")
class OrganizationController {

    public record CreateOrgRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank
            @Size(min = 2, max = 50)
            @Pattern(
                    regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$",
                    message = "must be lowercase alphanumeric with single hyphens"
            )
            String slug
    ) {
    }

    public record AddMemberRequest(
            @NotBlank String username,
            @NotNull OrgRole role
    ) {
    }

    public record UpdateMemberRoleRequest(
            @NotNull OrgRole role
    ) {
    }

    private final UserService userService;
    private final OrganizationService organizationService;

    public OrganizationController(UserService userService, OrganizationService organizationService) {
        this.userService = userService;
        this.organizationService = organizationService;
    }

    @PostMapping
    public ResponseEntity<Organization> createOrganization(
            @AuthenticationPrincipal OAuth2User principal,
            @Valid @RequestBody CreateOrgRequest request
    ) {
        User caller = userService.requireUser(principal);
        Organization created = organizationService.createOrganization(caller, request.name(), request.slug());
        return ResponseEntity
                .created(URI.create("/api/orgs/" + created.id()))
                .body(created);
    }

    @GetMapping
    public List<Organization> listOrganizations(@AuthenticationPrincipal OAuth2User principal) {
        User caller = userService.requireUser(principal);
        return organizationService.listForUser(caller.id());
    }

    @GetMapping("/{orgId}")
    public OrganizationService.OrganizationDetail getOrganization(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId
    ) {
        User caller = userService.requireUser(principal);
        return organizationService.getOrganization(orgId, caller.id());
    }

    @PostMapping("/{orgId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationService.MemberView addMember(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId,
            @Valid @RequestBody AddMemberRequest request
    ) {
        User caller = userService.requireUser(principal);
        return organizationService.addMember(orgId, caller.id(), request.username(), request.role());
    }

    @PatchMapping("/{orgId}/members/{userId}")
    public OrganizationService.MemberView updateMemberRole(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateMemberRoleRequest request
    ) {
        User caller = userService.requireUser(principal);
        return organizationService.updateMemberRole(orgId, caller.id(), userId, request.role());
    }

    @DeleteMapping("/{orgId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(
            @AuthenticationPrincipal OAuth2User principal,
            @PathVariable UUID orgId,
            @PathVariable UUID userId
    ) {
        User caller = userService.requireUser(principal);
        organizationService.removeMember(orgId, caller.id(), userId);
    }
}
