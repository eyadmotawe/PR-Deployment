package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DockerBuildRunnerTest {

    @Test
    void dockerRunCommandEnforcesContainerIsolationFlags() {
        DockerBuildRunner runner = new DockerBuildRunner("prdeploy-preview", 8080, 120, 300, 262144);
        UUID projectId = UUID.fromString("a1b2c3d4-1111-2222-3333-444455556666");

        List<String> cmd = runner.buildDockerRunCommand(
                projectId,
                42,
                "prdeploy-pr-42-a1b2c3d4",
                "prdeploy-pr-42-a1b2c3d4:latest"
        );

        assertEquals(List.of(
                "docker", "run", "-d",
                "--name", "prdeploy-pr-42-a1b2c3d4",
                "--network", "prdeploy-preview",
                "--memory=256m",
                "--cpus=0.5",
                "--pids-limit=64",
                "--cap-drop=ALL",
                "--security-opt=no-new-privileges",
                "--label", "managed-by=prdeploy",
                "--label", "prdeploy.project=" + projectId,
                "--label", "prdeploy.pr=42",
                "-e", "PORT=8080",
                "prdeploy-pr-42-a1b2c3d4:latest"
        ), cmd);
    }

    @Test
    void runCommandCapturesOutputAndEnforcesTimeoutAndLogCap(@TempDir Path tempDir) {
        DockerBuildRunner runner = new DockerBuildRunner("prdeploy-preview", 8080, 10, 10, 128);

        DockerBuildRunner.CommandResult echo = runner.runCommand(
                List.of("echo", "hello-prdeploy"),
                tempDir,
                Duration.ofSeconds(5)
        );
        assertTrue(echo.succeeded());
        assertEquals("hello-prdeploy", echo.output().trim());

        DockerBuildRunner.CommandResult timedOut = runner.runCommand(
                List.of("sleep", "5"),
                tempDir,
                Duration.ofMillis(150)
        );
        assertFalse(timedOut.succeeded());
        assertTrue(timedOut.timedOut());
        assertTrue(timedOut.output().contains("timed out"));

        // Produce >128 bytes of output to confirm log truncation without pipe deadlock.
        DockerBuildRunner.CommandResult noisy = runner.runCommand(
                List.of("seq", "1", "500"),
                tempDir,
                Duration.ofSeconds(5)
        );
        assertTrue(noisy.succeeded());
        assertTrue(noisy.output().contains("[build logs truncated]"));
    }

    @Test
    void buildFailsCleanlyWhenRepositoryHasNoDockerfile(@TempDir Path repoDir) throws Exception {
        DockerBuildRunner runner = new DockerBuildRunner("prdeploy-preview", 8080, 30, 30, 65536);

        // Initialize a minimal local git repository with no Dockerfile.
        assertTrue(runner.runCommand(List.of("git", "init"), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "config", "user.email", "test@example.com"), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "config", "user.name", "Tester"), repoDir, Duration.ofSeconds(10)).succeeded());
        Files.writeString(repoDir.resolve("README.md"), "no dockerfile here\n");
        assertTrue(runner.runCommand(List.of("git", "add", "README.md"), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "commit", "-m", "initial"), repoDir, Duration.ofSeconds(10)).succeeded());
        String sha = runner.runCommand(List.of("git", "rev-parse", "HEAD"), repoDir, Duration.ofSeconds(10)).output().trim();

        DockerBuildRunner.BuildResult result = runner.buildAndStart(
                UUID.randomUUID(),
                UUID.randomUUID(),
                repoDir.toUri().toString(),
                9,
                sha
        );

        assertFalse(result.succeeded());
        assertTrue(result.buildLogs().contains("does not contain a Dockerfile"));
    }
}
