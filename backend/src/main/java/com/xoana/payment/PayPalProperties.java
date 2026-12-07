package com.xoana.payment;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.paypal")
@Getter
@Setter
public class PayPalProperties {
    private String mode = "sandbox";
    private String clientId = "";
    private String secret = "";
    private String webhookId = "";
    private String frontendUrl = "http://localhost:3000";

    public String baseUrl() {
        return switch (mode) {
            case "live" -> "https://api-m.paypal.com";
            case "sandbox" -> "https://api-m.sandbox.paypal.com";
            default -> throw new IllegalStateException("PAYPAL_MODE must be sandbox or live");
        };
    }
}
