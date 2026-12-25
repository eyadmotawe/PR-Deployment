package com.prdeploy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

@Service
public class UserService {

    static final String USERNAME_PATTERN = "^[a-zA-Z0-9](?:[a-zA-Z0-9_-]*[a-zA-Z0-9])?$";

    private static final Pattern USERNAME = Pattern.compile(USERNAME_PATTERN);

    private final Object lock = new Object();
    private final Map<Long, User> usersByGithubId = new HashMap<>();

    public User registerUser(long githubId, String username, String displayName, String avatarUrl) {
        String cleanUsername = normalizeUsername(username);
        String cleanDisplayName = normalizeDisplayName(displayName);

        synchronized (lock) {
            if (usersByGithubId.containsKey(githubId)) {
                throw DomainException.conflict("User has already completed onboarding");
            }
            boolean usernameTaken = usersByGithubId.values().stream()
                    .anyMatch(existing -> existing.username().equalsIgnoreCase(cleanUsername));
            if (usernameTaken) {
                throw DomainException.conflict("Username is already taken");
            }

            User created = new User(
                    UUID.randomUUID(),
                    githubId,
                    cleanUsername,
                    cleanDisplayName,
                    avatarUrl,
                    Instant.now()
            );
            usersByGithubId.put(githubId, created);
            return created;
        }
    }

    public void syncAvatarIfExists(long githubId, String avatarUrl) {
        synchronized (lock) {
            User existing = usersByGithubId.get(githubId);
            if (existing == null) {
                return;
            }
            User updated = new User(
                    existing.id(),
                    existing.githubId(),
                    existing.username(),
                    existing.displayName(),
                    avatarUrl,
                    existing.createdAt()
            );
            usersByGithubId.put(githubId, updated);
        }
    }

    public Optional<User> findByGithubId(long githubId) {
        synchronized (lock) {
            return Optional.ofNullable(usersByGithubId.get(githubId));
        }
    }

    public Optional<User> findById(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        synchronized (lock) {
            return usersByGithubId.values().stream()
                    .filter(user -> user.id().equals(id))
                    .findFirst();
        }
    }

    public Optional<User> findByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        String trimmed = username.trim();
        synchronized (lock) {
            return usersByGithubId.values().stream()
                    .filter(user -> user.username().equalsIgnoreCase(trimmed))
                    .findFirst();
        }
    }

    public long requireGithubId(OAuth2User principal) {
        if (principal == null) {
            throw DomainException.unauthorized("Authentication required");
        }
        Number idAttr = principal.getAttribute("id");
        if (idAttr == null) {
            throw DomainException.unauthorized("Missing GitHub user identifier");
        }
        return idAttr.longValue();
    }

    public User requireUser(OAuth2User principal) {
        long githubId = requireGithubId(principal);
        return findByGithubId(githubId)
                .orElseThrow(() -> DomainException.forbidden("Account onboarding required"));
    }

    private static String normalizeUsername(String username) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username must not be blank");
        }
        String trimmed = username.trim();
        if (trimmed.length() < 2 || trimmed.length() > 30 || !USERNAME.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(
                    "username must be 2-30 characters, start and end with a letter or digit, and use only letters, digits, hyphens, or underscores"
            );
        }
        return trimmed;
    }

    private static String normalizeDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        String trimmed = displayName.trim();
        if (trimmed.length() > 100) {
            throw new IllegalArgumentException("displayName must not exceed 100 characters");
        }
        return trimmed;
    }
}
