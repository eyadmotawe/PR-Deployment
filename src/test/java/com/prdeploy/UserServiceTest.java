package com.prdeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UserServiceTest {

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService();
    }

    @Test
    void upsertFromGitHubCreatesNewUser() {
        User created = userService.upsertFromGitHub(101L, "octocat", "https://avatars.githubusercontent.com/u/101");

        assertNotNull(created.id());
        assertNotNull(created.createdAt());
        assertEquals(101L, created.githubId());
        assertEquals("octocat", created.username());
        assertEquals("https://avatars.githubusercontent.com/u/101", created.avatarUrl());
        assertEquals(created, userService.findByGithubId(101L).orElseThrow());
        assertEquals(created, userService.findById(created.id()).orElseThrow());
    }

    @Test
    void upsertFromGitHubUpdatesProfileWhilePreservingIdAndCreatedAt() {
        User first = userService.upsertFromGitHub(202L, "old-name", "https://example.com/old.png");

        User updated = userService.upsertFromGitHub(202L, "new-name", "https://example.com/new.png");

        assertEquals(first.id(), updated.id());
        assertEquals(first.createdAt(), updated.createdAt());
        assertEquals("new-name", updated.username());
        assertEquals("https://example.com/new.png", updated.avatarUrl());
        assertEquals(updated, userService.findByGithubId(202L).orElseThrow());
    }

    @Test
    void findByUsernameMatchesCaseInsensitively() {
        User created = userService.upsertFromGitHub(303L, "OctoCat", null);

        assertEquals(created, userService.findByUsername("octocat").orElseThrow());
        assertEquals(created, userService.findByUsername("OCTOCAT").orElseThrow());
        assertTrue(userService.findByUsername("nobody").isEmpty());
        assertTrue(userService.findByUsername("   ").isEmpty());
        assertTrue(userService.findByUsername(null).isEmpty());
    }

    @Test
    void upsertFromGitHubRejectsBlankUsername() {
        assertThrows(IllegalArgumentException.class, () -> userService.upsertFromGitHub(404L, "  ", null));
    }
}
