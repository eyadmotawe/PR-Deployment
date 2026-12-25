package com.prdeploy;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class OrganizationService {

    public record MemberView(
            UUID userId,
            String username,
            String displayName,
            String avatarUrl,
            OrgRole role,
            Instant joinedAt
    ) {
    }

    public record OrganizationDetail(
            UUID id,
            String name,
            String slug,
            Instant createdAt,
            OrgRole myRole,
            List<MemberView> members
    ) {
    }

    private final UserService userService;
    private final Object lock = new Object();
    private final Map<UUID, Organization> orgsById = new HashMap<>();
    private final Map<UUID, Map<UUID, OrganizationMember>> membersByOrgId = new HashMap<>();

    public OrganizationService(UserService userService) {
        this.userService = userService;
    }

    public Organization createOrganization(User creator, String name, String slug) {
        if (creator == null) {
            throw new IllegalArgumentException("creator must not be null");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (slug == null || slug.isBlank()) {
            throw new IllegalArgumentException("slug must not be blank");
        }

        String cleanName = name.trim();
        String cleanSlug = slug.trim().toLowerCase(Locale.ROOT);

        synchronized (lock) {
            boolean slugTaken = orgsById.values().stream()
                    .anyMatch(org -> org.slug().equals(cleanSlug));
            if (slugTaken) {
                throw DomainException.conflict("Organization slug already exists");
            }

            Instant now = Instant.now();
            Organization org = new Organization(UUID.randomUUID(), cleanName, cleanSlug, now);
            OrganizationMember founder = new OrganizationMember(org.id(), creator.id(), OrgRole.ADMIN, now);

            orgsById.put(org.id(), org);
            Map<UUID, OrganizationMember> members = new HashMap<>();
            members.put(creator.id(), founder);
            membersByOrgId.put(org.id(), members);

            return org;
        }
    }

    public List<Organization> listForUser(UUID userId) {
        if (userId == null) {
            return List.of();
        }
        synchronized (lock) {
            return membersByOrgId.entrySet().stream()
                    .filter(entry -> entry.getValue().containsKey(userId))
                    .map(entry -> orgsById.get(entry.getKey()))
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(Organization::createdAt))
                    .toList();
        }
    }

    public OrganizationDetail getOrganization(UUID orgId, UUID callerId) {
        synchronized (lock) {
            OrganizationMember caller = requireMemberLocked(orgId, callerId);
            Organization org = orgsById.get(orgId);
            List<MemberView> members = membersByOrgId.get(orgId).values().stream()
                    .sorted(Comparator.comparing(OrganizationMember::createdAt))
                    .map(this::toMemberView)
                    .toList();
            return new OrganizationDetail(
                    org.id(),
                    org.name(),
                    org.slug(),
                    org.createdAt(),
                    caller.role(),
                    members
            );
        }
    }

    public MemberView addMember(UUID orgId, UUID callerId, String username, OrgRole role) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        String normalizedUsername = username == null ? null : username.trim();
        synchronized (lock) {
            requireAdminLocked(orgId, callerId);
            User target = userService.findByUsername(normalizedUsername)
                    .orElseThrow(() -> DomainException.notFound("User not found"));

            Map<UUID, OrganizationMember> members = membersByOrgId.get(orgId);
            if (members.containsKey(target.id())) {
                throw DomainException.conflict("User is already a member of this organization");
            }

            OrganizationMember added = new OrganizationMember(orgId, target.id(), role, Instant.now());
            members.put(target.id(), added);
            return new MemberView(
                    target.id(),
                    target.username(),
                    target.displayName(),
                    target.avatarUrl(),
                    added.role(),
                    added.createdAt()
            );
        }
    }

    public MemberView updateMemberRole(UUID orgId, UUID callerId, UUID targetUserId, OrgRole newRole) {
        if (newRole == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        synchronized (lock) {
            requireAdminLocked(orgId, callerId);
            Map<UUID, OrganizationMember> members = membersByOrgId.get(orgId);
            OrganizationMember existing = members.get(targetUserId);
            if (existing == null) {
                throw DomainException.notFound("Organization member not found");
            }
            if (existing.role() == OrgRole.ADMIN && newRole != OrgRole.ADMIN && countAdmins(members) <= 1) {
                throw DomainException.conflict("Cannot demote the last admin of an organization");
            }

            OrganizationMember updated = new OrganizationMember(
                    existing.organizationId(),
                    existing.userId(),
                    newRole,
                    existing.createdAt()
            );
            members.put(targetUserId, updated);
            return toMemberView(updated);
        }
    }

    public void removeMember(UUID orgId, UUID callerId, UUID targetUserId) {
        synchronized (lock) {
            requireAdminLocked(orgId, callerId);
            Map<UUID, OrganizationMember> members = membersByOrgId.get(orgId);
            OrganizationMember existing = members.get(targetUserId);
            if (existing == null) {
                throw DomainException.notFound("Organization member not found");
            }
            if (existing.role() == OrgRole.ADMIN && countAdmins(members) <= 1) {
                throw DomainException.conflict("Cannot remove the last admin of an organization");
            }
            members.remove(targetUserId);
        }
    }

    public OrganizationMember requireMember(UUID orgId, UUID userId) {
        synchronized (lock) {
            return requireMemberLocked(orgId, userId);
        }
    }

    public OrganizationMember requireAdmin(UUID orgId, UUID userId) {
        synchronized (lock) {
            return requireAdminLocked(orgId, userId);
        }
    }

    private OrganizationMember requireMemberLocked(UUID orgId, UUID userId) {
        if (orgId == null || userId == null) {
            throw DomainException.notFound("Organization not found");
        }
        Map<UUID, OrganizationMember> members = membersByOrgId.get(orgId);
        if (members == null) {
            throw DomainException.notFound("Organization not found");
        }
        OrganizationMember member = members.get(userId);
        if (member == null) {
            throw DomainException.notFound("Organization not found");
        }
        return member;
    }

    private OrganizationMember requireAdminLocked(UUID orgId, UUID userId) {
        OrganizationMember member = requireMemberLocked(orgId, userId);
        if (member.role() != OrgRole.ADMIN) {
            throw DomainException.forbidden("Admin role required");
        }
        return member;
    }

    private long countAdmins(Map<UUID, OrganizationMember> members) {
        return members.values().stream()
                .filter(member -> member.role() == OrgRole.ADMIN)
                .count();
    }

    private MemberView toMemberView(OrganizationMember member) {
        User user = userService.findById(member.userId())
                .orElseThrow(() -> new IllegalStateException("User missing for member " + member.userId()));
        return new MemberView(
                user.id(),
                user.username(),
                user.displayName(),
                user.avatarUrl(),
                member.role(),
                member.createdAt()
        );
    }
}
