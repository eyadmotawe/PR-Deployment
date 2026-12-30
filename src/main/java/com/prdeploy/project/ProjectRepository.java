package com.prdeploy.project;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ProjectRepository extends JpaRepository<ProjectEntity, UUID> {

    boolean existsByOrganizationIdAndRepoUrl(UUID organizationId, String repoUrl);

    List<ProjectEntity> findByOrganizationIdOrderByCreatedAtAscIdAsc(UUID organizationId);

    Optional<ProjectEntity> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<ProjectEntity> findAllByRepoUrl(String repoUrl);
}
