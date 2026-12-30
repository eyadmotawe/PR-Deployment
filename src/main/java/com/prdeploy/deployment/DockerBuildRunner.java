package com.prdeploy.deployment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class DockerBuildRunner {

    private static final Logger log = LoggerFactory.getLogger(DockerBuildRunner.class);
    private static final String TRUNCATION_NOTICE = "\n... [build logs truncated] ...";

    record CommandResult(int exitCode, boolean timedOut, String output) {
        boolean succeeded() {
            return !timedOut && exitCode == 0;
        }
    }

    record BuildResult(boolean succeeded, String buildLogs) {
    }

    private final String dockerNetwork;
    private final int containerPort;
    private final Duration cloneTimeout;
    private final Duration buildTimeout;
    private final int maxLogBytes;

    DockerBuildRunner(
            @Value("${app.preview.docker-network:prdeploy-preview}") String dockerNetwork,
            @Value("${app.preview.container-port:8080}") int containerPort,
            @Value("${app.builds.clone-timeout-seconds:120}") long cloneTimeoutSeconds,
            @Value("${app.builds.build-timeout-seconds:300}") long buildTimeoutSeconds,
            @Value("${app.builds.max-log-bytes:262144}") int maxLogBytes
    ) {
        this.dockerNetwork = dockerNetwork;
        this.containerPort = containerPort;
        this.cloneTimeout = Duration.ofSeconds(cloneTimeoutSeconds);
        this.buildTimeout = Duration.ofSeconds(buildTimeoutSeconds);
        this.maxLogBytes = maxLogBytes;
    }

    BuildResult buildAndStart(
            UUID deploymentId,
            UUID projectId,
            String repoUrl,
            int prNumber,
            String commitSha
    ) {
        StringBuilder logs = new StringBuilder();
        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("prdeploy-" + deploymentId + "-");
            appendStep(logs, "Initializing temporary workspace for PR #" + prNumber + " (" + commitSha + ")");

            CommandResult init = runCommand(List.of("git", "init"), workDir, cloneTimeout);
            appendOutput(logs, "git init", init);
            if (!init.succeeded()) {
                return fail(logs);
            }

            CommandResult remote = runCommand(List.of("git", "remote", "add", "origin", repoUrl), workDir, cloneTimeout);
            appendOutput(logs, "git remote add origin", remote);
            if (!remote.succeeded()) {
                return fail(logs);
            }

            if (!fetchCommit(workDir, prNumber, commitSha, logs)) {
                return fail(logs);
            }

            CommandResult checkout = runCommand(
                    List.of("git", "checkout", "--detach", commitSha),
                    workDir,
                    cloneTimeout
            );
            appendOutput(logs, "git checkout " + commitSha, checkout);
            if (!checkout.succeeded()) {
                return fail(logs);
            }

            if (!Files.isRegularFile(workDir.resolve("Dockerfile"))) {
                appendStep(logs, "ERROR: Repository root does not contain a Dockerfile");
                return fail(logs);
            }

            if (!ensureNetwork(workDir, logs)) {
                return fail(logs);
            }

            String containerName = PreviewNaming.containerName(projectId, prNumber);
            String imageTag = PreviewNaming.imageTag(projectId, prNumber);

            CommandResult build = runCommand(
                    List.of("docker", "build", "-t", imageTag, "."),
                    workDir,
                    buildTimeout
            );
            appendOutput(logs, "docker build " + imageTag, build);
            if (!build.succeeded()) {
                return fail(logs);
            }

            // Replace any previous running container for this (project, PR) pair cleanly.
            runCommand(List.of("docker", "rm", "-f", containerName), workDir, Duration.ofSeconds(30));

            CommandResult run = runCommand(
                    buildDockerRunCommand(projectId, prNumber, containerName, imageTag),
                    workDir,
                    Duration.ofSeconds(60)
            );
            appendOutput(logs, "docker run " + containerName, run);
            if (!run.succeeded()) {
                return fail(logs);
            }

            appendStep(logs, "Preview container started: " + containerName);
            return new BuildResult(true, truncate(logs.toString(), maxLogBytes));
        } catch (IOException ex) {
            appendStep(logs, "ERROR: I/O failure during build: " + ex.getMessage());
            return fail(logs);
        } finally {
            deleteQuietly(workDir);
        }
    }

    void teardownPreview(UUID projectId, int prNumber) {
        String containerName = PreviewNaming.containerName(projectId, prNumber);
        String imageTag = PreviewNaming.imageTag(projectId, prNumber);
        Path cwd = Path.of("").toAbsolutePath();

        CommandResult rmContainer = runCommand(List.of("docker", "rm", "-f", containerName), cwd, Duration.ofSeconds(30));
        if (!rmContainer.succeeded()) {
            log.debug("Container teardown ignored for {}: {}", containerName, rmContainer.output().trim());
        }

        CommandResult rmImage = runCommand(List.of("docker", "rmi", "-f", imageTag), cwd, Duration.ofSeconds(30));
        if (!rmImage.succeeded()) {
            log.debug("Image teardown ignored for {}: {}", imageTag, rmImage.output().trim());
        }
    }

    void teardownProject(UUID projectId) {
        Path cwd = Path.of("").toAbsolutePath();
        String shortId = PreviewNaming.shortProjectId(projectId);

        CommandResult listContainers = runCommand(
                List.of("docker", "ps", "-aq", "--filter", "label=prdeploy.project=" + projectId),
                cwd,
                Duration.ofSeconds(30)
        );
        if (listContainers.succeeded() && !listContainers.output().isBlank()) {
            for (String containerId : listContainers.output().lines().map(String::trim).filter(s -> !s.isEmpty()).toList()) {
                runCommand(List.of("docker", "rm", "-f", containerId), cwd, Duration.ofSeconds(30));
            }
        }

        CommandResult listImages = runCommand(
                List.of("docker", "images", "-q", "--filter", "reference=prdeploy-pr-*-" + shortId),
                cwd,
                Duration.ofSeconds(30)
        );
        if (listImages.succeeded() && !listImages.output().isBlank()) {
            for (String imageId : listImages.output().lines().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList()) {
                runCommand(List.of("docker", "rmi", "-f", imageId), cwd, Duration.ofSeconds(30));
            }
        }
    }

    List<String> buildDockerRunCommand(UUID projectId, int prNumber, String containerName, String imageTag) {
        return List.of(
                "docker", "run", "-d",
                "--name", containerName,
                "--network", dockerNetwork,
                "--memory=256m",
                "--cpus=0.5",
                "--pids-limit=64",
                "--cap-drop=ALL",
                "--security-opt=no-new-privileges",
                "--label", "managed-by=prdeploy",
                "--label", "prdeploy.project=" + projectId,
                "--label", "prdeploy.pr=" + prNumber,
                "-e", "PORT=" + containerPort,
                imageTag
        );
    }

    CommandResult runCommand(List<String> command, Path workDir, Duration timeout) {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workDir != null) {
            pb.directory(workDir.toFile());
        }
        pb.redirectErrorStream(true);
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");

        Process process;
        try {
            process = pb.start();
        } catch (IOException ex) {
            return new CommandResult(-1, false, "Failed to start process: " + ex.getMessage());
        }

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        AtomicBoolean truncated = new AtomicBoolean(false);
        Thread reader = Thread.startVirtualThread(() -> drainStream(process.getInputStream(), buffer, truncated));

        boolean finished;
        try {
            finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
            reader.join(Duration.ofSeconds(5));
        } catch (InterruptedException ex) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return new CommandResult(-1, true, buffer.toString(StandardCharsets.UTF_8) + "\n[interrupted]");
        }

        String output = buffer.toString(StandardCharsets.UTF_8);
        if (truncated.get()) {
            output = output + TRUNCATION_NOTICE;
        }
        if (!finished) {
            return new CommandResult(-1, true, output + "\n[command timed out after " + timeout.toSeconds() + "s]");
        }
        return new CommandResult(process.exitValue(), false, output);
    }

    private boolean fetchCommit(Path workDir, int prNumber, String commitSha, StringBuilder logs) {
        // 1. Direct SHA fetch (supported by GitHub and modern git servers)
        CommandResult directFetch = runCommand(
                List.of("git", "fetch", "--depth", "1", "origin", commitSha),
                workDir,
                cloneTimeout
        );
        appendOutput(logs, "git fetch origin " + commitSha, directFetch);
        if (directFetch.succeeded()) {
            return true;
        }

        // 2. GitHub PR head ref fallback
        String prRef = "pull/" + prNumber + "/head";
        CommandResult prFetch = runCommand(
                List.of("git", "fetch", "--depth", "1", "origin", prRef),
                workDir,
                cloneTimeout
        );
        appendOutput(logs, "git fetch origin " + prRef, prFetch);
        if (prFetch.succeeded()) {
            return true;
        }

        // 3. Default branch HEAD fallback (useful for manual deploys / local test repos)
        CommandResult headFetch = runCommand(
                List.of("git", "fetch", "--depth", "1", "origin", "HEAD"),
                workDir,
                cloneTimeout
        );
        appendOutput(logs, "git fetch origin HEAD", headFetch);
        return headFetch.succeeded();
    }

    private boolean ensureNetwork(Path workDir, StringBuilder logs) {
        CommandResult inspect = runCommand(
                List.of("docker", "network", "inspect", dockerNetwork),
                workDir,
                Duration.ofSeconds(15)
        );
        if (inspect.succeeded()) {
            return true;
        }
        CommandResult create = runCommand(
                List.of("docker", "network", "create", dockerNetwork),
                workDir,
                Duration.ofSeconds(15)
        );
        appendOutput(logs, "docker network create " + dockerNetwork, create);
        return create.succeeded();
    }

    private void drainStream(InputStream in, ByteArrayOutputStream buffer, AtomicBoolean truncated) {
        byte[] chunk = new byte[4096];
        int totalRead = 0;
        try (in) {
            int n;
            while ((n = in.read(chunk)) != -1) {
                if (totalRead < maxLogBytes) {
                    int toWrite = Math.min(n, maxLogBytes - totalRead);
                    buffer.write(chunk, 0, toWrite);
                    totalRead += toWrite;
                    if (toWrite < n) {
                        truncated.set(true);
                    }
                } else {
                    truncated.set(true);
                }
            }
        } catch (IOException ignored) {
            // Stream closes when process exits or is forcibly destroyed on timeout.
        }
    }

    private BuildResult fail(StringBuilder logs) {
        return new BuildResult(false, truncate(logs.toString(), maxLogBytes));
    }

    private static void appendStep(StringBuilder logs, String message) {
        logs.append("==> ").append(message).append('\n');
    }

    private static void appendOutput(StringBuilder logs, String label, CommandResult result) {
        appendStep(logs, label + " (exit=" + result.exitCode() + (result.timedOut() ? ", timedOut=true" : "") + ")");
        if (result.output() != null && !result.output().isBlank()) {
            logs.append(result.output());
            if (!result.output().endsWith("\n")) {
                logs.append('\n');
            }
        }
    }

    static String truncate(String text, int maxBytes) {
        if (text == null) {
            return "";
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return text;
        }
        int keep = Math.max(0, maxBytes - TRUNCATION_NOTICE.getBytes(StandardCharsets.UTF_8).length);
        return new String(bytes, 0, keep, StandardCharsets.UTF_8) + TRUNCATION_NOTICE;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    log.warn("Failed to delete temp path {}: {}", path, ex.getMessage());
                }
            });
        } catch (IOException ex) {
            log.warn("Failed to clean temporary directory {}: {}", dir, ex.getMessage());
        }
    }
}
