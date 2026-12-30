package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class PreviewNamingTest {

    @Test
    void derivesDeterministicProjectScopedNamesAndUrls() {
        UUID projectId = UUID.fromString("A1B2C3D4-1111-2222-3333-444455556666");

        assertEquals("a1b2c3d4", PreviewNaming.shortProjectId(projectId));
        assertEquals("pr-42-a1b2c3d4", PreviewNaming.routeKey(projectId, 42));
        assertEquals("prdeploy-pr-42-a1b2c3d4", PreviewNaming.containerName(projectId, 42));
        assertEquals("prdeploy-pr-42-a1b2c3d4:latest", PreviewNaming.imageTag(projectId, 42));
        assertEquals("pr-42-a1b2c3d4.localhost", PreviewNaming.hostName(projectId, 42, "localhost"));
        assertEquals("http://pr-42-a1b2c3d4.localhost", PreviewNaming.previewUrl(projectId, 42, "localhost", 80));
        assertEquals("http://pr-42-a1b2c3d4.localhost:8088", PreviewNaming.previewUrl(projectId, 42, "localhost", 8088));
    }

    @Test
    void isolatesSamePrNumberAcrossDifferentProjects() {
        UUID projectA = UUID.fromString("11111111-0000-0000-0000-000000000001");
        UUID projectB = UUID.fromString("22222222-0000-0000-0000-000000000002");

        assertNotEquals(PreviewNaming.routeKey(projectA, 7), PreviewNaming.routeKey(projectB, 7));
        assertNotEquals(PreviewNaming.containerName(projectA, 7), PreviewNaming.containerName(projectB, 7));
    }

    @Test
    void rejectsInvalidInputs() {
        UUID projectId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> PreviewNaming.shortProjectId(null));
        assertThrows(IllegalArgumentException.class, () -> PreviewNaming.routeKey(projectId, 0));
        assertThrows(IllegalArgumentException.class, () -> PreviewNaming.routeKey(projectId, -5));
    }
}
