package com.prdeploy.webhook;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WebhookSignatureVerifierTest {

    @Test
    void acceptsValidHmacSha256SignatureAndRejectsTampering() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier("top-secret-key");
        byte[] payload = "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8);

        String validSig = verifier.sign(payload);
        assertTrue(validSig.startsWith("sha256="));
        assertTrue(verifier.isValid(payload, validSig));
        assertTrue(verifier.isValid(payload, "sha256=" + validSig.substring(7).toUpperCase()));

        byte[] tampered = "{\"action\":\"closed\"}".getBytes(StandardCharsets.UTF_8);
        assertFalse(verifier.isValid(tampered, validSig));
        assertFalse(verifier.isValid(payload, null));
        assertFalse(verifier.isValid(payload, ""));
        assertFalse(verifier.isValid(payload, "sha1=" + validSig.substring(7)));
        assertFalse(verifier.isValid(payload, "sha256=deadbeef"));
    }

    @Test
    void failsClosedWhenSecretIsBlank() {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier("");
        byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
        assertFalse(verifier.isValid(payload, "sha256=" + "0".repeat(64)));
    }
}
