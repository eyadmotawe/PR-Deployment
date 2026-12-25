package com.prdeploy.organization;

import java.time.Instant;
import java.util.UUID;

public record OrganizationMember(
        UUID organizationId,
        UUID userId,
        OrgRole role,
        Instant createdAt
) {
}
