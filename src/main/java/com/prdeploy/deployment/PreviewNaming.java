package com.prdeploy.deployment;

import java.util.Locale;
import java.util.UUID;

final class PreviewNaming {

    private PreviewNaming() {
    }

    static String shortProjectId(UUID projectId) {
        if (projectId == null) {
            throw new IllegalArgumentException("projectId must not be null");
        }
        return projectId.toString().substring(0, 8).toLowerCase(Locale.ROOT);
    }

    static String routeKey(UUID projectId, int prNumber) {
        if (prNumber <= 0) {
            throw new IllegalArgumentException("prNumber must be positive");
        }
        return "pr-" + prNumber + "-" + shortProjectId(projectId);
    }

    static String containerName(UUID projectId, int prNumber) {
        return "prdeploy-" + routeKey(projectId, prNumber);
    }

    static String imageTag(UUID projectId, int prNumber) {
        return containerName(projectId, prNumber) + ":latest";
    }

    static String hostName(UUID projectId, int prNumber, String baseDomain) {
        String cleanDomain = (baseDomain == null || baseDomain.isBlank()) ? "localhost" : baseDomain.trim();
        return routeKey(projectId, prNumber) + "." + cleanDomain;
    }

    static String previewUrl(UUID projectId, int prNumber, String baseDomain, int publicPort) {
        String host = hostName(projectId, prNumber, baseDomain);
        if (publicPort == 80) {
            return "http://" + host;
        }
        return "http://" + host + ":" + publicPort;
    }
}
