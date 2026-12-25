package com.prdeploy.user;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.prdeploy.DatabaseCleaner;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest {

    private static final AtomicLong SEQ = new AtomicLong(1_000L);

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserService userService;

    @BeforeEach
    void setUp() {
        databaseCleaner.clear();
    }

    @Test
    void meReturns401WhenUnauthenticated() throws Exception {
        mockMvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void meReturnsOnboardingStateWhenNotYetRegistered() throws Exception {
        long githubId = SEQ.incrementAndGet();

        mockMvc.perform(get("/api/me")
                        .with(oauth2Login().attributes(attrs -> {
                            attrs.put("id", githubId);
                            attrs.put("login", "octocat");
                            attrs.put("name", "The Octocat");
                            attrs.put("avatar_url", "https://avatars.githubusercontent.com/u/" + githubId);
                        })))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboarded").value(false))
                .andExpect(jsonPath("$.user").isEmpty())
                .andExpect(jsonPath("$.suggestedUsername").value("octocat"))
                .andExpect(jsonPath("$.suggestedDisplayName").value("The Octocat"))
                .andExpect(jsonPath("$.avatarUrl").value("https://avatars.githubusercontent.com/u/" + githubId));
    }

    @Test
    void meReturns401WhenGithubIdAttributeMissing() throws Exception {
        mockMvc.perform(get("/api/me")
                        .with(oauth2Login()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Missing GitHub user identifier"));
    }

    @Test
    void onboardingRequiresCsrfToken() throws Exception {
        long githubId = SEQ.incrementAndGet();

        mockMvc.perform(post("/api/onboarding")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", githubId)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "csrf-user-%d", "displayName": "CSRF User"}
                                """.formatted(githubId)))
                .andExpect(status().isForbidden());
    }

    @Test
    void onboardingValidatesUsernameAndDisplayName() throws Exception {
        long githubId = SEQ.incrementAndGet();

        mockMvc.perform(post("/api/onboarding")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", githubId)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "bad user!", "displayName": "   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors.username").isNotEmpty())
                .andExpect(jsonPath("$.errors.displayName").isNotEmpty());
    }

    @Test
    void onboardingCreatesUserAndBlocksDuplicateUsernameOrReOnboarding() throws Exception {
        long firstGithubId = SEQ.incrementAndGet();
        long secondGithubId = SEQ.incrementAndGet();
        String chosenUsername = "dev_" + firstGithubId;
        String avatarUrl = "https://avatars.githubusercontent.com/u/" + firstGithubId;

        mockMvc.perform(post("/api/onboarding")
                        .with(oauth2Login().attributes(attrs -> {
                            attrs.put("id", firstGithubId);
                            attrs.put("avatar_url", avatarUrl);
                        }))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "%s", "displayName": "Alice Dev"}
                                """.formatted(chosenUsername)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.githubId").value(firstGithubId))
                .andExpect(jsonPath("$.username").value(chosenUsername))
                .andExpect(jsonPath("$.displayName").value("Alice Dev"))
                .andExpect(jsonPath("$.avatarUrl").value(avatarUrl));

        User registered = userService.findByGithubId(firstGithubId).orElseThrow();

        mockMvc.perform(get("/api/me")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", firstGithubId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboarded").value(true))
                .andExpect(jsonPath("$.user.id").value(registered.id().toString()))
                .andExpect(jsonPath("$.user.username").value(chosenUsername))
                .andExpect(jsonPath("$.user.displayName").value("Alice Dev"));

        mockMvc.perform(post("/api/onboarding")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", firstGithubId)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "other_%d", "displayName": "Alice Again"}
                                """.formatted(firstGithubId)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/onboarding")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", secondGithubId)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username": "%s", "displayName": "Bob Copy"}
                                """.formatted(chosenUsername.toUpperCase())))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Username is already taken"));
    }

    @Test
    void unonboardedUserGets403OnProtectedApiEndpoints() throws Exception {
        long githubId = SEQ.incrementAndGet();

        mockMvc.perform(get("/api/orgs")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", githubId))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.detail").value("Account onboarding required"));
    }

    @Test
    void logoutReturns403WithoutCsrfToken() throws Exception {
        mockMvc.perform(post("/api/logout")
                        .with(oauth2Login()))
                .andExpect(status().isForbidden());
    }

    @Test
    void logoutReturns204WithCsrfToken() throws Exception {
        mockMvc.perform(post("/api/logout")
                        .with(oauth2Login())
                        .with(csrf()))
                .andExpect(status().isNoContent());
    }
}
