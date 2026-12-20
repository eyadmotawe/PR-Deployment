package com.prdeploy;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

@Service
public class UserService {

    private final Map<Long, User> usersByGithubId = new ConcurrentHashMap<>();

    public User upsertFromGitHub(long githubId, String username, String avatarUrl) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username must not be blank");
        }

        return usersByGithubId.compute(githubId, (key, existing) -> {
            if (existing == null) {
                return new User(UUID.randomUUID(), githubId, username, avatarUrl, Instant.now());
            }
            return new User(existing.id(), existing.githubId(), username, avatarUrl, existing.createdAt());
        });
    }

    public Optional<User> findByGithubId(long githubId) {
        return Optional.ofNullable(usersByGithubId.get(githubId));
    }

    public Optional<User> findById(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return usersByGithubId.values().stream()
                .filter(user -> user.id().equals(id))
                .findFirst();
    }

    public Optional<User> findByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return usersByGithubId.values().stream()
                .filter(user -> user.username().equalsIgnoreCase(username))
                .findFirst();
    }

    public User requireUser(OAuth2User principal) {
        if (principal == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        Number idAttr = principal.getAttribute("id");
        if (idAttr == null) {
            throw DomainException.unauthorized("Missing GitHub user identifier");
        }
        return findByGithubId(idAttr.longValue())
                .orElseThrow(() -> DomainException.unauthorized("Authenticated user not found"));
    }
}
