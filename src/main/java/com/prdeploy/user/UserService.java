package com.prdeploy.user;

import com.prdeploy.DomainException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    static final String USERNAME_PATTERN = "^[a-zA-Z0-9](?:[a-zA-Z0-9_-]*[a-zA-Z0-9])?$";

    private static final Pattern USERNAME = Pattern.compile(USERNAME_PATTERN);

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional
    public User registerUser(long githubId, String username, String displayName, String avatarUrl) {
        String cleanUsername = normalizeUsername(username);
        String cleanDisplayName = normalizeDisplayName(displayName);

        if (userRepository.existsByGithubId(githubId)) {
            throw DomainException.conflict("User has already completed onboarding");
        }
        if (userRepository.existsByUsernameIgnoreCase(cleanUsername)) {
            throw DomainException.conflict("Username is already taken");
        }

        UserEntity entity = new UserEntity(
                UUID.randomUUID(),
                githubId,
                cleanUsername,
                cleanDisplayName,
                avatarUrl,
                Instant.now().truncatedTo(ChronoUnit.MICROS)
        );
        return userRepository.save(entity).toUser();
    }

    @Transactional
    public void syncAvatarIfExists(long githubId, String avatarUrl) {
        userRepository.findByGithubId(githubId)
                .ifPresent(entity -> entity.setAvatarUrl(avatarUrl));
    }

    @Transactional(readOnly = true)
    public Optional<User> findByGithubId(long githubId) {
        return userRepository.findByGithubId(githubId).map(UserEntity::toUser);
    }

    @Transactional(readOnly = true)
    public Optional<User> findById(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return userRepository.findById(id).map(UserEntity::toUser);
    }

    @Transactional(readOnly = true)
    public Optional<User> findByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findByUsernameIgnoreCase(username.trim()).map(UserEntity::toUser);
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

    @Transactional(readOnly = true)
    public User requireUser(OAuth2User principal) {
        long githubId = requireGithubId(principal);
        return userRepository.findByGithubId(githubId)
                .map(UserEntity::toUser)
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
