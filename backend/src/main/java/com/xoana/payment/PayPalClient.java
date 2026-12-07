package com.xoana.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.xoana.model.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-only REST client. Never expose credentials, access tokens or upstream bodies. */
@Component
public class PayPalClient {
    private final PayPalProperties config;
    private final RestClient http;
    private String token;
    private long tokenUntil;

    @org.springframework.beans.factory.annotation.Autowired
    public PayPalClient(PayPalProperties config, RestClient.Builder builder) {
        this(config, buildHttp(config, builder));
    }

    PayPalClient(PayPalProperties config, RestClient http) {
        this.config = config;
        this.http = http;
    }

    private static RestClient buildHttp(PayPalProperties config, RestClient.Builder builder) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(15000);
        return builder.requestFactory(factory).baseUrl(config.baseUrl()).build();
    }

    private synchronized String token() {
        if (config.getClientId().isBlank() || config.getSecret().isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PayPal 尚未配置 / PayPal is not configured");
        }
        if (token != null && System.currentTimeMillis() < tokenUntil) return token;
        var body = new LinkedMultiValueMap<String, String>();
        body.add("grant_type", "client_credentials");
        try {
            JsonNode response = http.post().uri("/v1/oauth2/token")
                    .headers(h -> h.setBasicAuth(config.getClientId(), config.getSecret()))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body)
                    .retrieve().body(JsonNode.class);
            if (response == null || response.path("access_token").asText().isBlank()) throw new RestClientException("Missing token");
            token = response.path("access_token").asText();
            tokenUntil = System.currentTimeMillis() + Math.max(0, response.path("expires_in").asLong() - 60) * 1000;
            return token;
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private JsonNode request(String path, Object body, String requestId) {
        try {
            var request = (body == null ? http.get() : http.post()).uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token())
                    .header("Prefer", "return=representation");
            if (requestId != null) request.header("PayPal-Request-Id", requestId);
            JsonNode result = body == null ? request.retrieve().body(JsonNode.class)
                    : ((RestClient.RequestBodySpec) request).contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
            if (result == null) throw new RestClientException("Empty PayPal response");
            return result;
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    public JsonNode create(Order order) {
        if ("live".equals(config.getMode()) && config.getWebhookId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "正式收款前请配置 PAYPAL_WEBHOOK_ID");
        }
        String base = config.getFrontendUrl().replaceAll("/+$", "");
        URI uri;
        try { uri = URI.create(base); }
        catch (IllegalArgumentException exception) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PAYPAL_FRONTEND_URL 配置无效"); }
        if (uri.getHost() == null || uri.getRawQuery() != null || uri.getFragment() != null
                || uri.getUserInfo() != null
                || ("live".equals(config.getMode()) && !"https".equals(uri.getScheme()))
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                && List.of("localhost", "127.0.0.1").contains(uri.getHost())))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PAYPAL_FRONTEND_URL 配置无效");
        }
        String callback = base + "/payment-return?order=" + order.getId();
        return request("/v2/checkout/orders", Map.of(
                "intent", "CAPTURE",
                "purchase_units", List.of(Map.of("reference_id", order.getOrderNo(),
                        "custom_id", order.getId().toString(), "invoice_id", order.getOrderNo(),
                        "amount", Map.of("currency_code", order.getCurrency(), "value", order.getTotalAmount().toPlainString()))),
                "payment_source", Map.of("paypal", Map.of("experience_context", Map.of(
                        "brand_name", "XOANA", "user_action", "PAY_NOW", "shipping_preference", "NO_SHIPPING",
                        "return_url", callback, "cancel_url", callback + "&cancel=true")))), key(order, "create"));
    }

    public JsonNode getOrder(String id) { return request("/v2/checkout/orders/" + safeId(id), null, null); }
    public JsonNode capture(Order order) {
        return request("/v2/checkout/orders/" + safeId(order.getPaypalOrderId()) + "/capture", Map.of(), key(order, "capture"));
    }
    public JsonNode refund(Order order) {
        return request("/v2/payments/captures/" + safeId(order.getPaymentId()) + "/refund",
                Map.of("amount", Map.of("currency_code", order.getCurrency(), "value", order.getTotalAmount().toPlainString())), key(order, "refund"));
    }
    public JsonNode getCapture(String id) { return request("/v2/payments/captures/" + safeId(id), null, null); }

    public boolean verify(JsonNode event, HttpHeaders headers) {
        if (config.getWebhookId().isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PayPal Webhook 尚未配置");
        var payload = new java.util.HashMap<String, Object>();
        for (String name : List.of("auth_algo", "cert_url", "transmission_id", "transmission_sig", "transmission_time")) {
            String value = headers.getFirst("paypal-" + name.replace('_', '-'));
            if (value == null || value.isBlank() || value.length() > 4096) return false;
            payload.put(name, value);
        }
        // The URL is passed to PayPal's verifier, never fetched by this server.
        payload.put("webhook_id", config.getWebhookId());
        payload.put("webhook_event", event);
        return "SUCCESS".equals(request("/v1/notifications/verify-webhook-signature", payload, null)
                .path("verification_status").asText());
    }

    public String approvalUrl(JsonNode order) {
        for (JsonNode link : order.path("links")) {
            if (List.of("payer-action", "approve").contains(link.path("rel").asText())) {
                String url = link.path("href").asText();
                URI uri;
                try { uri = URI.create(url); }
                catch (IllegalArgumentException exception) { continue; }
                String host = "live".equals(config.getMode()) ? "www.paypal.com" : "www.sandbox.paypal.com";
                if ("https".equals(uri.getScheme()) && host.equals(uri.getHost()) && uri.getUserInfo() == null
                        && uri.getPort() == -1) return url;
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "PayPal 订单不可继续，请刷新订单 / Refresh your order");
    }

    private String safeId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9]+")) throw new ResponseStatusException(HttpStatus.CONFLICT, "PayPal 交易编号无效");
        return id;
    }
    private String key(Order order, String operation) {
        return UUID.nameUUIDFromBytes((order.getOrderNo() + ":" + operation).getBytes(StandardCharsets.UTF_8)).toString();
    }
    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "PayPal 暂时无法确认结果，请稍后重试或查看订单 / PayPal could not confirm the result. Retry or check your orders.");
    }
}
