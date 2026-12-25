package com.prdeploy;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrganizationRepository extends JpaRepository<OrganizationEntity, UUID> {

    boolean existsBySlug(String slug);

    @Query("""
            SELECT o
            FROM OrganizationEntity o
            JOIN OrganizationMemberEntity m ON m.organizationId = o.id
            WHERE m.userId = :userId
            ORDER BY o.createdAt ASC, o.id ASC
            """)
    List<OrganizationEntity> findAllByMemberUserId(@Param("userId") UUID userId);
}
