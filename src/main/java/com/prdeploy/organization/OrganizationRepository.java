package com.prdeploy.organization;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface OrganizationRepository extends JpaRepository<OrganizationEntity, UUID> {

    boolean existsBySlug(String slug);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrganizationEntity o WHERE o.id = :id")
    Optional<OrganizationEntity> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT o
            FROM OrganizationEntity o
            JOIN OrganizationMemberEntity m ON m.organizationId = o.id
            WHERE m.userId = :userId
            ORDER BY o.createdAt ASC, o.id ASC
            """)
    List<OrganizationEntity> findAllByMemberUserId(@Param("userId") UUID userId);
}
