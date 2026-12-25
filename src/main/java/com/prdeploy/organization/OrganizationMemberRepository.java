package com.prdeploy.organization;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface OrganizationMemberRepository extends JpaRepository<OrganizationMemberEntity, OrganizationMemberId> {

    Optional<OrganizationMemberEntity> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    long countByOrganizationIdAndRole(UUID organizationId, OrgRole role);

    @Query("""
            SELECT new com.prdeploy.organization.OrganizationService$MemberView(
                u.id,
                u.username,
                u.displayName,
                u.avatarUrl,
                m.role,
                m.createdAt
            )
            FROM OrganizationMemberEntity m
            JOIN UserEntity u ON u.id = m.userId
            WHERE m.organizationId = :orgId
            ORDER BY m.createdAt ASC, u.id ASC
            """)
    List<OrganizationService.MemberView> findMemberViewsByOrganizationId(@Param("orgId") UUID orgId);
}
