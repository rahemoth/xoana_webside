package com.xoana.repository;

import com.xoana.model.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {
    Page<Order> findByUserId(Long userId, Pageable pageable);
    Optional<Order> findByClientToken(String clientToken);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findByIdAndUserId(Long id, Long userId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(Long id);

    Optional<Order> findByPaypalOrderId(String paypalOrderId);

    Optional<Order> findByPaymentId(String paymentId);

    @Query("SELECT o.id FROM Order o WHERE o.status = :status AND o.stockReserved = true ORDER BY o.updatedAt")
    java.util.List<Long> findReservedOrderIds(Order.OrderStatus status, org.springframework.data.domain.Pageable pageable);
}
