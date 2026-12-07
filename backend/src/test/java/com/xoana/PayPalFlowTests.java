package com.xoana;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xoana.model.Order;
import com.xoana.model.OrderItem;
import com.xoana.model.Product;
import com.xoana.model.User;
import com.xoana.payment.PayPalClient;
import com.xoana.payment.PayPalPayments;
import com.xoana.repository.OrderRepository;
import com.xoana.repository.ProductRepository;
import com.xoana.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.payment-mode=paypal", "app.paypal.reconcile-initial-delay-ms=3600000",
        "spring.datasource.url=jdbc:h2:mem:paypal-flow;MODE=MySQL;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@WithMockUser(username = "paypal_owner", roles = "USER")
class PayPalFlowTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OrderRepository orders;
    @Autowired ProductRepository products;
    @Autowired UserRepository users;
    @Autowired PayPalPayments payments;
    @MockBean PayPalClient paypal;
    private Order order;
    private Product product;
    private User owner;

    @AfterEach
    void cleanup() {
        if (order != null) orders.deleteById(order.getId());
        if (product != null) products.deleteById(product.getId());
    }

    @BeforeEach
    void setup() throws Exception {
        owner = users.findByUsername("paypal_owner").orElseGet(() -> users.saveAndFlush(User.builder()
                .username("paypal_owner").email("paypal-owner@example.com").password("unused").role(User.Role.USER).build()));
        users.findByUsername("paypal_other").orElseGet(() -> users.saveAndFlush(User.builder()
                .username("paypal_other").email("paypal-other@example.com").password("unused").role(User.Role.USER).build()));
        product = products.saveAndFlush(Product.builder().name("PayPal deck").price(BigDecimal.TEN).stock(10).active(true).build());
        order = Order.builder().orderNo("XO" + UUID.randomUUID().toString().replace("-", ""))
                .user(owner).currency("HKD").paymentMethod(Order.PaymentMethod.PAYPAL)
                .totalAmount(new BigDecimal("20.00")).items(new ArrayList<>()).build();
        order.getItems().add(OrderItem.builder().order(order).product(product).productName("PayPal deck")
                .quantity(2).unitPrice(BigDecimal.TEN).totalPrice(new BigDecimal("20.00")).build());
        order = orders.saveAndFlush(order);
        when(paypal.create(any())).thenReturn(json.readTree("{\"id\":\"PO123\",\"status\":\"CREATED\"}"));
        var approved = (com.fasterxml.jackson.databind.node.ObjectNode) completed("COMPLETED", "HKD", "20.00");
        approved.put("status", "APPROVED");
        ((com.fasterxml.jackson.databind.node.ObjectNode) approved.path("purchase_units").get(0)).remove("payments");
        when(paypal.getOrder("PO123")).thenReturn(approved);
        when(paypal.approvalUrl(any())).thenReturn("https://www.sandbox.paypal.com/checkoutnow?token=PO123");
        when(paypal.capture(any())).thenAnswer(call -> completed("COMPLETED", "HKD", "20.00"));
    }

    @Test
    void checkoutReservesStockButDoesNotMarkPaid() throws Exception {
        mvc.perform(post("/api/orders/{id}/pay", order.getId()).param("method", "PAYPAL"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.approvalUrl").exists());
        assertThat(stored().getPaypalOrderId()).isEqualTo("PO123");
        assertThat(stored().getStockReserved()).isTrue();
        assertThat(stock()).isEqualTo(8);
        assertThat(stored().getPaymentId()).isNull();
    }

    @Test
    void checkoutKeepsSeparateOptionsWhenPayPalReservesSharedStock() throws Exception {
        orders.deleteById(order.getId());
        order = null;
        product.setProductOptions(json.readValue("""
                {"groups":[{"id":"size","name":"尺寸","nameEn":"Size","options":[
                    {"id":"32mm","name":"32mm"},{"id":"34mm","name":"34mm"}]}],"rules":[]}
                """, com.xoana.model.ProductOptions.class));
        products.saveAndFlush(product);

        var created = mvc.perform(post("/api/orders").contentType("application/json").content("""
                        {"contactName":"Test","contactPhone":"12345678","shippingAddress":"Fixture address",
                         "paymentMethod":"PAYPAL","items":[
                             {"productId":%d,"quantity":1,"selectedOptions":{"size":"32mm"}},
                             {"productId":%d,"quantity":1,"selectedOptions":{"size":"34mm"}}]}
                        """.formatted(product.getId(), product.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currency").value("HKD"))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andReturn();
        order = orders.findById(json.readTree(created.getResponse().getContentAsString()).at("/data/id").asLong()).orElseThrow();
        assertThat(stored().getItems()).extracting(item -> item.getSelectedOptions().get(0).optionId())
                .containsExactlyInAnyOrder("32mm", "34mm");
        assertThat(stock()).isEqualTo(10);
        start();
        assertThat(stored().getStockReserved()).isTrue();
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void completedCaptureAndDuplicateRequestDeductStockOnlyOnce() throws Exception {
        start();
        capture().andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        capture().andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        assertThat(stock()).isEqualTo(8);
        assertThat(stored().getPaymentId()).isEqualTo("CAP123");
        assertThat(stored().getPaidAt()).isNotNull();
        verify(paypal, times(1)).capture(any());
    }

    @Test
    void concurrentCaptureIsIdempotent() throws Exception {
        start();
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> payments.capture(order.getId(), owner.getId()));
            var second = executor.submit(() -> payments.capture(order.getId(), owner.getId()));
            assertThat(first.get().get("status")).isEqualTo("PAID");
            assertThat(second.get().get("status")).isEqualTo("PAID");
        } finally { executor.shutdownNow(); }
        assertThat(stock()).isEqualTo(8);
        verify(paypal, times(1)).capture(any());
    }

    @Test
    void currencyOrAmountMismatchNeverMarksPaid() throws Exception {
        start();
        when(paypal.capture(any())).thenReturn(completed("COMPLETED", "USD", "20.00"));
        capture().andExpect(status().isConflict());
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.PENDING);
        assertThat(stored().getPaymentId()).isNull();
        assertThat(stock()).isEqualTo(8);
        when(paypal.capture(any())).thenReturn(completed("COMPLETED", "HKD", "19.00"));
        capture().andExpect(status().isConflict());
    }

    @Test
    void modifiedGatewayAmountIsRejectedBeforeCapture() throws Exception {
        start();
        var approved = (com.fasterxml.jackson.databind.node.ObjectNode) completed("COMPLETED", "HKD", "20.00");
        approved.put("status", "APPROVED");
        ((com.fasterxml.jackson.databind.node.ObjectNode) approved.path("purchase_units").get(0).path("amount")).put("value", "1.00");
        when(paypal.getOrder("PO123")).thenReturn(approved);
        capture().andExpect(status().isConflict());
        verify(paypal, never()).capture(any());
    }

    @Test
    void captureTimeoutCanBeRecoveredFromPayPalWithoutChargingAgain() throws Exception {
        start();
        when(paypal.capture(any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        capture().andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        assertThat(stored().getCaptureAttempted()).isTrue();
        when(paypal.getOrder("PO123")).thenReturn(completed("COMPLETED", "HKD", "20.00"));
        capture().andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        verify(paypal, times(1)).capture(any());
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void pendingCaptureRetainsStockEvenAfterReservationDeadline() throws Exception {
        start();
        Order saved = stored();
        saved.setPaymentExpiresAt(LocalDateTime.now().minusMinutes(1));
        orders.saveAndFlush(saved);
        when(paypal.getOrder("PO123")).thenReturn(completed("PENDING", "HKD", "20.00"));
        payments.sync(order.getId(), true);
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.PENDING);
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void ambiguousCaptureTimeoutNeverReleasesStockOnExpiryOrCancel() throws Exception {
        start();
        when(paypal.capture(any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        capture().andExpect(status().isOk());
        Order saved = stored();
        saved.setPaymentExpiresAt(LocalDateTime.now().minusMinutes(1));
        orders.saveAndFlush(saved);
        payments.sync(order.getId(), true);
        mvc.perform(post("/api/orders/{id}/paypal/cancel", order.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        assertThat(stock()).isEqualTo(8);
        assertThat(stored().getStockReserved()).isTrue();
    }

    @Test
    void abandonedPaymentExpiresAndReleasesStockOnce() throws Exception {
        start();
        Order saved = stored();
        saved.setPaymentExpiresAt(LocalDateTime.now().minusMinutes(1));
        orders.saveAndFlush(saved);
        payments.sync(order.getId(), false);
        payments.sync(order.getId(), false);
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.CANCELLED);
        assertThat(stock()).isEqualTo(10);
        verify(paypal, never()).capture(any());
    }

    @Test
    void cancelRestoresStockAndLateCaptureCannotChargeCancelledOrder() throws Exception {
        start();
        mvc.perform(post("/api/orders/{id}/paypal/cancel", order.getId())).andExpect(status().isOk());
        capture().andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(stock()).isEqualTo(10);
        verify(paypal, never()).capture(any());
    }

    @Test
    void cancelAfterSuccessfulCaptureCannotRestorePaidStock() throws Exception {
        start();
        when(paypal.getOrder("PO123")).thenReturn(completed("COMPLETED", "HKD", "20.00"));
        mvc.perform(post("/api/orders/{id}/paypal/cancel", order.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAID"));
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void failedRemoteCreationRollsBackStockReservation() {
        when(paypal.create(any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> payments.start(order.getId(), owner.getId())).isInstanceOf(ResponseStatusException.class);
        assertThat(stock()).isEqualTo(10);
        assertThat(stored().getStockReserved()).isFalse();
        assertThat(stored().getPaypalOrderId()).isNull();
    }

    @Test
    void insufficientStockAndLegacyCurrencyAreRejectedBeforeGateway() throws Exception {
        product.setStock(1);
        products.saveAndFlush(product);
        mvc.perform(post("/api/orders/{id}/pay", order.getId()).param("method", "PAYPAL")).andExpect(status().isConflict());
        order.setCurrency(null);
        orders.saveAndFlush(order);
        mvc.perform(post("/api/orders/{id}/pay", order.getId()).param("method", "PAYPAL")).andExpect(status().isConflict());
        verify(paypal, never()).create(any());
    }

    @Test
    void paymentEndpointsEnforceOwnershipAndAuthentication() throws Exception {
        mvc.perform(post("/api/orders/{id}/pay", order.getId()).param("method", "PAYPAL").with(user("paypal_other")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/orders/{id}/paypal/capture", order.getId()).with(user("paypal_other"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/orders/{id}/paypal/cancel", order.getId()).with(user("paypal_other"))).andExpect(status().isNotFound());
        verify(paypal, never()).create(any());
    }

    @Test
    void webhookMustVerifyAndDuplicatesCannotCaptureTwice() throws Exception {
        start();
        String event = "{\"id\":\"WH1\",\"event_type\":\"CHECKOUT.ORDER.APPROVED\",\"resource\":{\"id\":\"PO123\"}}";
        mvc.perform(post("/api/paypal/webhook").contentType("application/json").content(event)).andExpect(status().isBadRequest());
        verify(paypal, never()).capture(any());
        when(paypal.verify(any(), any())).thenReturn(true);
        for (int i = 0; i < 2; i++) mvc.perform(post("/api/paypal/webhook").contentType("application/json").content(event)).andExpect(status().isOk());
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.PAID);
        verify(paypal, times(1)).capture(any());
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void adminRefundUsesPayPalAndRestoresStockOnce() throws Exception {
        start(); capture().andExpect(status().isOk());
        when(paypal.refund(any())).thenReturn(json.readTree("{\"id\":\"REF123\",\"status\":\"COMPLETED\",\"amount\":{\"currency_code\":\"HKD\",\"value\":\"20.00\"}}"));
        for (int i = 0; i < 2; i++) mvc.perform(put("/api/orders/{id}/status", order.getId()).param("status", "REFUNDED").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("REFUNDED"));
        assertThat(stock()).isEqualTo(10);
        assertThat(stored().getPaypalRefundId()).isEqualTo("REF123");
        verify(paypal, times(1)).refund(any());
    }

    @Test
    void failedRefundDoesNotChangeOrderOrRestoreStock() throws Exception {
        start(); capture().andExpect(status().isOk());
        when(paypal.refund(any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        mvc.perform(put("/api/orders/{id}/status", order.getId()).param("status", "REFUNDED").with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadGateway());
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.PAID);
        assertThat(stock()).isEqualTo(8);
    }

    @Test
    void verifiedExternalRefundSynchronizesOnceAndPartialRefundDoesNotFakeFullRefund() throws Exception {
        start(); capture().andExpect(status().isOk());
        when(paypal.verify(any(), any())).thenReturn(true);
        String event = "{\"event_type\":\"PAYMENT.CAPTURE.REFUNDED\",\"resource\":{\"supplementary_data\":{\"related_ids\":{\"capture_id\":\"CAP123\"}}}}";
        when(paypal.getCapture("CAP123")).thenReturn(json.readTree("{\"status\":\"PARTIALLY_REFUNDED\"}"));
        mvc.perform(post("/api/paypal/webhook").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous())
                .contentType("application/json").content(event)).andExpect(status().isOk());
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.PAID);
        when(paypal.getCapture("CAP123")).thenReturn(json.readTree("{\"status\":\"REFUNDED\",\"amount\":{\"currency_code\":\"HKD\",\"value\":\"20.00\"}}"));
        for (int i = 0; i < 2; i++) mvc.perform(post("/api/paypal/webhook").contentType("application/json").content(event)).andExpect(status().isOk());
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.REFUNDED);
        assertThat(stock()).isEqualTo(10);
    }

    @Test
    void alreadyRefundedCaptureCanBeReconciledBeforeCaptureNotification() throws Exception {
        start();
        when(paypal.getOrder("PO123")).thenReturn(completed("REFUNDED", "HKD", "20.00"));
        payments.sync(order.getId(), false);
        payments.sync(order.getId(), false);
        assertThat(stored().getStatus()).isEqualTo(Order.OrderStatus.REFUNDED);
        assertThat(stored().getStockReserved()).isFalse();
        assertThat(stock()).isEqualTo(10);
    }

    @Test
    void anonymousRequestsCannotCreateOrCapturePayments() throws Exception {
        mvc.perform(post("/api/orders/{id}/pay", order.getId()).param("method", "PAYPAL")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/orders/{id}/paypal/capture", order.getId())
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized());
        verify(paypal, never()).create(any());
    }

    private void start() { payments.start(order.getId(), owner.getId()); }
    private org.springframework.test.web.servlet.ResultActions capture() throws Exception {
        return mvc.perform(post("/api/orders/{id}/paypal/capture", order.getId()));
    }
    private Order stored() { return orders.findById(order.getId()).orElseThrow(); }
    private int stock() { return products.findById(product.getId()).orElseThrow().getStock(); }
    private JsonNode completed(String status, String currency, String amount) throws Exception {
        return json.valueToTree(java.util.Map.of("id", "PO123", "status", "COMPLETED", "purchase_units", List.of(java.util.Map.of(
                "reference_id", order.getOrderNo(), "custom_id", order.getId().toString(),
                "amount", java.util.Map.of("currency_code", "HKD", "value", "20.00"),
                "payments", java.util.Map.of("captures", List.of(java.util.Map.of("id", "CAP123", "status", status,
                        "amount", java.util.Map.of("currency_code", currency, "value", amount))))))));
    }
}
