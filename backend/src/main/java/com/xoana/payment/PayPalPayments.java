package com.xoana.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.xoana.model.Order;
import com.xoana.model.Product;
import com.xoana.repository.OrderRepository;
import com.xoana.repository.ProductRepository;
import com.xoana.repository.SiteSettingsRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/** Locks order before products; stable gateway keys make timeout retries safe. */
@Component
public class PayPalPayments {
    private final OrderRepository orders;
    private final ProductRepository products;
    private final SiteSettingsRepository settings;
    private final EntityManager em;
    private final PayPalClient paypal;

    public PayPalPayments(OrderRepository orders, ProductRepository products, SiteSettingsRepository settings,
                          EntityManager em, PayPalClient paypal) {
        this.orders = orders;
        this.products = products;
        this.settings = settings;
        this.em = em;
        this.paypal = paypal;
    }

    public Order owned(Long id, Long userId) {
        return orders.findByIdAndUserId(id, userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional
    public Map<String, Object> start(Long id, Long userId) {
        Order order = owned(id, userId);
        if (order.getStatus() == Order.OrderStatus.PAID) return result(order);
        checkPending(order);
        if (!settings.findById(1L).map(s -> s.isCheckoutEnabled()).orElse(true)) fail("在线结账暂未开放 / Checkout is closed");
        if (!"HKD".equals(order.getCurrency())) fail("历史订单币种未确认，请重新下单 / Please create a new order in HKD");
        if (order.getTotalAmount().signum() <= 0) fail("支付金额必须大于零 / Amount must be positive");
        if (order.getPaypalOrderId() != null) {
            JsonNode remote = paypal.getOrder(order.getPaypalOrderId());
            if ("COMPLETED".equals(remote.path("status").asText())) { complete(order, remote); return result(order); }
            if (hasCapture(remote, "PENDING")) return result(order);
            if (expired(order) && !Boolean.TRUE.equals(order.getCaptureAttempted())) { cancelUncaptured(order); return result(order); }
            if ("APPROVED".equals(remote.path("status").asText())) {
                validateOrder(order, remote);
                captureRemote(order);
                return result(order);
            }
            return approval(order, remote);
        }
        changeStock(order, -1, true);
        order.setStockReserved(true);
        order.setPaymentExpiresAt(LocalDateTime.now().plusHours(3));
        order.setPaymentMethod(Order.PaymentMethod.PAYPAL);
        JsonNode remote = paypal.create(order);
        String remoteId = remote.path("id").asText();
        if (!remoteId.matches("[A-Za-z0-9]{1,100}")) fail("PayPal 未返回有效订单编号");
        order.setPaypalOrderId(remoteId);
        order.setUpdatedAt(LocalDateTime.now());
        return approval(order, remote);
    }

    @Transactional
    public Map<String, Object> capture(Long id, Long userId) {
        Order order = owned(id, userId);
        if (order.getStatus() != Order.OrderStatus.PENDING) return result(order);
        if (order.getPaypalOrderId() == null) fail("请先创建 PayPal 支付 / Start PayPal checkout first");
        reconcile(order, true);
        return result(order);
    }

    @Transactional
    public Map<String, Object> cancel(Long id, Long userId) {
        Order order = owned(id, userId);
        cancel(order);
        return result(order);
    }

    // Also called inside the admin controller's order-lock transaction.
    public void cancel(Order order) {
        if (order.getStatus() == Order.OrderStatus.CANCELLED) return;
        if (order.getStatus() == Order.OrderStatus.PAID || order.getStatus() == Order.OrderStatus.SHIPPED
                || order.getStatus() == Order.OrderStatus.DELIVERED) return;
        checkPending(order);
        if (order.getPaypalOrderId() != null) {
            JsonNode remote = paypal.getOrder(order.getPaypalOrderId());
            if ("COMPLETED".equals(remote.path("status").asText())) { complete(order, remote); return; }
            if (hasCapture(remote, "PENDING")) return;
            if (Boolean.TRUE.equals(order.getCaptureAttempted())) return;
        }
        cancelUncaptured(order);
    }

    public void refund(Order order) {
        if (order.getStatus() == Order.OrderStatus.REFUNDED) return;
        if (order.getStatus() != Order.OrderStatus.PAID && order.getStatus() != Order.OrderStatus.SHIPPED
                && order.getStatus() != Order.OrderStatus.DELIVERED) fail("当前订单不可退款 / Order cannot be refunded");
        JsonNode response = paypal.refund(order);
        if (!"COMPLETED".equals(response.path("status").asText())) {
            fail("PayPal 退款尚未完成，请稍后重试 / Refund is pending; retry later");
        }
        validateAmount(order, response.path("amount"));
        markRefunded(order, response.path("id").asText());
    }

    @Transactional
    public void sync(Long id, boolean captureApproved) {
        Order order = orders.findByIdForUpdate(id).orElse(null);
        if (order == null || order.getPaypalOrderId() == null || order.getStatus() != Order.OrderStatus.PENDING) return;
        reconcile(order, captureApproved);
    }

    private void reconcile(Order order, boolean captureApproved) {
        JsonNode remote = paypal.getOrder(order.getPaypalOrderId());
        String status = remote.path("status").asText();
        if ("COMPLETED".equals(status)) complete(order, remote);
        else if (hasCapture(remote, "PENDING")) { /* Hold stock while the financial result is unknown. */ }
        else if (hasCapture(remote, "DECLINED") || hasCapture(remote, "FAILED") || hasCapture(remote, "DENIED")) cancelUncaptured(order);
        else if ("VOIDED".equals(status) || (expired(order) && !Boolean.TRUE.equals(order.getCaptureAttempted()))) cancelUncaptured(order);
        else if (captureApproved && "APPROVED".equals(status)) {
            validateOrder(order, remote);
            captureRemote(order);
        }
        // CREATED / PAYER_ACTION_REQUIRED / pending captures remain pending; never fake success.
        order.setUpdatedAt(LocalDateTime.now());
    }

    private void captureRemote(Order order) {
        order.setCaptureAttempted(true);
        JsonNode response;
        try { response = paypal.capture(order); }
        catch (ResponseStatusException exception) {
            if (!exception.getStatusCode().is5xxServerError()) throw exception;
            // Commit the attempt marker along with the reservation. A network timeout may
            // already have charged the buyer; later reads/retries resolve it under the same key.
            order.setUpdatedAt(LocalDateTime.now());
            return;
        }
        complete(order, response);
    }

    @Transactional
    public void syncRefund(Long id) {
        Order order = orders.findByIdForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (order.getStatus() == Order.OrderStatus.REFUNDED || order.getPaymentId() == null) return;
        JsonNode capture = paypal.getCapture(order.getPaymentId());
        // A full refund is verified from PayPal, not inferred from a partial refund event.
        if ("REFUNDED".equals(capture.path("status").asText())) {
            validateAmount(order, capture.path("amount"));
            markRefunded(order, order.getPaypalRefundId());
        }
    }

    private Map<String, Object> approval(Order order, JsonNode remote) {
        Map<String, Object> result = result(order);
        result.put("approvalUrl", paypal.approvalUrl(remote));
        return result;
    }

    private void complete(Order order, JsonNode remote) {
        JsonNode unit = validateOrder(order, remote);
        JsonNode captures = unit.path("payments").path("captures");
        if (!captures.isArray() || captures.size() != 1) fail("PayPal 收款尚未完成 / Capture is not completed");
        JsonNode capture = captures.get(0);
        String status = capture.path("status").asText();
        if ("PENDING".equals(status)) return;
        if ("REFUNDED".equals(status)) {
            validateAmount(order, capture.path("amount"));
            order.setPaymentId(capture.path("id").asText());
            if (Boolean.TRUE.equals(order.getStockReserved())) changeStock(order, 1, false);
            order.setStockReserved(false);
            order.setStatus(Order.OrderStatus.REFUNDED);
            order.setUpdatedAt(LocalDateTime.now());
            return;
        }
        if ("DECLINED".equals(status) || "FAILED".equals(status) || "DENIED".equals(status)) {
            cancelUncaptured(order);
            return;
        }
        if (!"COMPLETED".equals(status) || capture.path("id").asText().isBlank()) fail("PayPal 收款尚未完成 / Capture is not completed");
        validateAmount(order, capture.path("amount"));
        if (!Boolean.TRUE.equals(order.getStockReserved())) fail("支付库存预留不存在，请联系商家");
        order.setPaymentId(capture.path("id").asText());
        order.setStatus(Order.OrderStatus.PAID);
        order.setStockReserved(false); // Stock was already deducted during checkout.
        order.setPaidAt(LocalDateTime.now());
        order.setUpdatedAt(LocalDateTime.now());
    }

    private JsonNode validateOrder(Order order, JsonNode remote) {
        if (!order.getPaypalOrderId().equals(remote.path("id").asText())) fail("PayPal 订单编号不匹配");
        JsonNode units = remote.path("purchase_units");
        if (!units.isArray() || units.size() != 1) fail("PayPal 订单明细不匹配");
        JsonNode unit = units.get(0);
        if (!order.getOrderNo().equals(unit.path("reference_id").asText())
                || !order.getId().toString().equals(unit.path("custom_id").asText())) fail("PayPal 订单归属不匹配");
        validateAmount(order, unit.path("amount"));
        return unit;
    }

    private void validateAmount(Order order, JsonNode amount) {
        try {
            if (!order.getCurrency().equals(amount.path("currency_code").asText())
                    || order.getTotalAmount().compareTo(new BigDecimal(amount.path("value").asText())) != 0) fail("PayPal 金额或币种不匹配");
        } catch (NumberFormatException exception) { fail("PayPal 金额无效"); }
    }

    private void cancelUncaptured(Order order) {
        if (Boolean.TRUE.equals(order.getStockReserved())) changeStock(order, 1, false);
        order.setStockReserved(false);
        order.setStatus(Order.OrderStatus.CANCELLED);
        order.setUpdatedAt(LocalDateTime.now());
    }

    private void markRefunded(Order order, String refundId) {
        if (order.getStatus() == Order.OrderStatus.REFUNDED) return;
        if (order.getStatus() == Order.OrderStatus.PAID) changeStock(order, 1, false);
        order.setStatus(Order.OrderStatus.REFUNDED);
        order.setPaypalRefundId(refundId);
        order.setUpdatedAt(LocalDateTime.now());
    }

    private void changeStock(Order order, int direction, boolean requireActive) {
        Map<Long, Long> quantities = new HashMap<>();
        for (var item : order.getItems()) {
            if (item.getProduct() == null) fail("订单商品不存在");
            quantities.merge(item.getProduct().getId(), item.getQuantity().longValue(), Long::sum);
        }
        for (Long id : quantities.keySet().stream().sorted().toList()) {
            Product product = products.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "商品不存在"));
            em.refresh(product, LockModeType.PESSIMISTIC_WRITE);
            long next = product.getStock() + direction * quantities.get(id);
            if (next < 0 || next > Integer.MAX_VALUE || (requireActive && (product.getDeletedAt() != null || !product.isActive()))) {
                fail("商品已下架或库存不足 / Product unavailable or insufficient stock");
            }
            product.setStock((int) next);
        }
    }

    private boolean expired(Order order) {
        return order.getPaymentExpiresAt() != null && order.getPaymentExpiresAt().isBefore(LocalDateTime.now());
    }
    private boolean hasCapture(JsonNode remote, String status) {
        for (JsonNode unit : remote.path("purchase_units")) {
            for (JsonNode capture : unit.path("payments").path("captures")) {
                if (status.equals(capture.path("status").asText())) return true;
            }
        }
        return false;
    }
    private void checkPending(Order order) {
        if (order.getStatus() != Order.OrderStatus.PENDING) fail("当前订单不可支付 / Order is not pending");
    }
    private void fail(String message) { throw new ResponseStatusException(HttpStatus.CONFLICT, message); }
    public Map<String, Object> result(Order order) {
        Map<String, Object> result = new HashMap<>();
        result.put("orderId", order.getId());
        result.put("status", order.getStatus().name());
        result.put("currency", order.getCurrency());
        result.put("paymentId", order.getPaymentId());
        return result;
    }
}
