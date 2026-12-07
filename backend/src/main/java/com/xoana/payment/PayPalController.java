package com.xoana.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.xoana.dto.ApiResponse;
import com.xoana.repository.OrderRepository;
import com.xoana.repository.UserRepository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
public class PayPalController {
    private final PayPalPayments payments;
    private final PayPalClient paypal;
    private final UserRepository users;
    private final OrderRepository orders;

    public PayPalController(PayPalPayments payments, PayPalClient paypal, UserRepository users, OrderRepository orders) {
        this.payments = payments;
        this.paypal = paypal;
        this.users = users;
        this.orders = orders;
    }

    @PostMapping("/api/orders/{id}/paypal/capture")
    public ApiResponse<Map<String, Object>> capture(@PathVariable Long id, Authentication auth) {
        return ApiResponse.success(payments.capture(id, users.findByUsername(auth.getName()).orElseThrow().getId()));
    }

    @PostMapping("/api/orders/{id}/paypal/cancel")
    public ApiResponse<Map<String, Object>> cancel(@PathVariable Long id, Authentication auth) {
        return ApiResponse.success(payments.cancel(id, users.findByUsername(auth.getName()).orElseThrow().getId()));
    }

    @PostMapping("/api/paypal/webhook")
    public ApiResponse<Void> webhook(@RequestBody JsonNode event, @RequestHeader HttpHeaders headers) {
        if (!paypal.verify(event, headers)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid PayPal webhook signature");
        String type = event.path("event_type").asText();
        JsonNode resource = event.path("resource");
        if ("CHECKOUT.ORDER.APPROVED".equals(type)) {
            orders.findByPaypalOrderId(resource.path("id").asText()).ifPresent(order -> payments.sync(order.getId(), true));
        } else if ("PAYMENT.CAPTURE.COMPLETED".equals(type) || "PAYMENT.CAPTURE.DENIED".equals(type)
                || "PAYMENT.CAPTURE.PENDING".equals(type)) {
            String remoteId = resource.path("supplementary_data").path("related_ids").path("order_id").asText();
            orders.findByPaypalOrderId(remoteId).ifPresent(order -> payments.sync(order.getId(), false));
        } else if ("PAYMENT.CAPTURE.REFUNDED".equals(type)) {
            String captureId = resource.path("supplementary_data").path("related_ids").path("capture_id").asText();
            if (captureId.isBlank()) {
                // Refund resources also identify their capture through a canonical up link.
                for (JsonNode link : resource.path("links")) {
                    String href = link.path("href").asText();
                    if ("up".equals(link.path("rel").asText()) && href.matches("https://api(?:-m)?(?:\\.sandbox)?\\.paypal\\.com/v2/payments/captures/[A-Za-z0-9]+")) {
                        captureId = href.substring(href.lastIndexOf('/') + 1);
                    }
                }
            }
            var found = orders.findByPaymentId(captureId).filter(o -> o.getPaypalOrderId() != null);
            if (found.isPresent()) payments.syncRefund(found.get().getId());
            else if (captureId.matches("[A-Za-z0-9]+")) {
                // A refund notification can arrive before the capture notification.
                String remoteId = paypal.getCapture(captureId).path("supplementary_data").path("related_ids").path("order_id").asText();
                orders.findByPaypalOrderId(remoteId).ifPresent(order -> {
                    payments.sync(order.getId(), false);
                    payments.syncRefund(order.getId());
                });
            }
        }
        return ApiResponse.success(null);
    }
}
