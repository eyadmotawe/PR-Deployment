package com.prdeploy.organization;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

public class OrganizationMemberId implements Serializable {

    private UUID organizationId;
    private UUID userId;

    public OrganizationMemberId() {
    }

    public OrganizationMemberId(UUID organizationId, UUID userId) {
        this.organizationId = organizationId;
        this.userId = userId;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getUserId() {
        return userId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof OrganizationMemberId other)) {
            return false;
        }
        return Objects.equals(organizationId, other.organizationId)
                && Objects.equals(userId, other.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(organizationId, userId);
    }
}
