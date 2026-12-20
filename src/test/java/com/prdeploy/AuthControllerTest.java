package com.prdeploy;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserService userService;

    @Test
    void meReturns401WhenUnauthenticated() throws Exception {
        mockMvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void meReturnsCurrentUserWhenAuthenticated() throws Exception {
        User user = userService.upsertFromGitHub(101L, "octocat", "https://avatars.githubusercontent.com/u/101");

        mockMvc.perform(get("/api/me")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", 101L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.id().toString()))
                .andExpect(jsonPath("$.githubId").value(101))
                .andExpect(jsonPath("$.username").value("octocat"))
                .andExpect(jsonPath("$.avatarUrl").value("https://avatars.githubusercontent.com/u/101"));
    }

    @Test
    void meReturns401WhenUserMissingFromStore() throws Exception {
        mockMvc.perform(get("/api/me")
                        .with(oauth2Login().attributes(attrs -> attrs.put("id", 999999L))))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Authenticated user not found"));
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
