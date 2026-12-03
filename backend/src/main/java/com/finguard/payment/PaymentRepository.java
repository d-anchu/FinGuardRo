package com.finguard.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    Optional<Payment> findByMockToken(String mockToken);

    List<Payment> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<Payment> findByStatus(PaymentState status);

    List<Payment> findByStatusAndExpiresAtBefore(PaymentState status, Instant now);

    // Atomic compare-and-set update: guarantees double-clicking Approve on a phone never triggers twice
    @Modifying
    @Query("UPDATE Payment p SET p.status = :nextStatus, p.paidAt = :paidAt WHERE p.id = :id AND p.status = :expectedStatus")
    int compareAndSetPaid(
        @Param("id") UUID id,
        @Param("expectedStatus") PaymentState expectedStatus,
        @Param("nextStatus") PaymentState nextStatus,
        @Param("paidAt") Instant paidAt
    );
}