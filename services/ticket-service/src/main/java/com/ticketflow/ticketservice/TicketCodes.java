package com.ticketflow.ticketservice;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class TicketCodes {
    private final SecretKeySpec key;

    TicketCodes(@Value("${ticketflow.ticket.code-key}") String base64) {
        byte[] bytes = Base64.getDecoder().decode(base64);
        if (bytes.length < 32) throw new IllegalArgumentException("Ticket key must contain at least 32 bytes");
        key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    String code(UUID ticketId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(ticketId.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
