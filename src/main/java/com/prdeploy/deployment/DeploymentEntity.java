package com.prdeploy.deployment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "deployments")
class DeploymentEntity {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "pr_number", nullable = false)
    private int prNumber;

    @Column(name = "commit_sha", nullable = false, length = 40)
    private String commitSha;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DeploymentStatus status;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "approved_by")
    private UUID approvedBy;

    @Column(name = "preview_url", columnDefinition = "TEXT")
    private String previewUrl;

    @Column(name = "build_logs", columnDefinition = "TEXT")
    private String buildLogs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected DeploymentEntity() {
    }

    public DeploymentEntity(
            UUID id,
            UUID projectId,
            int prNumber,
            String commitSha,
            DeploymentStatus status,
            UUID requestedBy,
            UUID approvedBy,
            String previewUrl,
            String buildLogs,
            Instant createdAt
    ) {
        this.id = id;
        this.projectId = projectId;
        this.prNumber = prNumber;
        this.commitSha = commitSha;
        this.status = status;
        this.requestedBy = requestedBy;
        this.approvedBy = approvedBy;
        this.previewUrl = previewUrl;
        this.buildLogs = buildLogs;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getProjectId() {
        return projectId;
    }

    public int getPrNumber() {
        return prNumber;
    }

    public String getCommitSha() {
        return commitSha;
    }

    public DeploymentStatus getStatus() {
        return status;
    }

    public void transitionTo(DeploymentStatus target) {
        this.status = this.status.transitionTo(target);
    }

    public UUID getRequestedBy() {
        return requestedBy;
    }

    public UUID getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(UUID approvedBy) {
        this.approvedBy = approvedBy;
    }

    public String getPreviewUrl() {
        return previewUrl;
    }

    public void setPreviewUrl(String previewUrl) {
        this.previewUrl = previewUrl;
    }

    public String getBuildLogs() {
        return buildLogs;
    }

    public void setBuildLogs(String buildLogs) {
        this.buildLogs = buildLogs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Deployment toDeployment() {
        return new Deployment(
                id,
                projectId,
                prNumber,
                commitSha,
                status,
                requestedBy,
                approvedBy,
                previewUrl,
                buildLogs,
                createdAt
        );
    }
}
