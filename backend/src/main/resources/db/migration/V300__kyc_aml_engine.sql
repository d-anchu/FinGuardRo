-- Flyway migration V300: KYC & AML engine
-- Extends kyc_cases (created in V1) which the payment module already reads through KycGateway.
-- Payment contract (unchanged): approved  <=>  state = 'KYC_APPROVED' AND aml_status = 'CLEARED'

-- Identities will come from Supabase Auth (auth.users), not the local users table,
-- so kyc_cases must not require a local users row.
ALTER TABLE kyc_cases DROP CONSTRAINT IF EXISTS kyc_cases_user_id_fkey;

ALTER TABLE kyc_cases
    ADD COLUMN IF NOT EXISTS full_name                   VARCHAR(255),
    ADD COLUMN IF NOT EXISTS date_of_birth               DATE,
    ADD COLUMN IF NOT EXISTS nationality                 CHAR(2),
    ADD COLUMN IF NOT EXISTS residence_country           CHAR(2),
    ADD COLUMN IF NOT EXISTS address_line                VARCHAR(500),
    ADD COLUMN IF NOT EXISTS city                        VARCHAR(100),
    ADD COLUMN IF NOT EXISTS postal_code                 VARCHAR(12),
    ADD COLUMN IF NOT EXISTS declared_doc_type           VARCHAR(20),
    ADD COLUMN IF NOT EXISTS declared_doc_number_masked  VARCHAR(40),
    ADD COLUMN IF NOT EXISTS declared_doc_number_hmac    CHAR(64),
    ADD COLUMN IF NOT EXISTS kyc_risk_score              INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS aml_risk_score              INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS overall_risk_score          INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS decision                    VARCHAR(20),
    ADD COLUMN IF NOT EXISTS decision_reason             VARCHAR(500),
    ADD COLUMN IF NOT EXISTS decided_by                  VARCHAR(64),
    ADD COLUMN IF NOT EXISTS decided_at                  TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS submitted_at                TIMESTAMPTZ;

ALTER TABLE kyc_cases ADD CONSTRAINT chk_kyc_state CHECK (state IN
    ('PENDING','SUBMITTED','PROCESSING','MANUAL_REVIEW','KYC_APPROVED','KYC_REJECTED'));
ALTER TABLE kyc_cases ADD CONSTRAINT chk_kyc_aml_status CHECK (aml_status IN
    ('PENDING','CLEARED','REVIEW','BLOCKED'));
ALTER TABLE kyc_cases ADD CONSTRAINT chk_kyc_risk_level CHECK (risk_level IN ('LOW','MEDIUM','HIGH'));

-- One live case per customer (a rejected case frees the slot for a new application).
CREATE UNIQUE INDEX IF NOT EXISTS uq_kyc_one_live_case ON kyc_cases (user_id) WHERE state <> 'KYC_REJECTED';
-- The same identity document cannot back two live accounts (fraud / duplicate-identity control).
CREATE UNIQUE INDEX IF NOT EXISTS uq_kyc_identity_doc ON kyc_cases (declared_doc_type, declared_doc_number_hmac)
    WHERE state <> 'KYC_REJECTED' AND declared_doc_number_hmac IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_kyc_cases_state ON kyc_cases (state);

-- ---------------------------------------------------------------- documents
CREATE TABLE kyc_documents (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id           UUID NOT NULL REFERENCES kyc_cases (id) ON DELETE CASCADE,
    user_id           UUID NOT NULL,
    doc_type          VARCHAR(20) NOT NULL CHECK (doc_type IN
                          ('PASSPORT','AADHAAR','PAN','DRIVING_LICENCE','VOTER_ID')),
    original_filename VARCHAR(255) NOT NULL,
    content_type      VARCHAR(20)  NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png')),
    size_bytes        BIGINT NOT NULL CHECK (size_bytes > 0),
    sha256            CHAR(64) NOT NULL,
    storage_key       CHAR(36) NOT NULL UNIQUE,         -- opaque key of the AES-GCM encrypted blob
    status            VARCHAR(12) NOT NULL DEFAULT 'PENDING'
                          CHECK (status IN ('PENDING','PROCESSING','VERIFIED','REJECTED')),
    status_reason     VARCHAR(300),
    needs_review      BOOLEAN NOT NULL DEFAULT FALSE,   -- PROCESSING + needs_review = waiting for a human
    uploaded_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    processed_at      TIMESTAMPTZ,
    reviewed_by       VARCHAR(64),
    reviewed_at       TIMESTAMPTZ,
    UNIQUE (case_id, sha256)
);
CREATE INDEX idx_kyc_documents_case ON kyc_documents (case_id);

