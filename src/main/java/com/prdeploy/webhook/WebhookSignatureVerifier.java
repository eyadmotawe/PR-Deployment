package com.prdeploy.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class WebhookSignatureVerifier {

    private static final String PREFIX = "sha256=";
    private static final String HMAC_SHA256 = "HmacSHA256";

    private final byte[] secretBytes;

    WebhookSignatureVerifier(@Value("${app.github.webhook-secret:}") String webhookSecret) {
        this.secretBytes = (webhookSecret == null || webhookSecret.isBlank())
                ? new byte[0]
                : webhookSecret.getBytes(StandardCharsets.UTF_8);
    }

    boolean isValid(byte[] rawPayload, String signatureHeader) {
        if (secretBytes.length == 0 || rawPayload == null || signatureHeader == null) {
            return false;
        }
        if (!signatureHeader.startsWith(PREFIX)) {
            return false;
        }

        String providedHex = signatureHeader.substring(PREFIX.length());
        if (providedHex.length() != 64) {
            return false;
        }

        String expectedHex = computeHexSignature(rawPayload);
        return MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.US_ASCII),
                providedHex.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII)
        );
    }

    String sign(byte[] rawPayload) {
        return PREFIX + computeHexSignature(rawPayload);
    }

    private String computeHexSignature(byte[] rawPayload) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secretBytes, HMAC_SHA256));
            byte[] digest = mac.doFinal(rawPayload);
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 webhook signature", ex);
        }
    }
}
