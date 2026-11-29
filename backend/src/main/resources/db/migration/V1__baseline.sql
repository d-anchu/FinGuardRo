-- Flyway migration V1: Baseline schema for users, KYC cases, and FX quotes

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'USER',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS kyc_cases (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    state VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    aml_status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    risk_level VARCHAR(32) NOT NULL DEFAULT 'LOW',
    verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_kyc_cases_user_id ON kyc_cases (user_id);

CREATE TABLE IF NOT EXISTS fx_quotes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    inr_per_usd NUMERIC(18, 6) NOT NULL,
    source VARCHAR(30) NOT NULL,
    rate_date DATE,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    valid_until TIMESTAMPTZ NOT NULL,
    is_demo BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX IF NOT EXISTS idx_fx_quotes_valid_until ON fx_quotes (valid_until);
