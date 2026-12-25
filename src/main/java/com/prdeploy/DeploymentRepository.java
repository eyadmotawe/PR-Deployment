package com.prdeploy;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeploymentRepository extends JpaRepository<DeploymentEntity, UUID> {

    List<DeploymentEntity> findByProjectIdOrderByCreatedAtDescIdDesc(UUID projectId);
}
