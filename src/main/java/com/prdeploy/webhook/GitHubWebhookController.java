package com.prdeploy.webhook;

import com.prdeploy.DomainException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class GitHubWebhookController {

    private final WebhookSignatureVerifier signatureVerifier;
    private final GitHubWebhookService webhookService;

    GitHubWebhookController(
            WebhookSignatureVerifier signatureVerifier,
            GitHubWebhookService webhookService
    ) {
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
    }

    @PostMapping("/api/webhooks/github")
    public ResponseEntity<?> handleGitHubWebhook(
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-GitHub-Event", required = false) String eventType,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestBody(required = false) byte[] rawBody
    ) {
        byte[] payload = rawBody != null ? rawBody : new byte[0];
        if (!signatureVerifier.isValid(payload, signature)) {
            throw DomainException.unauthorized("Invalid webhook signature");
        }
        if (deliveryId == null || deliveryId.isBlank() || eventType == null || eventType.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(ProblemDetail.forStatusAndDetail(
                            HttpStatus.BAD_REQUEST,
                            "Missing required X-GitHub-Delivery or X-GitHub-Event header"
                    ));
        }

        try {
            GitHubWebhookService.WebhookResult result = webhookService.handleDelivery(deliveryId, eventType, payload);
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest()
                    .body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage()));
        }
    }
}
