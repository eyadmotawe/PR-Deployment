package com.prdeploy.deployment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class NginxRouteManager {

    private static final Logger log = LoggerFactory.getLogger(NginxRouteManager.class);

    private final boolean enabled;
    private final Path confDir;
    private final String nginxContainerName;
    private final String baseDomain;
    private final int containerPort;
    private final DockerBuildRunner commandRunner;

    NginxRouteManager(
            DockerBuildRunner commandRunner,
            @Value("${app.nginx.enabled:true}") boolean enabled,
            @Value("${app.nginx.conf-dir:./docker/nginx/conf.d}") String confDir,
            @Value("${app.nginx.container-name:prdeploy-nginx}") String nginxContainerName,
            @Value("${app.preview.base-domain:localhost}") String baseDomain,
            @Value("${app.preview.container-port:8080}") int containerPort
    ) {
        this.commandRunner = commandRunner;
        this.enabled = enabled;
        this.confDir = Path.of(confDir).toAbsolutePath().normalize();
        this.nginxContainerName = nginxContainerName;
        this.baseDomain = baseDomain;
        this.containerPort = containerPort;
    }

    void upsertRoute(UUID projectId, int prNumber) {
        if (!enabled) {
            return;
        }
        String routeKey = PreviewNaming.routeKey(projectId, prNumber);
        Path target = confDir.resolve(routeKey + ".conf");
        Path temp = confDir.resolve("." + routeKey + ".conf.tmp");
        byte[] previousContent = null;

        try {
            Files.createDirectories(confDir);
            if (Files.exists(target)) {
                previousContent = Files.readAllBytes(target);
            }
            Files.writeString(temp, renderConfig(projectId, prNumber), StandardCharsets.UTF_8);
            moveReplacing(temp, target);

            validateAndReload();
        } catch (IOException ex) {
            cleanupTemp(temp);
            throw new IllegalStateException("Failed writing Nginx config for " + routeKey + ": " + ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            restoreOrDelete(target, previousContent);
            throw ex;
        }
    }

    void removeRoute(UUID projectId, int prNumber) {
        if (!enabled) {
            return;
        }
        String routeKey = PreviewNaming.routeKey(projectId, prNumber);
        Path target = confDir.resolve(routeKey + ".conf");
        try {
            if (Files.deleteIfExists(target)) {
                reloadQuietly();
            }
        } catch (IOException ex) {
            log.warn("Failed deleting Nginx config {}: {}", target, ex.getMessage());
        }
    }

    void removeProjectRoutes(UUID projectId) {
        if (!enabled || !Files.isDirectory(confDir)) {
            return;
        }
        String suffix = "-" + PreviewNaming.shortProjectId(projectId) + ".conf";
        boolean removedAny = false;
        try (Stream<Path> files = Files.list(confDir)) {
            List<Path> matches = files
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.startsWith("pr-") && name.endsWith(suffix);
                    })
                    .toList();
            for (Path match : matches) {
                if (Files.deleteIfExists(match)) {
                    removedAny = true;
                }
            }
        } catch (IOException ex) {
            log.warn("Failed scanning Nginx configs for project {}: {}", projectId, ex.getMessage());
        }
        if (removedAny) {
            reloadQuietly();
        }
    }

    String renderConfig(UUID projectId, int prNumber) {
        String host = PreviewNaming.hostName(projectId, prNumber, baseDomain);
        String containerName = PreviewNaming.containerName(projectId, prNumber);

        return """
                server {
                    listen 80;
                    server_name %s;

                    resolver 127.0.0.11 valid=10s ipv6=off;
                    set $upstream http://%s:%d;

                    location / {
                        proxy_pass $upstream;
                        proxy_http_version 1.1;
                        proxy_set_header Host $host;
                        proxy_set_header X-Real-IP $remote_addr;
                        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
                        proxy_set_header X-Forwarded-Proto $scheme;
                        proxy_set_header Upgrade $http_upgrade;
                        proxy_set_header Connection "upgrade";
                    }
                }
                """.formatted(host, containerName, containerPort);
    }

    private void validateAndReload() {
        DockerBuildRunner.CommandResult test = commandRunner.runCommand(
                List.of("docker", "exec", nginxContainerName, "nginx", "-t"),
                confDir,
                Duration.ofSeconds(15)
        );
        if (!test.succeeded()) {
            throw new IllegalStateException("nginx -t failed: " + test.output().trim());
        }

        DockerBuildRunner.CommandResult reload = commandRunner.runCommand(
                List.of("docker", "exec", nginxContainerName, "nginx", "-s", "reload"),
                confDir,
                Duration.ofSeconds(15)
        );
        if (!reload.succeeded()) {
            throw new IllegalStateException("nginx -s reload failed: " + reload.output().trim());
        }
    }

    private void reloadQuietly() {
        DockerBuildRunner.CommandResult reload = commandRunner.runCommand(
                List.of("docker", "exec", nginxContainerName, "nginx", "-s", "reload"),
                confDir,
                Duration.ofSeconds(15)
        );
        if (!reload.succeeded()) {
            log.warn("Nginx reload failed after route removal: {}", reload.output().trim());
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void cleanupTemp(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException ignored) {
        }
    }

    private static void restoreOrDelete(Path target, byte[] previousContent) {
        try {
            if (previousContent != null) {
                Files.write(target, previousContent);
            } else {
                Files.deleteIfExists(target);
            }
        } catch (IOException ignored) {
        }
    }
}
