package com.prdeploy.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prdeploy.DatabaseCleaner;
import com.prdeploy.DomainException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

@SpringBootTest
class UserServiceTest {

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
    }

    @Test
    void registerUserCreatesUserAndTrimsFields() {
        User created = userService.registerUser(
                101L,
                " octocat ",
                "  The Octocat  ",
                "https://avatars.githubusercontent.com/u/101"
        );

        assertNotNull(created.id());
        assertNotNull(created.createdAt());
        assertEquals(101L, created.githubId());
        assertEquals("octocat", created.username());
        assertEquals("The Octocat", created.displayName());
        assertEquals("https://avatars.githubusercontent.com/u/101", created.avatarUrl());
        assertEquals(created, userService.findByGithubId(101L).orElseThrow());
        assertEquals(created, userService.findById(created.id()).orElseThrow());
    }

    @Test
    void registerUserRejectsDuplicateGithubId() {
        userService.registerUser(101L, "alice", "Alice", null);

        DomainException ex = assertThrows(
                DomainException.class,
                () -> userService.registerUser(101L, "alice-2", "Alice Two", null)
        );
        assertEquals(DomainException.Reason.CONFLICT, ex.reason());
    }

    @Test
    void registerUserRejectsDuplicateUsernameCaseInsensitively() {
        userService.registerUser(101L, "OctoCat", "Alice", null);

        DomainException ex = assertThrows(
                DomainException.class,
                () -> userService.registerUser(202L, "octocat", "Bob", null)
        );
        assertEquals(DomainException.Reason.CONFLICT, ex.reason());
    }

    @Test
    void syncAvatarIfExistsUpdatesOnlyAvatarAndIgnoresUnknownGithubId() {
        User first = userService.registerUser(202L, "alice", "Alice Smith", "https://example.com/old.png");

        userService.syncAvatarIfExists(202L, "https://example.com/new.png");
        userService.syncAvatarIfExists(999L, "https://example.com/ignored.png");

        User updated = userService.findByGithubId(202L).orElseThrow();
        assertEquals(first.id(), updated.id());
        assertEquals(first.createdAt(), updated.createdAt());
        assertEquals("alice", updated.username());
        assertEquals("Alice Smith", updated.displayName());
        assertEquals("https://example.com/new.png", updated.avatarUrl());
        assertTrue(userService.findByGithubId(999L).isEmpty());
    }

    @Test
    void findByUsernameMatchesCaseInsensitivelyAndTrims() {
        User created = userService.registerUser(303L, "OctoCat", "Octo Cat", null);

        assertEquals(created, userService.findByUsername("octocat").orElseThrow());
        assertEquals(created, userService.findByUsername("  OCTOCAT  ").orElseThrow());
        assertTrue(userService.findByUsername("nobody").isEmpty());
        assertTrue(userService.findByUsername("   ").isEmpty());
        assertTrue(userService.findByUsername(null).isEmpty());
    }

    @Test
    void registerUserRejectsInvalidUsernameAndBlankDisplayName() {
        assertThrows(IllegalArgumentException.class, () -> userService.registerUser(401L, "  ", "Alice", null));
        assertThrows(IllegalArgumentException.class, () -> userService.registerUser(402L, "a", "Alice", null));
        assertThrows(IllegalArgumentException.class, () -> userService.registerUser(403L, "-bad", "Alice", null));
        assertThrows(IllegalArgumentException.class, () -> userService.registerUser(404L, "bad user", "Alice", null));
        assertThrows(IllegalArgumentException.class, () -> userService.registerUser(405L, "alice", "   ", null));
    }

    @Test
    void databaseUniqueIndexRejectsDuplicateUsernameCaseInsensitively() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), 501L, "OctoCat", "Alice", null, now));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(new UserEntity(UUID.randomUUID(), 502L, "octocat", "Bob", null, now))
        );
    }
}
