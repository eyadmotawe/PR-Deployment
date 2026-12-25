package com.prdeploy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuthController {

    public record MeResponse(
            boolean onboarded,
            User user,
            String suggestedUsername,
            String suggestedDisplayName,
            String avatarUrl
    ) {
    }

    public record OnboardingRequest(
            @NotBlank
            @Size(min = 2, max = 30)
            @Pattern(
                    regexp = UserService.USERNAME_PATTERN,
                    message = "must start and end with a letter or digit and contain only letters, digits, hyphens, or underscores"
            )
            String username,
            @NotBlank
            @Size(max = 100)
            String displayName
    ) {
    }

    private final UserService userService;

    public AuthController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/api/me")
    public MeResponse me(@AuthenticationPrincipal OAuth2User principal) {
        long githubId = userService.requireGithubId(principal);
        return userService.findByGithubId(githubId)
                .map(user -> new MeResponse(true, user, null, null, null))
                .orElseGet(() -> new MeResponse(
                        false,
                        null,
                        principal.getAttribute("login"),
                        principal.getAttribute("name"),
                        principal.getAttribute("avatar_url")
                ));
    }

    @PostMapping("/api/onboarding")
    @ResponseStatus(HttpStatus.CREATED)
    public User completeOnboarding(
            @AuthenticationPrincipal OAuth2User principal,
            @Valid @RequestBody OnboardingRequest request
    ) {
        long githubId = userService.requireGithubId(principal);
        String avatarUrl = principal.getAttribute("avatar_url");
        return userService.registerUser(githubId, request.username(), request.displayName(), avatarUrl);
    }
}
