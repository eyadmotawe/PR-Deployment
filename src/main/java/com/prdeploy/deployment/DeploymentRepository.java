package com.prdeploy.deployment;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface DeploymentRepository extends JpaRepository<DeploymentEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DeploymentEntity d WHERE d.id = :id")
    Optional<DeploymentEntity> findByIdForUpdate(@Param("id") UUID id);

    List<DeploymentEntity> findByProjectIdOrderByCreatedAtDescIdDesc(UUID projectId);
}
