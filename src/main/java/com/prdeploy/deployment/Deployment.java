package com.prdeploy.deployment;

import java.time.Instant;
import java.util.UUID;

public record Deployment(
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
}
