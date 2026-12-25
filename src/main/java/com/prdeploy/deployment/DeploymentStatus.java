package com.prdeploy.deployment;

import com.prdeploy.DomainException;
import java.util.Set;

public enum DeploymentStatus {
    PENDING_APPROVAL,
    REJECTED,
    QUEUED,
    BUILDING,
    READY,
    FAILED,
    DESTROYED;

    public Set<DeploymentStatus> allowedTransitions() {
        return switch (this) {
            case PENDING_APPROVAL -> Set.of(QUEUED, REJECTED);
            case QUEUED -> Set.of(BUILDING, FAILED, DESTROYED);
            case BUILDING -> Set.of(READY, FAILED, DESTROYED);
            case READY, FAILED -> Set.of(DESTROYED);
            case REJECTED, DESTROYED -> Set.of();
        };
    }

    public boolean canTransitionTo(DeploymentStatus target) {
        return target != null && allowedTransitions().contains(target);
    }

    public DeploymentStatus transitionTo(DeploymentStatus target) {
        if (target == null) {
            throw new IllegalArgumentException("target status must not be null");
        }
        if (!canTransitionTo(target)) {
            throw DomainException.conflict(
                    "Invalid deployment status transition: " + this + " -> " + target
            );
        }
        return target;
    }

    public boolean isTerminal() {
        return allowedTransitions().isEmpty();
    }
}
