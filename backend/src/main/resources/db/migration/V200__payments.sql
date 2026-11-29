-- Flyway migration V200: Payments and USDC settlement transactions

CREATE TABLE IF NOT EXISTS payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference VARCHAR(24) NOT NULL UNIQUE,
    user_id UUID NOT NULL,
    kyc_case_id UUID NOT NULL,
    kyc_approved_at TIMESTAMPTZ NOT NULL,
    amount_paise BIGINT NOT NULL CHECK (amount_paise > 0),
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    purpose VARCHAR(80),
    payment_method VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (
        status IN (
            'CREATED',
            'AWAITING_PAYMENT',
            'PAID',
            'CONVERTING',
            'USDC_ALLOCATED',
            'CHAIN_SUBMITTED',
            'COMPLETED',
            'CHAIN_FAILED',
            'FAILED',
            'EXPIRED',
            'CANCELLED'
        )
    ),
    idempotency_key VARCHAR(64) NOT NULL,
    gateway_ref VARCHAR(80),
    mock_token VARCHAR(32) UNIQUE,
    expires_at TIMESTAMPTZ,
    fx_quote_id UUID,
    wallet_address VARCHAR(42) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    paid_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_payments_user_id ON payments (user_id);
CREATE INDEX IF NOT EXISTS idx_payments_status ON payments (status);
CREATE INDEX IF NOT EXISTS idx_payments_idempotency_key ON payments (idempotency_key);

CREATE TABLE IF NOT EXISTS usdc_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID NOT NULL UNIQUE REFERENCES payments (id) ON DELETE CASCADE,
    usd_amount NUMERIC(18, 6) NOT NULL,
    usdc_amount NUMERIC(18, 6) NOT NULL,
    usdc_base_units NUMERIC(38, 0) NOT NULL,
    exchange_rate NUMERIC(18, 6) NOT NULL,
    wallet_address VARCHAR(42) NOT NULL,
    token_address VARCHAR(42) NOT NULL,
    token_mode VARCHAR(20) NOT NULL,
    network VARCHAR(30) NOT NULL,
    chain_id INTEGER NOT NULL,
    tx_hash VARCHAR(66),
    blockchain_status VARCHAR(20) NOT NULL,
    block_number BIGINT,
    attempts INTEGER NOT NULL DEFAULT 0,
    error VARCHAR(300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    confirmed_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_usdc_transactions_status ON usdc_transactions (blockchain_status);
