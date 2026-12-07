package com.xoana.controller;

import com.xoana.dto.ApiResponse;
import com.xoana.dto.CreateOrderRequest;
import com.xoana.model.Order;
import com.xoana.model.OrderItem;
import com.xoana.model.Product;
import com.xoana.model.ProductOptions.Selection;
import com.xoana.model.User;
import com.xoana.repository.OrderRepository;
import com.xoana.repository.ProductRepository;
import com.xoana.repository.SiteSettingsRepository;
import com.xoana.repository.UserRepository;
import com.xoana.payment.PayPalPayments;
import org.springframework.beans.factory.annotation.Value;
import jakarta.validation.Valid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.TreeMap;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final SiteSettingsRepository siteSettingsRepository;
    private final PayPalPayments paypalPayments;
    private final String paymentMode;
    private final TransactionTemplate checkoutTransaction;

    @PersistenceContext
    private EntityManager entityManager;

    public OrderController(OrderRepository orderRepository, ProductRepository productRepository,
                           UserRepository userRepository, SiteSettingsRepository siteSettingsRepository,
                           PlatformTransactionManager transactionManager, PayPalPayments paypalPayments,
                           @Value("${app.payment-mode:paypal}") String paymentMode) {
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.siteSettingsRepository = siteSettingsRepository;
        this.paypalPayments = paypalPayments;
        this.paymentMode = paymentMode;
        this.checkoutTransaction = new TransactionTemplate(transactionManager);
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Order>> createOrder(@Valid @RequestBody CreateOrderRequest request,
                                                          Authentication auth, Locale locale) {
        if (!isCheckoutEnabled()) {
            return ResponseEntity.status(409).body(ApiResponse.error("在线结账暂未开放，请联系商家购买"));
        }
        User user = userRepository.findByUsername(auth.getName()).orElseThrow();
        String clientToken = request.getClientToken() == null ? null : request.getClientToken().trim();
        if (clientToken != null && clientToken.isEmpty()) {
            clientToken = null;
        }
        if (clientToken != null) {
            Order existing = orderRepository.findByClientToken(clientToken).orElse(null);
            if (existing != null) {
                return repeatSubmission(existing, user);
            }
        }
        String submissionToken = clientToken;
        try {
            return checkoutTransaction.execute(transaction -> saveOrder(request, user, submissionToken, locale));
        } catch (DataIntegrityViolationException exception) {
            // A concurrent retry of the same submission won the unique client_token index.
            Order existing = clientToken == null ? null : orderRepository.findByClientToken(clientToken).orElse(null);
            if (existing != null) {
                return repeatSubmission(existing, user);
            }
            throw exception;
        }
    }

    private ResponseEntity<ApiResponse<Order>> saveOrder(CreateOrderRequest request, User user, String clientToken, Locale locale) {
        if (clientToken != null) {
            Order existing = orderRepository.findByClientToken(clientToken).orElse(null);
            if (existing != null) return repeatSubmission(existing, user);
        }
        List<OrderItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        Map<Long, List<CreateOrderRequest.OrderItemRequest>> byProduct = new TreeMap<>();
        for (CreateOrderRequest.OrderItemRequest item : request.getItems()) {
            byProduct.computeIfAbsent(item.getProductId(), id -> new ArrayList<>()).add(item);
        }

        Order order = Order.builder()
                .orderNo("XO" + UUID.randomUUID().toString().replace("-", ""))
                .user(user)
                .shippingAddress(request.getShippingAddress())
                .contactName(request.getContactName())
                .contactPhone(request.getContactPhone())
                .paymentMethod(request.getPaymentMethod())
                .currency("HKD")
                .remark(request.getRemark())
                .clientToken(clientToken)
                .status(Order.OrderStatus.PENDING)
                .build();

        // Each product is read once, with a consistent price/stock snapshot and lock order.
        for (var requested : byProduct.entrySet()) {
            Product product = productRepository.findByIdForUpdate(requested.getKey())
                    .filter(p -> p.getDeletedAt() == null)
                    .filter(Product::isActive).orElse(null);
            if (product == null) {
                return ResponseEntity.badRequest().body(ApiResponse.error("商品不存在或已下架"));
            }
            long totalQuantity = requested.getValue().stream().mapToLong(line -> line.getQuantity()).sum();
            if (totalQuantity > product.getStock()) {
                return ResponseEntity.status(409).body(ApiResponse.error("商品库存不足"));
            }
            Map<List<Selection>, Integer> quantitiesBySelection = new LinkedHashMap<>();
            for (var line : requested.getValue()) {
                var selections = product.getProductOptions().select(line.getSelectedOptions());
                if (selections.isEmpty()) {
                    String message = "en".equals(locale.getLanguage())
                            ? "Select an available combination of options for " + product.getName() + " and update your cart."
                            : "请重新选择“" + product.getName() + "”的可用规格并更新购物车";
                    return ResponseEntity.badRequest().body(ApiResponse.error(message));
                }
                quantitiesBySelection.merge(selections.get(), line.getQuantity(), Integer::sum);
            }
            for (var line : quantitiesBySelection.entrySet()) {
                BigDecimal itemTotal = product.getPrice().multiply(BigDecimal.valueOf(line.getValue()));
                items.add(OrderItem.builder()
                        .order(order)
                        .product(product)
                        .productName(product.getName())
                        .productImage(product.getCoverImage())
                        .selectedOptions(line.getKey())
                        .quantity(line.getValue())
                        .unitPrice(product.getPrice())
                        .totalPrice(itemTotal)
                        .build());
                total = total.add(itemTotal);
            }
            if (total.compareTo(new BigDecimal("99999999.99")) > 0) {
                return ResponseEntity.badRequest().body(ApiResponse.error("订单金额超出支持范围，请拆分订单"));
            }
        }

        order.setItems(items);
        order.setTotalAmount(total);
        return ResponseEntity.ok(ApiResponse.success(orderRepository.save(order)));
    }

    private ResponseEntity<ApiResponse<Order>> repeatSubmission(Order existing, User user) {
        if (existing.getUser() == null || !existing.getUser().getId().equals(user.getId())) {
            return ResponseEntity.status(409).body(ApiResponse.error("订单提交标识已被使用"));
        }
        return ResponseEntity.ok(ApiResponse.success(existing));
    }

    @GetMapping("/my")
    public ResponseEntity<ApiResponse<Page<Order>>> getMyOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            Authentication auth) {
        User user = userRepository.findByUsername(auth.getName()).orElseThrow();
        PageRequest pageable = Pagination.of(page, size, Sort.by("createdAt").descending());
        return ResponseEntity.ok(ApiResponse.success(orderRepository.findByUserId(user.getId(), pageable)));
    }

    @GetMapping("/admin/all")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Page<Order>>> getAllOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        PageRequest pageable = Pagination.of(page, size, Sort.by("createdAt").descending());
        return ResponseEntity.ok(ApiResponse.success(orderRepository.findAll(pageable)));
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<ApiResponse<Order>> updateOrderStatus(@PathVariable Long id,
                                                                 @RequestParam Order.OrderStatus status) {
        return orderRepository.findByIdForUpdate(id)
                .map(order -> {
                    if (order.getStatus() == status) {
                        return ResponseEntity.ok(ApiResponse.success(order));
                    }
                    if (!canTransition(order.getStatus(), status)) {
                        return ResponseEntity.status(409).body(ApiResponse.<Order>error("当前订单状态不能变更为该状态"));
                    }
                    if (order.getPaypalOrderId() != null) {
                        if (status == Order.OrderStatus.REFUNDED) {
                            paypalPayments.refund(order);
                            return ResponseEntity.ok(ApiResponse.success(orderRepository.save(order)));
                        }
                        if (status == Order.OrderStatus.CANCELLED) {
                            paypalPayments.cancel(order);
                            return ResponseEntity.ok(ApiResponse.success(orderRepository.save(order)));
                        }
                    }
                    if (order.getStatus() == Order.OrderStatus.PAID && status == Order.OrderStatus.REFUNDED) {
                        Map<Long, Long> quantities = new HashMap<>();
                        for (OrderItem item : order.getItems()) {
                            if (item.getProduct() == null) {
                                return ResponseEntity.status(409).body(ApiResponse.<Order>error("订单商品不存在，无法恢复库存"));
                            }
                            quantities.merge(item.getProduct().getId(), item.getQuantity().longValue(), Long::sum);
                        }
                        Map<Long, Product> lockedProducts = new HashMap<>();
                        for (Long productId : quantities.keySet().stream().sorted().toList()) {
                            Product product = productRepository.findById(productId).orElse(null);
                            if (product == null) {
                                return ResponseEntity.status(409).body(ApiResponse.<Order>error("订单商品不存在，无法恢复库存"));
                            }
                            entityManager.refresh(product, LockModeType.PESSIMISTIC_WRITE);
                            if ((long) product.getStock() + quantities.get(productId) > Integer.MAX_VALUE) {
                                return ResponseEntity.status(409).body(ApiResponse.<Order>error("库存超出支持范围"));
                            }
                            lockedProducts.put(productId, product);
                        }
                        for (Map.Entry<Long, Product> entry : lockedProducts.entrySet()) {
                            Product product = entry.getValue();
                            product.setStock(product.getStock() + quantities.get(entry.getKey()).intValue());
                        }
                    }
                    order.setStatus(status);
                    order.setUpdatedAt(LocalDateTime.now());
                    return ResponseEntity.ok(ApiResponse.success(orderRepository.save(order)));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    // Real checkout by default. Mock is an explicit dev/test-only setting.
    @PostMapping("/{id}/pay")
    @Transactional
    public ResponseEntity<ApiResponse<Map<String, Object>>> processPayment(@PathVariable Long id,
                                                              @RequestParam Order.PaymentMethod method,
                                                              Authentication auth) {
        if (!"mock".equals(paymentMode)) {
            if (method != Order.PaymentMethod.PAYPAL) {
                return ResponseEntity.badRequest().body(ApiResponse.error("仅支持 PayPal / Only PayPal is supported"));
            }
            User owner = userRepository.findByUsername(auth.getName()).orElseThrow();
            return ResponseEntity.ok(ApiResponse.success(paypalPayments.start(id, owner.getId())));
        }
        if (!isCheckoutEnabled()) {
            return ResponseEntity.status(409).body(ApiResponse.error("在线结账暂未开放，请联系商家购买"));
        }
        User user = userRepository.findByUsername(auth.getName()).orElseThrow();
        Order order = orderRepository.findByIdAndUserId(id, user.getId()).orElse(null);
        if (order == null) {
            return ResponseEntity.notFound().build();
        }
        if (order.getStatus() != Order.OrderStatus.PENDING && order.getStatus() != Order.OrderStatus.PAID) {
            return ResponseEntity.status(409).body(ApiResponse.error("当前订单状态不能支付"));
        }
        // Repeat requests reuse the original payment rather than issuing another one.
        if (order.getStatus() == Order.OrderStatus.PENDING) {
            Map<Long, Long> quantities = new HashMap<>();
            for (OrderItem item : order.getItems()) {
                if (item.getProduct() == null) {
                    return ResponseEntity.status(409).body(ApiResponse.error("订单商品不存在"));
                }
                quantities.merge(item.getProduct().getId(), item.getQuantity().longValue(), Long::sum);
            }
            Map<Long, Product> lockedProducts = new HashMap<>();
            // Lock products in a stable order to avoid deadlocks between overlapping carts.
            for (Long productId : quantities.keySet().stream().sorted().toList()) {
                Product product = productRepository.findById(productId).orElse(null);
                if (product == null) {
                    return ResponseEntity.status(409).body(ApiResponse.error("订单商品不存在"));
                }
                // Refresh also avoids stale stock already loaded with the order's eager items.
                entityManager.refresh(product, LockModeType.PESSIMISTIC_WRITE);
                if (product.getDeletedAt() != null || !product.isActive() || quantities.get(productId) > product.getStock()) {
                    return ResponseEntity.status(409).body(ApiResponse.error("商品已下架或库存不足"));
                }
                lockedProducts.put(productId, product);
            }
            for (Map.Entry<Long, Product> entry : lockedProducts.entrySet()) {
                Product product = entry.getValue();
                product.setStock(product.getStock() - quantities.get(entry.getKey()).intValue());
            }
            order.setStatus(Order.OrderStatus.PAID);
            order.setPaidAt(LocalDateTime.now());
            order.setUpdatedAt(LocalDateTime.now());
            order.setPaymentMethod(method);
            order.setPaymentId("MOCK_" + UUID.randomUUID().toString().replace("-", "").toUpperCase());
            orderRepository.save(order);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("orderId", order.getId());
        result.put("orderNo", order.getOrderNo());
        result.put("paymentId", order.getPaymentId());
        result.put("status", order.getStatus().name());
        result.put("message", "测试支付成功，生产环境请接入真实支付网关");
        return ResponseEntity.ok(ApiResponse.success("支付成功（测试模式）", result));
    }

    private boolean isCheckoutEnabled() {
        return siteSettingsRepository.findById(1L).map(settings -> settings.isCheckoutEnabled()).orElse(true);
    }

    private boolean canTransition(Order.OrderStatus current, Order.OrderStatus next) {
        return switch (current) {
            case PENDING -> next == Order.OrderStatus.CANCELLED;
            case PAID -> next == Order.OrderStatus.SHIPPED || next == Order.OrderStatus.REFUNDED;
            case SHIPPED -> next == Order.OrderStatus.DELIVERED || next == Order.OrderStatus.REFUNDED;
            case DELIVERED -> next == Order.OrderStatus.REFUNDED;
            case CANCELLED, REFUNDED -> false;
        };
    }
}
