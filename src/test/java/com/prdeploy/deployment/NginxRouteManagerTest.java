package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NginxRouteManagerTest {

    @Test
    void renderConfigUsesDynamicDockerDnsAndProjectScopedHost() {
        DockerBuildRunner runner = mock(DockerBuildRunner.class);
        NginxRouteManager manager = new NginxRouteManager(
                runner, true, "/tmp", "prdeploy-nginx", "localhost", 8080
        );
        UUID projectId = UUID.fromString("a1b2c3d4-1111-2222-3333-444455556666");

        String config = manager.renderConfig(projectId, 42);

        assertTrue(config.contains("server_name pr-42-a1b2c3d4.localhost;"));
        assertTrue(config.contains("resolver 127.0.0.11 valid=10s ipv6=off;"));
        assertTrue(config.contains("set $upstream http://prdeploy-pr-42-a1b2c3d4:8080;"));
        assertTrue(config.contains("proxy_pass $upstream;"));
    }

    @Test
    void upsertRouteWritesConfigValidatesAndReloads(@TempDir Path confDir) {
        DockerBuildRunner runner = mock(DockerBuildRunner.class);
        when(runner.runCommand(any(), any(), any()))
                .thenReturn(new DockerBuildRunner.CommandResult(0, false, "ok"));

        NginxRouteManager manager = new NginxRouteManager(
                runner, true, confDir.toString(), "prdeploy-nginx", "localhost", 8080
        );
        UUID projectId = UUID.fromString("a1b2c3d4-1111-2222-3333-444455556666");

        manager.upsertRoute(projectId, 7);

        Path routeFile = confDir.resolve("pr-7-a1b2c3d4.conf");
        assertTrue(Files.isRegularFile(routeFile));
        verify(runner).runCommand(eq(List.of("docker", "exec", "prdeploy-nginx", "nginx", "-t")), any(), any());
        verify(runner).runCommand(eq(List.of("docker", "exec", "prdeploy-nginx", "nginx", "-s", "reload")), any(), any());

        manager.removeRoute(projectId, 7);
        assertFalse(Files.exists(routeFile));
    }

    @Test
    void upsertRouteRollsBackFileWhenNginxValidationFails(@TempDir Path confDir) {
        DockerBuildRunner runner = mock(DockerBuildRunner.class);
        when(runner.runCommand(eq(List.of("docker", "exec", "prdeploy-nginx", "nginx", "-t")), any(), any()))
                .thenReturn(new DockerBuildRunner.CommandResult(1, false, "syntax error"));

        NginxRouteManager manager = new NginxRouteManager(
                runner, true, confDir.toString(), "prdeploy-nginx", "localhost", 8080
        );
        UUID projectId = UUID.fromString("a1b2c3d4-1111-2222-3333-444455556666");

        assertThrows(IllegalStateException.class, () -> manager.upsertRoute(projectId, 13));
        assertFalse(Files.exists(confDir.resolve("pr-13-a1b2c3d4.conf")));
    }

    @Test
    void removeProjectRoutesDeletesOnlyTargetProjectFiles(@TempDir Path confDir) throws Exception {
        DockerBuildRunner runner = mock(DockerBuildRunner.class);
        when(runner.runCommand(any(), any(), any()))
                .thenReturn(new DockerBuildRunner.CommandResult(0, false, "ok"));

        NginxRouteManager manager = new NginxRouteManager(
                runner, true, confDir.toString(), "prdeploy-nginx", "localhost", 8080
        );
        UUID projectA = UUID.fromString("aaaaaaaa-1111-2222-3333-444455556666");
        UUID projectB = UUID.fromString("bbbbbbbb-1111-2222-3333-444455556666");

        Files.writeString(confDir.resolve("00-default.conf"), "default");
        Files.writeString(confDir.resolve("pr-1-aaaaaaaa.conf"), "a1");
        Files.writeString(confDir.resolve("pr-2-aaaaaaaa.conf"), "a2");
        Files.writeString(confDir.resolve("pr-1-bbbbbbbb.conf"), "b1");

        manager.removeProjectRoutes(projectA);

        assertTrue(Files.exists(confDir.resolve("00-default.conf")));
        assertFalse(Files.exists(confDir.resolve("pr-1-aaaaaaaa.conf")));
        assertFalse(Files.exists(confDir.resolve("pr-2-aaaaaaaa.conf")));
        assertTrue(Files.exists(confDir.resolve("pr-1-bbbbbbbb.conf")));
        assertTrue(projectB != null);
    }
}