CREATE TABLE kyc_ocr_results (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id            UUID NOT NULL UNIQUE REFERENCES kyc_documents (id) ON DELETE CASCADE,
    engine                 VARCHAR(30) NOT NULL,
    mean_confidence        NUMERIC(5,2),
    raw_text_enc           BYTEA,                        -- encrypted: raw OCR text contains PII
    full_name              VARCHAR(255),
    date_of_birth          DATE,
    document_number_masked VARCHAR(40),
    document_expiry        DATE,
    address                VARCHAR(500),
    field_confidence       JSONB NOT NULL DEFAULT '{}'::jsonb,
    checks                 JSONB NOT NULL DEFAULT '[]'::jsonb,
    manually_corrected     BOOLEAN NOT NULL DEFAULT FALSE,
    corrected_by           VARCHAR(64),
    corrected_at           TIMESTAMPTZ,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ---------------------------------------------------------------- AML
CREATE TABLE watchlist_entries (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    list_type     VARCHAR(16) NOT NULL CHECK (list_type IN ('SANCTIONS','PEP','ADVERSE_MEDIA')),
    name          VARCHAR(255) NOT NULL,
    aliases       TEXT NOT NULL DEFAULT '',              -- '|' separated
    date_of_birth DATE,
    country       CHAR(2),
    source        VARCHAR(80) NOT NULL,
    category      VARCHAR(40),
    detail        VARCHAR(500),
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_watchlist_active ON watchlist_entries (active, list_type);

CREATE TABLE aml_screenings (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id        UUID NOT NULL REFERENCES kyc_cases (id) ON DELETE CASCADE,
    trigger_type   VARCHAR(12) NOT NULL CHECK (trigger_type IN ('ONBOARDING','RESCREEN')),
    screened_names TEXT NOT NULL,
    status         VARCHAR(16) NOT NULL CHECK (status IN ('CLEAR','POTENTIAL_MATCH')),
    match_count    INTEGER NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_aml_screenings_case ON aml_screenings (case_id);

CREATE TABLE aml_alerts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id         UUID NOT NULL REFERENCES kyc_cases (id) ON DELETE CASCADE,
    alert_type      VARCHAR(24) NOT NULL CHECK (alert_type IN
                        ('SANCTIONS','PEP','ADVERSE_MEDIA','HIGH_RISK_JURISDICTION')),
    severity        VARCHAR(10) NOT NULL CHECK (severity IN ('LOW','MEDIUM','HIGH','CRITICAL')),
    status          VARCHAR(14) NOT NULL DEFAULT 'OPEN'
                        CHECK (status IN ('OPEN','INVESTIGATING','ESCALATED','RESOLVED')),
    summary         VARCHAR(500) NOT NULL,
    assigned_to     VARCHAR(64),
    resolution      VARCHAR(16) CHECK (resolution IN ('FALSE_POSITIVE','TRUE_MATCH')),
    resolution_note VARCHAR(1000),
    resolved_by     VARCHAR(64),
    resolved_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK ((status = 'RESOLVED') = (resolution IS NOT NULL))
);
CREATE INDEX idx_aml_alerts_status ON aml_alerts (status);
CREATE INDEX idx_aml_alerts_case ON aml_alerts (case_id);

CREATE TABLE aml_matches (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    screening_id  UUID NOT NULL REFERENCES aml_screenings (id) ON DELETE CASCADE,
    case_id       UUID NOT NULL REFERENCES kyc_cases (id) ON DELETE CASCADE,
    entry_id      UUID NOT NULL REFERENCES watchlist_entries (id),
    alert_id      UUID REFERENCES aml_alerts (id) ON DELETE SET NULL,
    list_type     VARCHAR(16) NOT NULL,
    score         NUMERIC(4,3) NOT NULL,
    matched_name  VARCHAR(255) NOT NULL,
    dob_relation  VARCHAR(12) NOT NULL,
    disposition   VARCHAR(16) NOT NULL DEFAULT 'OPEN'
                      CHECK (disposition IN ('OPEN','FALSE_POSITIVE','TRUE_MATCH')),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (case_id, entry_id)       -- a reviewed hit is never re-raised by re-screening
);

CREATE TABLE aml_alert_notes (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    alert_id   UUID NOT NULL REFERENCES aml_alerts (id) ON DELETE CASCADE,
    author     VARCHAR(64) NOT NULL,
    note       VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ---------------------------------------------------------------- audit (append-only)
CREATE TABLE kyc_audit_log (
    id         BIGSERIAL PRIMARY KEY,
    case_id    UUID,
    actor      VARCHAR(64) NOT NULL,
    action     VARCHAR(60) NOT NULL,
    detail     JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_kyc_audit_case ON kyc_audit_log (case_id, created_at);

CREATE FUNCTION kyc_audit_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'kyc_audit_log is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_kyc_audit_immutable
    BEFORE UPDATE OR DELETE ON kyc_audit_log
    FOR EACH ROW EXECUTE FUNCTION kyc_audit_immutable();
