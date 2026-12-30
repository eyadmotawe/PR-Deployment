package com.prdeploy.organization;

import com.prdeploy.DomainException;
import com.prdeploy.user.User;
import com.prdeploy.user.UserService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository memberRepository;

    public OrganizationService(
            UserService userService,
            OrganizationRepository organizationRepository,
            OrganizationMemberRepository memberRepository
    ) {
        this.userService = userService;
        this.organizationRepository = organizationRepository;
        this.memberRepository = memberRepository;
    }

    @Transactional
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

        if (organizationRepository.existsBySlug(cleanSlug)) {
            throw DomainException.conflict("Organization slug already exists");
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        OrganizationEntity org = new OrganizationEntity(UUID.randomUUID(), cleanName, cleanSlug, now);
        organizationRepository.saveAndFlush(org);

        OrganizationMemberEntity founder = new OrganizationMemberEntity(org.getId(), creator.id(), OrgRole.ADMIN, now);
        memberRepository.save(founder);

        return org.toOrganization();
    }

    @Transactional(readOnly = true)
    public List<Organization> listForUser(UUID userId) {
        if (userId == null) {
            return List.of();
        }
        return organizationRepository.findAllByMemberUserId(userId).stream()
                .map(OrganizationEntity::toOrganization)
                .toList();
    }

    @Transactional(readOnly = true)
    public OrganizationDetail getOrganization(UUID orgId, UUID callerId) {
        OrganizationMemberEntity caller = requireMemberEntity(orgId, callerId);
        OrganizationEntity org = organizationRepository.findById(orgId)
                .orElseThrow(() -> DomainException.notFound("Organization not found"));
        List<MemberView> members = memberRepository.findMemberViewsByOrganizationId(orgId);
        return new OrganizationDetail(
                org.getId(),
                org.getName(),
                org.getSlug(),
                org.getCreatedAt(),
                caller.getRole(),
                members
        );
    }

    @Transactional
    public MemberView addMember(UUID orgId, UUID callerId, String username, OrgRole role) {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        requireAdminEntity(orgId, callerId);

        User target = userService.findByUsername(username)
                .orElseThrow(() -> DomainException.notFound("User not found"));

        if (memberRepository.existsByOrganizationIdAndUserId(orgId, target.id())) {
            throw DomainException.conflict("User is already a member of this organization");
        }

        OrganizationMemberEntity added = new OrganizationMemberEntity(
                orgId,
                target.id(),
                role,
                Instant.now().truncatedTo(ChronoUnit.MICROS)
        );
        memberRepository.save(added);
        return new MemberView(
                target.id(),
                target.username(),
                target.displayName(),
                target.avatarUrl(),
                added.getRole(),
                added.getCreatedAt()
        );
    }

    @Transactional
    public MemberView updateMemberRole(UUID orgId, UUID callerId, UUID targetUserId, OrgRole newRole) {
        if (newRole == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        lockOrganization(orgId);
        requireAdminEntity(orgId, callerId);

        if (targetUserId == null) {
            throw DomainException.notFound("Organization member not found");
        }
        OrganizationMemberEntity existing = memberRepository.findByOrganizationIdAndUserId(orgId, targetUserId)
                .orElseThrow(() -> DomainException.notFound("Organization member not found"));

        if (existing.getRole() == OrgRole.ADMIN
                && newRole != OrgRole.ADMIN
                && memberRepository.countByOrganizationIdAndRole(orgId, OrgRole.ADMIN) <= 1) {
            throw DomainException.conflict("Cannot demote the last admin of an organization");
        }

        existing.setRole(newRole);
        User user = userService.findById(existing.getUserId())
                .orElseThrow(() -> new IllegalStateException("User missing for member " + existing.getUserId()));
        return new MemberView(
                user.id(),
                user.username(),
                user.displayName(),
                user.avatarUrl(),
                existing.getRole(),
                existing.getCreatedAt()
        );
    }

    @Transactional
    public void removeMember(UUID orgId, UUID callerId, UUID targetUserId) {
        lockOrganization(orgId);
        requireAdminEntity(orgId, callerId);

        if (targetUserId == null) {
            throw DomainException.notFound("Organization member not found");
        }
        OrganizationMemberEntity existing = memberRepository.findByOrganizationIdAndUserId(orgId, targetUserId)
                .orElseThrow(() -> DomainException.notFound("Organization member not found"));

        if (existing.getRole() == OrgRole.ADMIN
                && memberRepository.countByOrganizationIdAndRole(orgId, OrgRole.ADMIN) <= 1) {
            throw DomainException.conflict("Cannot remove the last admin of an organization");
        }

        memberRepository.delete(existing);
    }

    @Transactional(readOnly = true)
    public OrganizationMember requireMember(UUID orgId, UUID userId) {
        return requireMemberEntity(orgId, userId).toOrganizationMember();
    }

    @Transactional(readOnly = true)
    public OrganizationMember requireAdmin(UUID orgId, UUID userId) {
        return requireAdminEntity(orgId, userId).toOrganizationMember();
    }

    @Transactional(readOnly = true)
    public Optional<OrgRole> findRole(UUID orgId, UUID userId) {
        if (orgId == null || userId == null) {
            return Optional.empty();
        }
        return memberRepository.findByOrganizationIdAndUserId(orgId, userId)
                .map(OrganizationMemberEntity::getRole);
    }

    private void lockOrganization(UUID orgId) {
        if (orgId == null) {
            throw DomainException.notFound("Organization not found");
        }
        organizationRepository.findByIdForUpdate(orgId)
                .orElseThrow(() -> DomainException.notFound("Organization not found"));
    }

    private OrganizationMemberEntity requireMemberEntity(UUID orgId, UUID userId) {
        if (orgId == null || userId == null) {
            throw DomainException.notFound("Organization not found");
        }
        return memberRepository.findByOrganizationIdAndUserId(orgId, userId)
                .orElseThrow(() -> DomainException.notFound("Organization not found"));
    }

    private OrganizationMemberEntity requireAdminEntity(UUID orgId, UUID userId) {
        OrganizationMemberEntity member = requireMemberEntity(orgId, userId);
        if (member.getRole() != OrgRole.ADMIN) {
            throw DomainException.forbidden("Admin role required");
        }
        return member;
    }
}
