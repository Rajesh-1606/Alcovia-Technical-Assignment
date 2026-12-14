package com.alcovia.engine.service;

import org.springframework.stereotype.Component;

/**
 * Stand-in for Twilio / WhatsApp Business / SES. "Sending" always succeeds unless the address matches a
 * demo failure pattern, so every failure path can be exercised from the admin panel:
 * <ul>
 *   <li>phone ending 000 : permanent INVALID_NUMBER (no retry, go straight to fallback)</li>
 *   <li>email containing "bounce" : permanent EMAIL_BOUNCED</li>
 *   <li>phone ending 111 : transient failure on the first attempt only (retry succeeds)</li>
 *   <li>phone ending 222 : transient failure every time (retries exhausted, then fallback)</li>
 * </ul>
 */
@Component
public class MockGateway {

    public static class DeliveryException extends RuntimeException {
        private final String code;
        private final boolean permanent;

        public DeliveryException(String code, String message, boolean permanent) {
            super(message);
            this.code = code;
            this.permanent = permanent;
        }

        public String getCode() { return code; }
        public boolean isPermanent() { return permanent; }
    }

    /** @param attempt 1-based attempt number; a real provider call would also receive the dedup key as its idempotency key. */
    public void send(String channel, String address, String body, int attempt) {
        boolean phone = channel.equals("WHATSAPP") || channel.equals("SMS");
        if (phone && address.endsWith("000")) {
            throw new DeliveryException("INVALID_NUMBER", "Invalid or unreachable phone number " + address, true);
        }
        if (channel.equals("EMAIL") && address.toLowerCase().contains("bounce")) {
            throw new DeliveryException("EMAIL_BOUNCED", "SMTP bounce: mailbox not found for " + address, true);
        }
        if (phone && address.endsWith("222")) {
            throw new DeliveryException("GATEWAY_TIMEOUT", "Gateway timeout (simulated, always fails)", false);
        }
        if (phone && address.endsWith("111") && attempt == 1) {
            throw new DeliveryException("GATEWAY_TIMEOUT", "Gateway timeout (simulated, succeeds on retry)", false);
        }
    }
}
