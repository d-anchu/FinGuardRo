package com.finguard.blockchain;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UsdcTransactionRepository extends JpaRepository<UsdcTransaction, UUID> {
    Optional<UsdcTransaction> findByPaymentId(UUID paymentId);
    List<UsdcTransaction> findByBlockchainStatus(String blockchainStatus);
}