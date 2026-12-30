package com.prdeploy.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfSystemProperty(named = "e2e.docker", matches = "true")
class DockerNginxEndToEndTest {

    @Test
    void buildsIsolatedContainerRoutesThroughNginxAndTearsDownCleanly(@TempDir Path repoDir) throws Exception {
        DockerBuildRunner runner = new DockerBuildRunner("prdeploy-preview", 8080, 60, 180, 262144);
        NginxRouteManager nginx = new NginxRouteManager(
                runner, true, "./docker/nginx/conf.d", "prdeploy-nginx", "localhost", 8080
        );

        Path sampleDir = Path.of("examples/sample-preview-app").toAbsolutePath();
        Files.copy(sampleDir.resolve("Dockerfile"), repoDir.resolve("Dockerfile"));
        Files.copy(sampleDir.resolve("server.py"), repoDir.resolve("server.py"));

        assertTrue(runner.runCommand(List.of("git", "init"), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "config", "user.email", "e2e@example.com"), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "config", "user.name", "E2E"), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "add", "."), repoDir, Duration.ofSeconds(10)).succeeded());
        assertTrue(runner.runCommand(List.of("git", "commit", "-m", "sample preview"), repoDir, Duration.ofSeconds(10)).succeeded());
        String sha = runner.runCommand(List.of("git", "rev-parse", "HEAD"), repoDir, Duration.ofSeconds(10)).output().trim();

        UUID projectId = UUID.randomUUID();
        int prNumber = 99;
        String host = PreviewNaming.hostName(projectId, prNumber, "localhost");

        try {
            DockerBuildRunner.BuildResult result = runner.buildAndStart(
                    UUID.randomUUID(),
                    projectId,
                    repoDir.toUri().toString(),
                    prNumber,
                    sha
            );
            assertTrue(result.succeeded(), "Build failed:\n" + result.buildLogs());

            nginx.upsertRoute(projectId, prNumber);

            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            HttpResponse<String> response = waitForPreview(client, host);

            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("PREVIEW LIVE"));
            assertTrue(response.body().contains(host));
        } finally {
            nginx.removeRoute(projectId, prNumber);
            runner.teardownPreview(projectId, prNumber);
        }

        // Verify route is cleanly removed and Nginx still serves 404 for the old host.
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpResponse<String> afterTeardown = client.send(
                HttpRequest.newBuilder(URI.create("http://" + host + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(404, afterTeardown.statusCode());
    }

    private static HttpResponse<String> waitForPreview(HttpClient client, String host) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://" + host + "/"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        HttpResponse<String> last = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                last = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (last.statusCode() == 200) {
                    return last;
                }
            } catch (Exception ignored) {
            }
            Thread.sleep(250);
        }
        return last;
    }
}
