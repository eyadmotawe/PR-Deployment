package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prdeploy.DomainException;
import org.junit.jupiter.api.Test;

class DeploymentStatusTest {

    @Test
    void happyPathTransitionsSucceed() {
        assertEquals(DeploymentStatus.QUEUED, DeploymentStatus.PENDING_APPROVAL.transitionTo(DeploymentStatus.QUEUED));
        assertEquals(DeploymentStatus.BUILDING, DeploymentStatus.QUEUED.transitionTo(DeploymentStatus.BUILDING));
        assertEquals(DeploymentStatus.READY, DeploymentStatus.BUILDING.transitionTo(DeploymentStatus.READY));
        assertEquals(DeploymentStatus.DESTROYED, DeploymentStatus.READY.transitionTo(DeploymentStatus.DESTROYED));

        assertEquals(DeploymentStatus.REJECTED, DeploymentStatus.PENDING_APPROVAL.transitionTo(DeploymentStatus.REJECTED));
        assertEquals(DeploymentStatus.FAILED, DeploymentStatus.BUILDING.transitionTo(DeploymentStatus.FAILED));
        assertEquals(DeploymentStatus.DESTROYED, DeploymentStatus.FAILED.transitionTo(DeploymentStatus.DESTROYED));
    }

    @Test
    void exhaustiveTransitionMatrixMatchesAllowedTransitions() {
        for (DeploymentStatus from : DeploymentStatus.values()) {
            for (DeploymentStatus to : DeploymentStatus.values()) {
                if (from.allowedTransitions().contains(to)) {
                    assertTrue(from.canTransitionTo(to));
                    assertEquals(to, from.transitionTo(to));
                } else {
                    assertFalse(from.canTransitionTo(to));
                    DomainException ex = assertThrows(DomainException.class, () -> from.transitionTo(to));
                    assertEquals(DomainException.Reason.CONFLICT, ex.reason());
                }
            }
        }
    }

    @Test
    void specificIllegalTransitionsFailWithConflict() {
        assertEquals(
                DomainException.Reason.CONFLICT,
                assertThrows(DomainException.class,
                        () -> DeploymentStatus.REJECTED.transitionTo(DeploymentStatus.QUEUED)).reason()
        );
        assertEquals(
                DomainException.Reason.CONFLICT,
                assertThrows(DomainException.class,
                        () -> DeploymentStatus.DESTROYED.transitionTo(DeploymentStatus.READY)).reason()
        );
        assertEquals(
                DomainException.Reason.CONFLICT,
                assertThrows(DomainException.class,
                        () -> DeploymentStatus.PENDING_APPROVAL.transitionTo(DeploymentStatus.READY)).reason()
        );
    }

    @Test
    void terminalStatesAreRejectedAndDestroyedOnly() {
        assertTrue(DeploymentStatus.REJECTED.isTerminal());
        assertTrue(DeploymentStatus.DESTROYED.isTerminal());

        assertFalse(DeploymentStatus.PENDING_APPROVAL.isTerminal());
        assertFalse(DeploymentStatus.QUEUED.isTerminal());
        assertFalse(DeploymentStatus.BUILDING.isTerminal());
        assertFalse(DeploymentStatus.READY.isTerminal());
        assertFalse(DeploymentStatus.FAILED.isTerminal());
    }

    @Test
    void nullTargetIsRejected() {
        assertFalse(DeploymentStatus.PENDING_APPROVAL.canTransitionTo(null));
        assertThrows(IllegalArgumentException.class, () -> DeploymentStatus.PENDING_APPROVAL.transitionTo(null));
    }
}
