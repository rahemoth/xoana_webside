package com.xoana.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xoana.model.Order;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PayPalClientTests {
    private final ObjectMapper json = new ObjectMapper();
    private PayPalProperties config;
    private PayPalClient client;
    private MockRestServiceServer server;

    @BeforeEach
    void setup() {
        config = new PayPalProperties();
        config.setClientId("fake-client");
        config.setSecret("fake-secret");
        config.setWebhookId("fake-webhook");
        var builder = RestClient.builder().baseUrl(config.baseUrl());
        server = MockRestServiceServer.bindTo(builder).build();
        client = new PayPalClient(config, builder.build());
    }

    private void token() {
        server.expect(requestTo("https://api-m.sandbox.paypal.com/v1/oauth2/token"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Basic ZmFrZS1jbGllbnQ6ZmFrZS1zZWNyZXQ="))
                .andExpect(content().string("grant_type=client_credentials"))
                .andRespond(withSuccess("{\"access_token\":\"fake-token\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
    }

    @Test
    void createsServerPricedHkdOrderWithStableRequestIdAndCachesToken() {
        var order = Order.builder().id(42L).orderNo("XO42").currency("HKD").totalAmount(new BigDecimal("123.45")).build();
        token();
        for (int i = 0; i < 2; i++) server.expect(requestTo("https://api-m.sandbox.paypal.com/v2/checkout/orders"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Bearer fake-token"))
                .andExpect(header("PayPal-Request-Id", java.util.UUID.nameUUIDFromBytes("XO42:create".getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString()))
                .andExpect(jsonPath("$.purchase_units[0].amount.value").value("123.45"))
                .andExpect(jsonPath("$.purchase_units[0].amount.currency_code").value("HKD"))
                .andExpect(jsonPath("$.payment_source.paypal.experience_context.return_url").value("http://localhost:3000/payment-return?order=42"))
                .andRespond(withSuccess("{\"id\":\"PO42\"}", MediaType.APPLICATION_JSON));
        client.create(order); client.create(order);
        server.verify();
    }

    @Test
    void webhookRequiresHeadersAndPayPalVerificationSuccess() throws Exception {
        var event = json.readTree("{\"id\":\"WH42\"}");
        assertThat(client.verify(event, new HttpHeaders())).isFalse();
        var headers = new HttpHeaders();
        for (String name : List.of("auth-algo", "cert-url", "transmission-id", "transmission-sig", "transmission-time")) headers.set("paypal-" + name, "fake-" + name);
        token();
        server.expect(requestTo("https://api-m.sandbox.paypal.com/v1/notifications/verify-webhook-signature"))
                .andExpect(jsonPath("$.webhook_id").value("fake-webhook"))
                .andExpect(jsonPath("$.webhook_event.id").value("WH42"))
                .andExpect(jsonPath("$.transmission_id").value("fake-transmission-id"))
                .andRespond(withSuccess("{\"verification_status\":\"SUCCESS\"}", MediaType.APPLICATION_JSON));
        assertThat(client.verify(event, headers)).isTrue();
        server.verify();
    }

    @Test
    void upstreamErrorsNeverExposeResponseOrCredentials() {
        server.expect(requestTo("https://api-m.sandbox.paypal.com/v1/oauth2/token"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("sensitive-upstream-body"));
        assertThatThrownBy(() -> client.getOrder("PO42")).isInstanceOf(ResponseStatusException.class)
                .hasMessageNotContaining("fake-secret").hasMessageNotContaining("sensitive-upstream-body");
        server.verify();
    }

    @Test
    void approvalUrlMustBelongToSelectedPayPalEnvironment() throws Exception {
        assertThat(client.approvalUrl(json.readTree("{\"links\":[{\"rel\":\"payer-action\",\"href\":\"https://www.sandbox.paypal.com/checkoutnow?token=PO42\"}]}")))
                .startsWith("https://www.sandbox.paypal.com/");
        for (String url : List.of("https://evil.example/", "https://www.paypal.com/", "https://www.sandbox.paypal.com.evil.example/", "http://www.sandbox.paypal.com/")) {
            var remote = json.valueToTree(java.util.Map.of("links", List.of(java.util.Map.of("rel", "approve", "href", url))));
            assertThatThrownBy(() -> client.approvalUrl(remote)).isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test
    void liveCheckoutRequiresWebhookConfiguration() {
        config.setMode("live"); config.setWebhookId("");
        assertThatThrownBy(() -> client.create(Order.builder().build())).isInstanceOf(ResponseStatusException.class);
        server.verify();
    }

    @Test
    void captureAndRefundUseCanonicalEndpointsAndServerAmount() {
        var order = Order.builder().id(42L).orderNo("XO42").paypalOrderId("PO42").paymentId("CAP42")
                .currency("HKD").totalAmount(new BigDecimal("123.45")).build();
        token();
        server.expect(requestTo("https://api-m.sandbox.paypal.com/v2/checkout/orders/PO42"))
                .andExpect(method(HttpMethod.GET)).andRespond(withSuccess("{\"id\":\"PO42\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api-m.sandbox.paypal.com/v2/checkout/orders/PO42/capture"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("PayPal-Request-Id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.blankOrNullString())))
                .andExpect(content().json("{}"))
                .andRespond(withSuccess("{\"id\":\"PO42\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api-m.sandbox.paypal.com/v2/payments/captures/CAP42/refund"))
                .andExpect(method(HttpMethod.POST)).andExpect(jsonPath("$.amount.currency_code").value("HKD"))
                .andExpect(jsonPath("$.amount.value").value("123.45"))
                .andRespond(withSuccess("{\"id\":\"REF42\"}", MediaType.APPLICATION_JSON));
        client.getOrder("PO42"); client.capture(order); client.refund(order);
        server.verify();
    }

    @Test
    void liveReturnUrlRequiresHttps() {
        config.setMode("live");
        assertThatThrownBy(() -> client.create(Order.builder().build())).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("PAYPAL_FRONTEND_URL");
        server.verify();
    }

    @Test
    void mockPaymentsAreBlockedInProductionAndUnknownModesAreRejected() {
        var env = new MockEnvironment(); env.setActiveProfiles("prod");
        assertThatThrownBy(() -> new PaymentModeGuard("mock", env)).isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> new PaymentModeGuard("paypal", env)).doesNotThrowAnyException();
        env.setActiveProfiles("test");
        assertThatCode(() -> new PaymentModeGuard("mock", env)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new PaymentModeGuard("typo", env)).isInstanceOf(IllegalStateException.class);
    }
}
