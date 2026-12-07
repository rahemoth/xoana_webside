package com.xoana.payment;

import com.xoana.model.Order;
import com.xoana.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Covers lost redirects/webhooks and releases abandoned checkout reservations. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.payment-mode", havingValue = "paypal", matchIfMissing = true)
public class PayPalReconciliation {
    private static final Logger log = LoggerFactory.getLogger(PayPalReconciliation.class);
    private final OrderRepository orders;
    private final PayPalPayments payments;
    public PayPalReconciliation(OrderRepository orders, PayPalPayments payments) {
        this.orders = orders;
        this.payments = payments;
    }
    @Scheduled(fixedDelayString = "${app.paypal.reconcile-delay-ms:60000}", initialDelayString = "${app.paypal.reconcile-initial-delay-ms:60000}")
    public void reconcile() {
        for (Long id : orders.findReservedOrderIds(Order.OrderStatus.PENDING, PageRequest.of(0, 50))) {
            try { payments.sync(id, true); }
            catch (RuntimeException exception) {
                // Do not log upstream bodies, tokens or credentials.
                log.warn("PayPal reconciliation pending for local order {} ({})", id, exception.getClass().getSimpleName());
            }
        }
    }
}
