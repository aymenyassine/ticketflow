package com.ticketflow.paymentservice.service;

import com.ticketflow.paymentservice.exceptions.WebhookAuthenticationException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class WebhookSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final HexFormat LOWER_HEX = HexFormat.of();

    private final byte[] secretBytes;
    private final long toleranceSeconds;
    private final Clock clock;

    @Autowired
    public WebhookSignatureVerifier(
            @Value("${ticketflow.payment.webhook-secret:dev-payment-webhook-secret}") String secret,
            @Value("${ticketflow.payment.webhook-tolerance-seconds:300}") long toleranceSeconds) {
        this(secret, toleranceSeconds, Clock.systemUTC());
    }

    public WebhookSignatureVerifier(String secret, long toleranceSeconds, Clock clock) {
        this.secretBytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        this.toleranceSeconds = toleranceSeconds;
        this.clock = clock;
    }

    public void verify(String rawBody, String signature, Long timestamp) {
        if (secretBytes.length == 0) {
            throw new WebhookAuthenticationException("Webhook secret is not configured");
        }
        if (rawBody == null || signature == null || signature.isBlank() || timestamp == null || timestamp < 0) {
            throw new WebhookAuthenticationException("Missing or invalid webhook authentication headers");
        }
        long nowSeconds = clock.instant().getEpochSecond();
        if (Math.abs(nowSeconds - timestamp) > toleranceSeconds) {
            throw new WebhookAuthenticationException("Webhook timestamp is outside the allowed tolerance window");
        }
        String expected = sign(timestamp, rawBody);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = signature.trim().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedBytes, providedBytes)) {
            throw new WebhookAuthenticationException("Invalid webhook signature");
        }
    }

    public String sign(long timestamp, String rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secretBytes, HMAC_SHA256));
            String message = timestamp + "." + rawBody;
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return LOWER_HEX.formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 webhook signature", ex);
        }
    }
}
