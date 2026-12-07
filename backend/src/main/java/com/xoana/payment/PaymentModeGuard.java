package com.xoana.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
public class PaymentModeGuard {
    public PaymentModeGuard(@Value("${app.payment-mode:paypal}") String mode, Environment environment) {
        if (!mode.equals("paypal") && !mode.equals("mock")) {
            throw new IllegalStateException("PAYMENT_MODE must be paypal or mock");
        }
        if (mode.equals("mock") && (!environment.acceptsProfiles(Profiles.of("dev", "test"))
                || environment.acceptsProfiles(Profiles.of("prod")))) {
            throw new IllegalStateException("Mock payments are only allowed in dev/test, never prod");
        }
    }
}
