package com.prdeploy;

import java.time.Instant;
import java.util.UUID;

public record Project(
        UUID id,
        UUID organizationId,
        String name,
        String repoUrl,
        Instant createdAt
) {
}
