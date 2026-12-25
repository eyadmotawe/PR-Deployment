package com.prdeploy;

import java.time.Instant;
import java.util.UUID;

public record User(
        UUID id,
        long githubId,
        String username,
        String displayName,
        String avatarUrl,
        Instant createdAt
) {
}
