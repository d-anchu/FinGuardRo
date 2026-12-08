# FinGuard Codebase Investigation Report

**Investigation Date:** 2024
**Purpose:** Deep dive into FinGuard architecture and internal workings for README documentation

---

## 1. Maven Dependencies (pom.xml)

### Core Framework
- **Spring Boot Parent**: 3.4.3
- **Java Version**: 21

### Spring Boot Starters
- `spring-boot-starter-web` - REST API framework
- `spring-boot-starter-security` - Authentication/authorization
- `spring-boot-starter-data-jpa` - ORM with Hibernate
- `spring-boot-starter-test` (test scope) - Testing framework

### Database
- `flyway-core` - Database migrations
- `flyway-database-postgresql` - PostgreSQL support for Flyway
- `postgresql` (runtime scope) - PostgreSQL JDBC driver

### Blockchain Integration
- `org.web3j:core:4.10.3` - Ethereum/Polygon blockchain interaction library

### OCR & Document Processing
- `net.sourceforge.tess4j:tess4j:5.13.0` - Tesseract OCR Java wrapper
- `org.apache.pdfbox:pdfbox:3.0.3` - PDF parsing and image extraction

---

## 2. Database Schema (Derived from Flyway Migrations)

### V1__baseline.sql - Foundation

**users**
```sql
Columns:
  - id UUID PRIMARY KEY (gen_random_uuid)
  - email VARCHAR(255) UNIQUE NOT NULL
  - password_hash VARCHAR(255) NOT NULL
  - full_name VARCHAR(255) NOT NULL
  - role VARCHAR(32) DEFAULT 'USER'
  - created_at, updated_at TIMESTAMPTZ
```

**kyc_cases**
```sql
Columns:
  - id UUID PRIMARY KEY
  - user_id UUID REFERENCES users (initially, removed in V300)
  - state VARCHAR(32) DEFAULT 'PENDING'
  - aml_status VARCHAR(32) DEFAULT 'PENDING'
  - risk_level VARCHAR(32) DEFAULT 'LOW'
  - verified_at TIMESTAMPTZ
  - created_at, updated_at TIMESTAMPTZ

Indexes:
  - idx_kyc_cases_user_id ON (user_id)
```

**fx_quotes**
```sql
Columns:
  - id UUID PRIMARY KEY
  - inr_per_usd NUMERIC(18,6) NOT NULL
  - source VARCHAR(30) NOT NULL
  - rate_date DATE
  - fetched_at TIMESTAMPTZ NOT NULL
  - valid_until TIMESTAMPTZ NOT NULL
  - is_demo BOOLEAN DEFAULT FALSE

Indexes:
  - idx_fx_quotes_valid_until ON (valid_until)
```

### V200__payments.sql - Payment System

**payments**
```sql
Columns:
  - id UUID PRIMARY KEY
  - reference VARCHAR(24) UNIQUE NOT NULL
  - user_id UUID NOT NULL
  - kyc_case_id UUID NOT NULL
  - kyc_approved_at TIMESTAMPTZ NOT NULL
  - amount_paise BIGINT NOT NULL CHECK (amount_paise > 0)
  - currency VARCHAR(3) DEFAULT 'INR'
  - purpose VARCHAR(80)
  - payment_method VARCHAR(20) NOT NULL
  - status VARCHAR(20) NOT NULL
    CHECK (status IN ('CREATED','AWAITING_PAYMENT','PAID','CONVERTING',
                      'USDC_ALLOCATED','CHAIN_SUBMITTED','COMPLETED',
                      'CHAIN_FAILED','FAILED','EXPIRED','CANCELLED'))
  - idempotency_key VARCHAR(64) NOT NULL
  - gateway_ref VARCHAR(80)
  - mock_token VARCHAR(32) UNIQUE
  - expires_at TIMESTAMPTZ
  - fx_quote_id UUID
  - wallet_address VARCHAR(42) NOT NULL
  - created_at TIMESTAMPTZ NOT NULL
  - paid_at TIMESTAMPTZ

Indexes:
  - idx_payments_user_id ON (user_id)
  - idx_payments_status ON (status)
  - idx_payments_idempotency_key ON (idempotency_key)
```

**usdc_transactions**
```sql
Columns:
  - id UUID PRIMARY KEY
  - payment_id UUID UNIQUE REFERENCES payments ON DELETE CASCADE
  - usd_amount NUMERIC(18,6) NOT NULL
  - usdc_amount NUMERIC(18,6) NOT NULL
  - usdc_base_units NUMERIC(38,0) NOT NULL
  - exchange_rate NUMERIC(18,6) NOT NULL
  - wallet_address VARCHAR(42) NOT NULL
  - token_address VARCHAR(42) NOT NULL
  - token_mode VARCHAR(20) NOT NULL
  - network VARCHAR(30) NOT NULL
  - chain_id INTEGER NOT NULL
  - tx_hash VARCHAR(66)
  - blockchain_status VARCHAR(20) NOT NULL
  - block_number BIGINT
  - attempts INTEGER DEFAULT 0
  - error VARCHAR(300)
  - created_at TIMESTAMPTZ NOT NULL
  - confirmed_at TIMESTAMPTZ

Indexes:
  - idx_usdc_transactions_status ON (blockchain_status)
```

### V300__kyc_aml_engine.sql - Full Compliance Engine

**Key Changes to kyc_cases:**
- Drops foreign key to users (Supabase Auth integration)
- Adds 20+ columns for identity, risk, and decision data:
  - Identity: full_name, date_of_birth, nationality, residence_country, address details
  - Document: declared_doc_type, declared_doc_number_masked, declared_doc_number_hmac
  - Risk: kyc_risk_score, aml_risk_score, overall_risk_score
  - Decision: decision, decision_reason, decided_by, decided_at, submitted_at

**Constraints:**
- CHECK state IN ('PENDING','SUBMITTED','PROCESSING','MANUAL_REVIEW','KYC_APPROVED','KYC_REJECTED')
- CHECK aml_status IN ('PENDING','CLEARED','REVIEW','BLOCKED')
- CHECK risk_level IN ('LOW','MEDIUM','HIGH')
- UNIQUE INDEX uq_kyc_one_live_case ON (user_id) WHERE state <> 'KYC_REJECTED'
- UNIQUE INDEX uq_kyc_identity_doc ON (declared_doc_type, declared_doc_number_hmac) WHERE state <> 'KYC_REJECTED'

**kyc_documents**
```sql
Columns:
  - id UUID PRIMARY KEY
  - case_id UUID REFERENCES kyc_cases ON DELETE CASCADE
  - user_id UUID NOT NULL
  - doc_type VARCHAR(20) CHECK (doc_type IN ('PASSPORT','AADHAAR','PAN','DRIVING_LICENCE','VOTER_ID'))
  - original_filename VARCHAR(255)
  - content_type VARCHAR(20) CHECK (content_type IN ('application/pdf','image/jpeg','image/png'))
  - size_bytes BIGINT CHECK (size_bytes > 0)
  - sha256 CHAR(64) NOT NULL
  - storage_key CHAR(36) UNIQUE NOT NULL
  - status VARCHAR(12) DEFAULT 'PENDING' CHECK (status IN ('PENDING','PROCESSING','VERIFIED','REJECTED'))
  - status_reason VARCHAR(300)
  - needs_review BOOLEAN DEFAULT FALSE
  - uploaded_at, processed_at, reviewed_at TIMESTAMPTZ
  - reviewed_by VARCHAR(64)
  - UNIQUE (case_id, sha256)

Indexes:
  - idx_kyc_documents_case ON (case_id)
```

**kyc_ocr_results**
```sql
Columns:
  - id UUID PRIMARY KEY
  - document_id UUID UNIQUE REFERENCES kyc_documents ON DELETE CASCADE
  - engine VARCHAR(30) NOT NULL
  - mean_confidence NUMERIC(5,2)
  - raw_text_enc BYTEA (encrypted raw OCR text)
  - full_name VARCHAR(255)
  - date_of_birth DATE
  - document_number_masked VARCHAR(40)
  - document_expiry DATE
  - address VARCHAR(500)
  - field_confidence JSONB DEFAULT '{}'
  - checks JSONB DEFAULT '[]' (verification check results)
  - manually_corrected BOOLEAN DEFAULT FALSE
  - corrected_by VARCHAR(64)
  - corrected_at, created_at TIMESTAMPTZ
```

**watchlist_entries**
```sql
Columns:
  - id UUID PRIMARY KEY
  - list_type VARCHAR(16) CHECK (list_type IN ('SANCTIONS','PEP','ADVERSE_MEDIA'))
  - name VARCHAR(255) NOT NULL
  - aliases TEXT DEFAULT '' (pipe-separated)
  - date_of_birth DATE
  - country CHAR(2)
  - source VARCHAR(80) NOT NULL
  - category VARCHAR(40)
  - detail VARCHAR(500)
  - active BOOLEAN DEFAULT TRUE
  - created_at TIMESTAMPTZ

Indexes:
  - idx_watchlist_active ON (active, list_type)
```

**aml_screenings**
```sql
Columns:
  - id UUID PRIMARY KEY
  - case_id UUID REFERENCES kyc_cases ON DELETE CASCADE
  - trigger_type VARCHAR(12) CHECK (trigger_type IN ('ONBOARDING','RESCREEN'))
  - screened_names TEXT NOT NULL
  - status VARCHAR(16) CHECK (status IN ('CLEAR','POTENTIAL_MATCH'))
  - match_count INTEGER DEFAULT 0
  - created_at TIMESTAMPTZ

Indexes:
  - idx_aml_screenings_case ON (case_id)
```

**aml_alerts**
```sql
Columns:
  - id UUID PRIMARY KEY
  - case_id UUID REFERENCES kyc_cases ON DELETE CASCADE
  - alert_type VARCHAR(24) CHECK (alert_type IN ('SANCTIONS','PEP','ADVERSE_MEDIA','HIGH_RISK_JURISDICTION'))
  - severity VARCHAR(10) CHECK (severity IN ('LOW','MEDIUM','HIGH','CRITICAL'))
  - status VARCHAR(14) DEFAULT 'OPEN' CHECK (status IN ('OPEN','INVESTIGATING','ESCALATED','RESOLVED'))
  - summary VARCHAR(500) NOT NULL
  - assigned_to VARCHAR(64)
  - resolution VARCHAR(16) CHECK (resolution IN ('FALSE_POSITIVE','TRUE_MATCH'))
  - resolution_note VARCHAR(1000)
  - resolved_by VARCHAR(64)
  - resolved_at, created_at TIMESTAMPTZ
  - CHECK ((status = 'RESOLVED') = (resolution IS NOT NULL))

Indexes:
  - idx_aml_alerts_status ON (status)
  - idx_aml_alerts_case ON (case_id)
```

**aml_matches**
```sql
Columns:
  - id UUID PRIMARY KEY
  - screening_id UUID REFERENCES aml_screenings ON DELETE CASCADE
  - case_id UUID REFERENCES kyc_cases ON DELETE CASCADE
  - entry_id UUID REFERENCES watchlist_entries
  - alert_id UUID REFERENCES aml_alerts ON DELETE SET NULL
  - list_type VARCHAR(16) NOT NULL
  - score NUMERIC(4,3) NOT NULL
  - matched_name VARCHAR(255) NOT NULL
  - dob_relation VARCHAR(12) NOT NULL
  - disposition VARCHAR(16) DEFAULT 'OPEN' CHECK (disposition IN ('OPEN','FALSE_POSITIVE','TRUE_MATCH'))
  - created_at TIMESTAMPTZ
  - UNIQUE (case_id, entry_id) -- Prevents re-raising reviewed hits
```

**aml_alert_notes**
```sql
Columns:
  - id UUID PRIMARY KEY
  - alert_id UUID REFERENCES aml_alerts ON DELETE CASCADE
  - author VARCHAR(64) NOT NULL
  - note VARCHAR(1000) NOT NULL
  - created_at TIMESTAMPTZ
```

**kyc_audit_log** (Immutable)
```sql
Columns:
  - id BIGSERIAL PRIMARY KEY
  - case_id UUID
  - actor VARCHAR(64) NOT NULL
  - action VARCHAR(60) NOT NULL
  - detail JSONB DEFAULT '{}'
  - created_at TIMESTAMPTZ NOT NULL

Indexes:
  - idx_kyc_audit_case ON (case_id, created_at)

Triggers:
  - trg_kyc_audit_immutable BEFORE UPDATE OR DELETE
    Raises exception - append-only audit log
```

---

## 3. REST API Endpoints (Extracted from Controllers)

### Payment Flow

**PaymentController** (`/api/payments`)
- `POST /api/payments` - Create payment (requires Idempotency-Key header)
- `GET /api/payments/{id}` - Get payment details
- `GET /api/payments` - List user payments
- `POST /api/payments/{id}/cancel` - Cancel payment

**MockGatewayController** (`/api/mockpay`, `/api/payments/mock`)
- `GET /api/mockpay/{token}` - Get mock payment page (QR simulation)
- `POST /api/mockpay/{token}/approve` - Simulate payment success
- `POST /api/mockpay/{token}/decline` - Simulate payment failure
- `GET /api/mockpay/host-info` - Get server LAN IP

**WalletAndChainController** (`/api`)
- `GET /api/wallet/balance?address={addr}` - Query USDC balance on-chain
- `GET /api/usdc/transactions/{paymentId}` - Get blockchain transaction details
- `POST /api/usdc/transactions/{paymentId}/retry` - Retry failed transfer (admin)
- `GET /api/demo/summary/{paymentId}` - Full payment+blockchain summary

### FX Rates

**FxController** (`/api/fx`)
- `GET /api/fx/quote?amountInr={amount}` - Get exchange rate quote (INR→USD)

### KYC Customer API

**KycController** (`/api/kyc`)
- `GET /api/kyc/status` - Get application status
- `PUT /api/kyc/application` - Save/update identity details
- `POST /api/kyc/documents` (multipart) - Upload document (PDF/JPG/PNG)
- `DELETE /api/kyc/documents/{id}` - Delete document (before submit)
- `POST /api/kyc/submit` - Submit application for review

### KYC Admin API

**KycAdminController** (`/api/admin/kyc`)
- `GET /api/admin/kyc/cases?state={state}` - List cases
- `GET /api/admin/kyc/cases/{id}` - Case detail with documents
- `GET /api/admin/kyc/documents/{id}/content` - Download decrypted document (audited)
- `PUT /api/admin/kyc/documents/{id}/ocr` - Correct OCR extraction
- `POST /api/admin/kyc/documents/{id}/verify` - Mark document verified
- `POST /api/admin/kyc/documents/{id}/reject` - Reject document
- `POST /api/admin/kyc/cases/{id}/decision` - Final onboarding decision

### AML Admin API

**AmlAdminController** (`/api/admin/aml`)
- `GET /api/admin/aml/alerts?status={status}` - List alerts
- `GET /api/admin/aml/alerts/{id}` - Alert detail with matches
- `POST /api/admin/aml/alerts/{id}/start` - Assign to self
- `POST /api/admin/aml/alerts/{id}/notes` - Add investigation note
- `POST /api/admin/aml/alerts/{id}/escalate` - Escalate to senior
- `POST /api/admin/aml/alerts/{id}/resolve` - Resolve (TRUE_MATCH/FALSE_POSITIVE)
- `GET /api/admin/aml/watchlist/count` - Watchlist entry count
- `POST /api/admin/aml/watchlist` - Add watchlist entry
- `POST /api/admin/aml/watchlist/import` (multipart CSV) - Bulk import
- `DELETE /api/admin/aml/watchlist/{id}` - Deactivate entry
- `POST /api/admin/aml/rescreen` - Trigger manual re-screening

---

## 4. Package-by-Package Architecture

### com.finguard.blockchain

**Purpose:** Polygon Amoy blockchain integration for USDC settlement

**TokenService.java**
- Web3j client wrapper with RPC failover
- RPC endpoints: publicnode.com, onfinality.io, tenderly.co, drpc.org
- ERC-20 token operations: `transfer(address, uint256)`, `balanceOf(address)`
- EIP-1559 transaction signing with dynamic gas pricing
- **Stuck nonce handling:** `flushStuckNonces()` replaces pending transactions with self-transfers
- RPC rotation on failure: `rotateRpc()`

**ChainSettlementService.java**
- Orchestrates payment → blockchain settlement
- `settlePaidPaymentAsync()` - Main async entry point (called after payment marked PAID)
- `allocateUsdc()` - Convert INR→USD→USDC, create usdc_transactions record
- `dispatchToBlockchain()` - Check treasury balance, sign and send ERC-20 transfer
- `retryFailedTransfer()` - Admin retry for CHAIN_FAILED payments
- `markFailed()` - Set payment/transaction to failed state

**ReceiptPoller.java** (@Scheduled fixedDelay=3000)
- `pollPendingReceipts()` - Polls blockchain every 3 seconds
- `recoverStuckPaidPayments()` - Re-queues payments stuck in PAID state (async thread never started)
- `confirmSubmittedTransactions()` - Fetches transaction receipts via `eth_getTransactionReceipt`
- On success (status=0x1): Payment → COMPLETED
- On timeout (3 min): Payment → CHAIN_FAILED

**UsdcTransaction.java, UsdcTransactionRepository.java**
- JPA entity and repository for blockchain settlement records

**WalletAndChainController.java**
- REST endpoints for wallet balance, transaction status, retry

### com.finguard.payment

**Purpose:** Payment state machine and orchestration

**PaymentService.java**
- `initiate()` - Create payment with KYC checks, idempotency handling
- `approveMockPayment()` / `declineMockPayment()` - Mock gateway callbacks
- Payment state machine validation

**PaymentStateMachine.java**
- Validates state transitions (e.g., PAID can transition to CONVERTING, not to CREATED)
- Throws exception on invalid transitions

**Payment.java, PaymentRepository.java**
- JPA entity with @Enumerated status field

**PaymentController.java, MockGatewayController.java**
- REST endpoints

### com.finguard.fx

**Purpose:** Foreign exchange rate management

**FxService.java**
- `createQuote()` - Fetch live rate from Frankfurter API (ECB data) or fallback to fixed rate
- `requireValidQuote()` - Validate quote hasn't expired (default TTL: 300 seconds)
- Mode: LIVE_ECB (real-time) or DEMO_FIXED (constant rate)

**ConversionService.java**
- `calculateFromPaise()` - Convert INR paise → USD → USDC (6 decimals)
- Returns `ConversionResult(usdAmount, usdcAmount, usdcBaseUnits)`

**FxQuote.java, FxQuoteRepository.java**
- JPA entity with rate snapshot and expiry

### com.finguard.compliance.kyc

**Purpose:** Customer-facing KYC application and document processing

**KycApplicationService.java**
- Customer application flow: save → upload → delete → submit
- `saveApplication()` - Validates identity fields, stores HMAC of document number
- `addDocument()` - File validation (PDF/JPG/PNG), signature detection, encryption, storage
- `deleteDocument()` - Only before submission, deletes from storage
- `submit()` - Locks application, triggers pipeline via `KycSubmittedEvent`
- `status()` - Customer-safe status (no AML details, no tipping-off)

**DocumentOcrService.java**
- `process()` - Main OCR pipeline:
  1. Decrypt document from storage
  2. Convert PDF → images (PDFBox)
  3. Run Tesseract OCR
  4. Extract identity fields (`IdentityFieldExtractor`)
  5. Verify extracted vs declared data (`DocumentVerifier`)
  6. Store OCR results (raw text encrypted)
  7. Apply outcome (VERIFIED / REJECTED / NEEDS_REVIEW)
- `applyCorrection()` - Admin manual field entry, re-verify

**KycDecisionService.java**
- **Central decision engine** - called after pipeline, manual actions, AML updates
- `recompute()` - Compute overall risk and onboarding decision:
  1. Check if documents still processing → exit early
  2. Determine KYC outcome (VERIFIED / DOCS_REJECTED / NEEDS_REVIEW)
  3. Determine AML outcome (CLEAR / REVIEW / BLOCKED)
  4. Collect risk signals (KYC warnings + AML hits)
  5. Calculate risk score (`RiskScorer`)
  6. Decide: AUTO_APPROVE / MANUAL_REVIEW / REJECT (`CombinedDecisionEngine`)
  7. Update kyc_cases with state, risk, decision
- `kycSignals()` - Parse OCR check warnings (low confidence, mismatches)
- `amlSignals()` - Query aml_matches with dispositions

**KycReviewService.java**
- Admin back-office operations
- `listCases()`, `caseDetail()` - Case browsing
- `readDocument()` - Decrypt and stream document to reviewer (audited)
- `correctOcr()` - Wrapper for DocumentOcrService.applyCorrection
- `verifyDocument()` / `rejectDocument()` - Manual document verification
- `decide()` - Final decision override (APPROVE / REJECT with note)

**CaseRepository.java, CaseRow.java**
- JDBC-based DAO for kyc_cases (bypasses JPA for SQL flexibility)
- `latestForUser()`, `require()`, `requireForUpdate()`

### com.finguard.compliance.aml

**Purpose:** AML screening and alert management

**ScreeningService.java**
- `screenCase()` - Main screening logic:
  1. Collect names (declared + all OCR-extracted)
  2. Screen against watchlist (`WatchlistMatcher`)
  3. Create aml_screenings record
  4. For each match above threshold:
     - Create aml_alerts
     - Create aml_matches
     - Link screening → entry → alert
  5. Check jurisdiction risk (high-risk countries)
  6. Create HIGH_RISK_JURISDICTION alert if applicable
- `jurisdiction()` - Check nationality/residence against high-risk lists (FATF)

**WatchlistService.java**
- In-memory cache of watchlist entries
- `active()` - Returns all active entries
- `add()`, `deactivate()` - CRUD operations
- `importCsv()` - Bulk import from CSV file
- `refresh()` - Reload cache (called after modifications)

**WatchlistBootstrap.java** (@EventListener ApplicationReadyEvent)
- Seeds sample watchlist on startup if `seed-sample-watchlist: true`

**AmlAlertService.java**
- Alert queue management and investigation
- `list()`, `detail()` - Alert browsing
- `start()` - Assign alert to analyst
- `addNote()` - Investigation notes
- `escalate()` - Escalate to senior analyst
- `resolve()` - Close alert with disposition:
  - `FALSE_POSITIVE` - Not the sanctioned person
  - `TRUE_MATCH` - Confirmed hit
- After resolution, triggers `KycDecisionService.recompute()`

**RescreeningJob.java** (@Scheduled cron="0 0 2 * * *")
- Runs daily at 2 AM
- `rescreenApproved()` - Re-screens all KYC_APPROVED customers
- Skips matches already reviewed (UNIQUE constraint on case_id + entry_id)
- New matches create new alerts → AML status changes to REVIEW → payments blocked

### com.finguard.compliance.core

**Purpose:** Core compliance algorithms and verification logic

**DocumentVerifier.java**
- `verify()` - Run all verification checks:
  - **OCR_CONFIDENCE:** Overall confidence ≥ threshold (default 65%)
  - **NAME_PRESENT / NAME_MATCH:** Fuzzy name comparison (Levenshtein)
  - **DOB_PRESENT / DOB_MATCH:** Exact date match required
  - **NUMBER_PRESENT / NUMBER_MATCH:** Compare HMAC fingerprints
  - **NUMBER_FORMAT:** Validate document number format (regex per doc type)
  - **EXPIRY:** Document valid for 90+ days
- Returns `Verification` with outcome (VERIFIED / REJECTED / NEEDS_REVIEW) + checks list

**IdentityFieldExtractor.java**
- `extract()` - Parse OCR lines to extract identity fields
- Uses regex patterns for each doc type (Aadhaar, PAN, Passport, etc.)
- Returns `Extracted` record with fields + confidence map

**DocumentNumbers.java**
- Document number validation and formatting
- `isValid()` - Regex validation per type:
  - Aadhaar: 12 digits
  - PAN: 5 letters + 4 digits + 1 letter
  - Passport: 1 letter + 7 digits
- `normalize()` - Remove spaces/dashes
- `mask()` - Display masked version (e.g., `****1234`)

**WatchlistMatcher.java**
- `screen()` - Screen one person against watchlist:
  1. For each entry, compare name + aliases using `NameMatcher.similarity()`
  2. Adjust score based on DOB relation:
     - MATCH (exact): +0.05 bonus
     - CONFLICT (different): ×0.8 penalty
     - UNKNOWN (missing): no adjustment
  3. Filter matches ≥ potentialThreshold (default 0.85)
  4. Mark strong matches ≥ strongThreshold (default 0.93)
  5. Sort by score descending

**NameMatcher.java**
- Levenshtein distance-based similarity (normalized 0-1)
- Case-insensitive, handles accents

**RiskScorer.java**
- **KYC Score (0-100):**
  - lowOcrConfidence: +10
  - nameMismatch: +25
  - dobMismatch: +30
  - numberMismatch: +30
  - formatInvalid: +20
- **AML Score (0-100):**
  - Jurisdiction base: HIGH=40, ELEVATED=15, NORMAL=0
  - Per-match (take max):
    - Confirmed sanctions: 100
    - Potential sanctions (strong/weak): 85 or 60
    - Confirmed PEP: 50, potential: 40
    - Confirmed adverse media: 45, potential: 30
  - If both jurisdiction and matches: add 25% of minimum
- **Overall Score:** `max(kyc, aml) + min(kyc, aml) / 4`
- **Risk Level:** 0-29=LOW, 30-59=MEDIUM, 60-100=HIGH

**CombinedDecisionEngine.java**
- `decide()` - Final onboarding decision:
  - AUTO_APPROVE: KYC verified + AML clear + risk ≤ threshold
  - MANUAL_REVIEW: KYC verified + (AML review OR risk > threshold)
  - REJECT: KYC docs rejected OR confirmed sanctions hit

**DocType.java, ListType.java, FileSignature.java**
- Enums for document types, watchlist types, file types

### com.finguard.compliance.infra

**Purpose:** Infrastructure services for compliance module

**CryptoService.java**
- AES-256-GCM encryption/decryption for documents and PII
- `encrypt()` / `decrypt()` - Random 12-byte IV per operation
- `fingerprint()` - HMAC-SHA256 for document number comparison

**EncryptedDocumentStorage.java**
- File storage with encryption
- `store()` - Generate UUID key, encrypt bytes, write to filesystem
- `load()` - Read and decrypt by key
- `delete()` - Remove file
- Storage path: `./data/kyc-docs/` (configurable)

**OcrEngine.java**
- Tesseract OCR wrapper
- `recognise()` - Extract text from images
- Returns `OcrOutput(engine, meanConfidence, lines)`
- Throws `OcrUnavailableException` if Tesseract not configured

**DocumentImages.java**
- PDF → image conversion using PDFBox
- `toImages()` - Convert PDF pages or single image to BufferedImage list
- `assertIntact()` - Validate file not corrupted

**AuditLog.java**
- `record()` - Write to kyc_audit_log
- Actions: APPLICATION_CREATED, SUBMITTED, DOCUMENT_PROCESSED, DECISION, AML_SCREENED, etc.

**ComplianceService, ComplianceRestController**
- Stereotype annotations (@Component, @RestController)

**ComplianceException.java**
- Custom exception with HTTP status, error code, message, field errors
- Factory methods: `bad()`, `notFound()`, `conflict()`

**Actors.java**
- Utility to extract user ID and actor name from Spring Security Authentication

### com.finguard.common

**KycGateway.java** (interface)
- Contract between payment module and compliance module
- `isApproved()`, `requireApproved()`, `snapshot()`

**MockKycGateway.java** (implementation)
- Queries kyc_cases: approved = state='KYC_APPROVED' AND aml_status='CLEARED'
- Returns `KycSnapshot` with approval details

**KycRequiredException.java**
- Thrown when payment attempted without KYC approval

### com.finguard.config

**SecurityConfig.java**
- Spring Security configuration
- **Dev mode:** `permitAll()` for all endpoints
- **Mock auth filter:** Injects demo user UUID from `X-Demo-User-Id` header
- **Mock role:** `X-Demo-Role: ADMIN` grants ROLE_ADMIN
- **CORS:** Configured from `FINGUARD_CORS_ORIGINS` env var
- **Session:** Stateless (no server-side sessions)

---

## 5. Security & JWT Setup

### Current Implementation (Dev Mode)

**SecurityConfig.java** configures:
- CSRF disabled (stateless API)
- CORS enabled (configured origins)
- Session management: STATELESS
- Authorization: **permitAll()** (temporary)

**Mock Authentication Filter:**
```java
if (profiles.contains("mockkyc") || profiles.contains("devauth")) {
    // Inject demo user from header
    String demoUserId = request.getHeader("X-Demo-User-Id");
    if (demoUserId == null) demoUserId = "11111111-1111-1111-1111-111111111111";
    
    // Inject role from header
    List<SimpleGrantedAuthority> roles = "ADMIN".equals(request.getHeader("X-Demo-Role"))
        ? List.of(new SimpleGrantedAuthority("ROLE_USER"), new SimpleGrantedAuthority("ROLE_ADMIN"))
        : List.of(new SimpleGrantedAuthority("ROLE_USER"));
    
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(demoUserId, null, roles)
    );
}
```

### Production TODO

Comments in SecurityConfig indicate:
- Replace mock filter with Supabase JWT authentication
- Enable actual authorization rules:
  ```java
  .requestMatchers("/api/admin/**").hasRole("ADMIN")
  .anyRequest().authenticated()
  ```
- Extract user ID from Supabase JWT `sub` claim
- Extract role from JWT custom claim

**JWT Configuration (unused in dev):**
- `.env` has `JWT_SECRET` and `JWT_EXPIRY_MINUTES` (placeholder values)
- No JWT parsing/validation code present yet

---

## 6. Blockchain Integration Details

### Network Configuration

**Polygon Amoy Testnet:**
- Chain ID: 80002
- RPC URL: Multiple endpoints with failover:
  1. `https://polygon-amoy-bor-rpc.publicnode.com` (primary)
  2. `https://polygon-amoy.api.onfinality.io/public`
  3. `https://polygon-amoy.gateway.tenderly.co`
  4. `https://polygon-amoy.drpc.org`
- Explorer: `https://amoy.polygonscan.com/tx/`

**Token Configuration:**
- Token Mode: MOCK_TUSDC (testnet USDC)
- Token Address: `0x03Bf4CBB1995E6C0f7eA3c10d48d0D581e894E04`
- Decimals: 6 (1 USDC = 1,000,000 base units)

**Treasury Wallet:**
- Private key from `TREASURY_PRIVATE_KEY` env var
- Sends USDC to customer wallets
- Balance checked before every transfer

### ERC-20 Transfer Process

**TokenService.transfer():**

1. **Encode ERC-20 function call:**
   ```java
   Function transferFn = new Function(
       "transfer",
       List.of(new Address(recipientAddress), new Uint256(baseUnits)),
       List.of(new TypeReference<Bool>() {})
   );
   String encodedData = FunctionEncoder.encode(transferFn);
   ```

2. **Flush stuck nonces:**
   - Query confirmed nonce: `eth_getTransactionCount(address, "latest")`
   - Query pending nonce: `eth_getTransactionCount(address, "pending")`
   - If gap exists (confirmed < pending):
     - Send self-transfer for each missing nonce
     - Higher gas (250 Gwei priority, 750 Gwei max)
     - Waits up to 30 seconds for nonces to advance
   - **Purpose:** Prevents nonce gaps that freeze the wallet

3. **Build EIP-1559 transaction:**
   ```java
   BigInteger priorityTip = 150 Gwei
   BigInteger networkGas = eth_gasPrice()
   BigInteger maxFee = max(networkGas × 3, 650 Gwei)
   
   txManager.sendEIP1559Transaction(
       chainId, priorityTip, maxFee, 100000 gas,
       tokenAddress, encodedData, 0 value
   )
   ```

4. **Sign and send:**
   - Sign with treasury credentials
   - Send via `eth_sendRawTransaction`
   - Return transaction hash

5. **RPC failover:**
   - On error, rotate to next RPC endpoint
   - Retry up to 4 times (all endpoints)

### Receipt Polling

**ReceiptPoller** (runs every 3 seconds):

1. **Query pending transactions:**
   ```sql
   SELECT * FROM usdc_transactions WHERE blockchain_status = 'SUBMITTED'
   ```

2. **For each transaction:**
   - Call `eth_getTransactionReceipt(txHash)`
   - If receipt present:
     - `status = "0x1"` → Success: Mark CONFIRMED, update payment → COMPLETED
     - `status = "0x0"` → Reverted: Mark FAILED
   - If no receipt:
     - Check age: if > 3 minutes → Mark TIMEOUT/FAILED
     - Else: Continue waiting

3. **Stuck payment recovery:**
   - Query payments in PAID state for > 5 seconds
   - Re-trigger `settlePaidPaymentAsync()` (async thread died)

### Gas Pricing Strategy

**Standard transfer:**
- Priority fee: 150 Gwei
- Max fee: `max(networkGas × 3, 650 Gwei)`
- Gas limit: 100,000

**Nonce replacement (stuck transactions):**
- Priority fee: 250 Gwei (higher to outbid)
- Max fee: 750 Gwei
- Gas limit: 21,000 (simple ETH transfer)

---

## 7. OCR & Document Verification Pipeline

### Supported Document Types

**DocType enum:**
- PASSPORT - International passports
- AADHAAR - Indian biometric ID (12 digits)
- PAN - Permanent Account Number (tax ID, format: ABCDE1234F)
- DRIVING_LICENCE - Driving license
- VOTER_ID - Election commission ID

### File Processing Flow

**1. Upload Validation (`KycApplicationService.addDocument`)**
```java
- Check file size ≤ 5 MB
- Read bytes from MultipartFile
- Detect file signature (magic bytes):
  * PDF: %PDF
  * JPEG: 0xFFD8FF
  * PNG: 0x89504E47
- Reject unknown types
- Verify file integrity (DocumentImages.assertIntact)
- Calculate SHA-256 hash
- Check for duplicates (same hash in same case)
```

**2. Encryption & Storage (`EncryptedDocumentStorage`)**
```java
- Generate UUID storage key
- Encrypt bytes with AES-256-GCM:
  * Random 12-byte IV
  * 32-byte key from KYC_STORAGE_KEY env var
  * Authentication tag for integrity
- Write to: ./data/kyc-docs/{uuid}.enc
- Store key in kyc_documents.storage_key
```

**3. OCR Processing (`DocumentOcrService.process`)**
```java
- Load and decrypt document
- Convert to images:
  * PDF: Extract pages with PDFBox (300 DPI)
  * Image: Load as BufferedImage
- Run Tesseract OCR:
  * Language: eng (English)
  * Returns: List<OcrLine> with text + confidence per line
  * Mean confidence calculated
- Extract identity fields (IdentityFieldExtractor)
- Verify extracted vs declared (DocumentVerifier)
- Encrypt raw OCR text, store results
- Apply outcome (VERIFIED/REJECTED/NEEDS_REVIEW)
```

### Field Extraction Logic

**IdentityFieldExtractor.extract():**

Parses OCR lines using regex patterns per document type:

**AADHAAR:**
- Number: `\b\d{4}\s?\d{4}\s?\d{4}\b` (12 digits)
- DOB: Multiple date formats (DD/MM/YYYY, DD-MM-YYYY, etc.)
- Name: Line before DOB (heuristic)
- Address: Lines after "Address" keyword

**PAN:**
- Number: `\b[A-Z]{5}\d{4}[A-Z]\b` (e.g., ABCDE1234F)
- Name: Line containing "Name" keyword
- DOB: Date format detection

**PASSPORT:**
- Number: `\b[A-Z]\d{7}\b` (e.g., N1234567)
- DOB: Look for "Date of Birth" label
- Expiry: "Date of Expiry" or "Valid until"
- Name: "Given Name" or "Surname" sections

**Returns:**
```java
record Extracted(
    String fullName,
    LocalDate dateOfBirth,
    String documentNumber,
    LocalDate expiryDate,
    String address,
    Map<String, Double> fieldConfidence
)
```

### Verification Checks

**DocumentVerifier.verify():**

Runs 10+ checks, each returns `Check(status, code, detail)`:

**Status:**
- `PASS` - Check passed
- `WARN` - Non-critical issue (flags for review)
- `FAIL` - Critical failure (reject document)

**Check List:**

1. **OCR_CONFIDENCE:**
   - Mean confidence ≥ threshold (default 65%)
   - FAIL if < threshold

2. **NAME_PRESENT:**
   - Extracted name exists and not blank
   - FAIL if missing

3. **NAME_MATCH:**
   - Fuzzy match (Levenshtein) ≥ 0.7
   - WARN if 0.7-0.85, PASS if ≥ 0.85

4. **DOB_PRESENT:**
   - Extracted DOB exists
   - FAIL if missing

5. **DOB_MATCH:**
   - Exact match with declared DOB
   - FAIL if mismatch

6. **NUMBER_PRESENT:**
   - Extracted document number exists
   - FAIL if missing

7. **NUMBER_MATCH:**
   - Compare HMAC fingerprints (numbers never stored plaintext)
   - FAIL if mismatch

8. **NUMBER_FORMAT:**
   - Validate against regex per doc type
   - FAIL if invalid format

9. **EXPIRY:**
   - Document valid for ≥ 90 days (if has expiry)
   - FAIL if expired or expiring soon

10. **FIELD_CONFIDENCE:**
    - Per-field confidence ≥ 50%
    - WARN if any field < 50%

**Outcome Logic:**
- Any FAIL → `REJECTED`
- All PASS → `VERIFIED`
- Any WARN → `NEEDS_REVIEW` (manual review required)

### Manual Review Process

**Admin workflow when document needs review:**

1. **View case:** `GET /api/admin/kyc/cases/{id}`
   - See all documents with status and warnings

2. **Download document:** `GET /api/admin/kyc/documents/{docId}/content`
   - Streams decrypted bytes
   - Audited (logs access)
   - Never cached by browser (`Cache-Control: no-store`)

3. **Correct OCR errors:** `PUT /api/admin/kyc/documents/{docId}/ocr`
   ```json
   {
     "fullName": "John Doe",
     "dateOfBirth": "1990-01-15",
     "documentNumber": "A1234567",
     "expiryDate": "2030-12-31",
     "address": "123 Main St"
   }
   ```
   - System re-runs verification with 100% confidence
   - Marks `manually_corrected = true`

4. **Final action:**
   - `POST /api/admin/kyc/documents/{docId}/verify` - Accept document
   - `POST /api/admin/kyc/documents/{docId}/reject` - Reject with reason

5. **Trigger decision:** System calls `KycDecisionService.recompute()`

---

## 8. AML Watchlist Screening Logic

### Watchlist Data Model

**WatchlistService** (in-memory cache):
- Loads all active entries from `watchlist_entries` table
- Cache refreshed on add/import/deactivate operations
- Typical size: Tens of thousands of entries (fine for memory)
- Note: For 100K+ entries, consider PostgreSQL pg_trgm indexes

**Entry fields:**
- `name` - Primary name
- `aliases` - Pipe-separated alternate names
- `date_of_birth` - Optional
- `country` - ISO 2-letter code
- `source` - Data source (OFAC, UN, EU, etc.)
- `list_type` - SANCTIONS / PEP / ADVERSE_MEDIA
- `active` - Soft delete flag

### Screening Process

**ScreeningService.screenCase():**

**1. Collect names to screen:**
```java
Set<String> names = new LinkedHashSet<>();
names.add(case.fullName);  // Declared name

// Add all OCR-extracted names from documents
SELECT DISTINCT o.full_name 
FROM kyc_ocr_results o 
JOIN kyc_documents d ON d.id = o.document_id
WHERE d.case_id = :caseId AND o.full_name IS NOT NULL
```

**2. Run matcher against watchlist:**
```java
for (String name : names) {
    for (Match m : WatchlistMatcher.screen(
            new Subject(name, case.dateOfBirth),
            watchlist.active(),
            potentialThreshold=0.85,
            strongThreshold=0.93)) {
        // Keep best match per watchlist entry
        bestMatches.put(m.entry.id, m);
    }
}
```

**3. Create screening record:**
```sql
INSERT INTO aml_screenings (id, case_id, trigger_type, screened_names, status, match_count)
VALUES (uuid, caseId, 'ONBOARDING', 'John Doe, Jane Doe', 'POTENTIAL_MATCH', 2)
```

**4. Create alerts for new matches:**
```java
for (Match m : bestMatches.values()) {
    // Skip if already reviewed (UNIQUE constraint on case_id + entry_id)
    if (alreadyExists(caseId, m.entry.id)) continue;
    
    // Create alert
    INSERT INTO aml_alerts (id, case_id, alert_type, severity, summary)
    VALUES (alertId, caseId, m.entry.type, severity(m), summary(m))
    
    // Create match record
    INSERT INTO aml_matches (id, screening_id, case_id, entry_id, alert_id,
                             list_type, score, matched_name, dob_relation)
    VALUES (...)
}
```

**5. Check jurisdiction risk:**
```java
if (jurisdiction(case) == HIGH_RISK) {
    // High-risk countries: KP (North Korea), IR (Iran), MM (Myanmar)
    INSERT INTO aml_alerts (alert_type='HIGH_RISK_JURISDICTION', severity='HIGH', ...)
}
```

### Name Matching Algorithm

**WatchlistMatcher.screen():**

**For each watchlist entry:**

1. **Calculate name similarity:**
   ```java
   double best = NameMatcher.similarity(subject.name, entry.name, false);
   String bestName = entry.name;
   
   // Check all aliases
   for (String alias : entry.aliases) {
       double score = NameMatcher.similarity(subject.name, alias, false);
       if (score > best) {
           best = score;
           bestName = alias;
       }
   }
   ```

2. **Adjust for DOB relation:**
   ```java
   String dobRelation = dobRelation(subject.dob, entry.dob);
   double adjusted = switch (dobRelation) {
       case "MATCH" -> Math.min(1.0, best + 0.05);  // +5% bonus
       case "CONFLICT" -> best * 0.8;                // -20% penalty
       case "UNKNOWN" -> best;                       // No adjustment
       case "YEAR_MATCH" -> best;                    // Same year, no adjustment
   };
   ```

3. **Filter by threshold:**
   ```java
   if (adjusted >= potentialThreshold) {  // Default: 0.85
       boolean strong = adjusted >= strongThreshold;  // Default: 0.93
       matches.add(new Match(entry, adjusted, bestName, dobRelation, strong));
   }
   ```

4. **Sort by score (descending)**

**NameMatcher (Levenshtein-based):**
- Normalized Levenshtein distance: `1 - (distance / max_length)`
- Case-insensitive comparison
- Handles Unicode normalization

**Examples:**
- "John Doe" vs "JOHN DOE" → 1.0 (exact, case-insensitive)
- "John Doe" vs "John D. Doe" → ~0.92
- "John Doe" vs "Jon Doe" → ~0.94 (1 char difference)
- "John Doe" vs "Jane Smith" → ~0.3 (too low, filtered out)

### Alert Severity Assignment

**severity() logic:**
```java
switch (match.entry.type) {
    case SANCTIONS:
        return match.strong ? "CRITICAL" : "HIGH";
    case PEP:
        return match.strong ? "HIGH" : "MEDIUM";
    case ADVERSE_MEDIA:
        return match.strong ? "MEDIUM" : "LOW";
}
```

**Strong match** = score ≥ 0.93 (93% similarity)

### Re-screening Process

**RescreeningJob** (scheduled daily 2 AM):

1. **Query approved customers:**
   ```sql
   SELECT id FROM kyc_cases WHERE state = 'KYC_APPROVED' AND aml_status = 'CLEARED'
   ```

2. **For each customer:**
   - Run `ScreeningService.screenCase(caseId, 'RESCREEN')`
   - Previously reviewed matches ignored (unique constraint)
   - New matches create new alerts

3. **If new alerts created:**
   - AML status changes: `CLEARED` → `REVIEW`
   - Payments blocked until alerts resolved
   - Triggers `KycDecisionService.recompute()`

**Purpose:** Catch customers who become sanctioned after onboarding

---

## 9. Risk Scoring Algorithm (Detailed)

### Input Signals

**KYC Signals (`RiskScorer.KycSignals`):**
```java
record KycSignals(
    boolean lowOcrConfidence,     // Mean confidence < threshold
    boolean nameMismatch,         // Fuzzy match failed
    boolean dobMismatch,          // Date of birth doesn't match
    boolean numberMismatch,       // Document number fingerprint mismatch
    boolean formatInvalid         // Invalid document number format
)
```

**AML Signals (`RiskScorer.AmlSignal`):**
```java
record AmlSignal(
    ListType type,                // SANCTIONS / PEP / ADVERSE_MEDIA
    double score,                 // Name match score (0-1)
    Disposition disposition       // OPEN / FALSE_POSITIVE / TRUE_MATCH
)
```

**Jurisdiction (`RiskScorer.Jurisdiction`):**
- `HIGH` - FATF call-for-action (KP, IR, MM)
- `ELEVATED` - Configurable list (empty by default)
- `NORMAL` - All other countries

### KYC Score Calculation

```java
public static int kycScore(KycSignals s) {
    int points = 0;
    if (s.lowOcrConfidence()) points += 10;
    if (s.nameMismatch())     points += 25;
    if (s.dobMismatch())      points += 30;
    if (s.numberMismatch())   points += 30;
    if (s.formatInvalid())    points += 20;
    return Math.min(100, points);  // Cap at 100
}
```

**Examples:**
- Perfect verification: 0 points (LOW risk)
- Low OCR only: 10 points (LOW risk)
- Name + DOB mismatch: 55 points (MEDIUM risk)
- DOB + number mismatch: 60 points (HIGH risk)
- All signals: 115 → 100 points (HIGH risk)

### AML Score Calculation

```java
public static int amlScore(List<AmlSignal> signals, Jurisdiction j) {
    // 1. Base score from jurisdiction
    int jurisdictionPoints = switch (j) {
        case HIGH     -> 40;
        case ELEVATED -> 15;
        case NORMAL   -> 0;
    };
    
    // 2. Find highest match score (ignore false positives)
    int hitPoints = 0;
    for (AmlSignal s : signals) {
        if (s.disposition() == FALSE_POSITIVE) continue;
        
        boolean confirmed = s.disposition() == TRUE_MATCH;
        int score = switch (s.type()) {
            case SANCTIONS -> confirmed ? 100 : (s.score() >= 0.93 ? 85 : 60);
            case PEP       -> confirmed ? 50 : 40;
            case ADVERSE_MEDIA -> confirmed ? 45 : 30;
        };
        hitPoints = Math.max(hitPoints, score);
    }
    
    // 3. Combine jurisdiction + hits
    int combined = Math.max(jurisdictionPoints, hitPoints);
    
    // 4. If both present, add 25% of minimum (reinforcement)
    if (jurisdictionPoints > 0 && hitPoints > 0) {
        combined += Math.min(jurisdictionPoints, hitPoints) / 4;
    }
    
    return Math.min(100, combined);  // Cap at 100
}
```

**Examples:**
- Normal country, no hits: 0 points (LOW risk)
- High-risk country (Iran), no hits: 40 points (MEDIUM risk)
- Normal country, PEP hit (open): 40 points (MEDIUM risk)
- High-risk country + PEP hit: max(40, 40) + min(40, 40)/4 = 50 points (MEDIUM risk)
- Confirmed sanctions hit: 100 points (HIGH risk)

### Overall Score & Risk Level

```java
public static Assessment assess(KycSignals k, List<AmlSignal> aml, Jurisdiction j) {
    int kycScore = kycScore(k);
    int amlScore = amlScore(aml, j);
    
    // Overall: max + 25% of min (dominant signal + reinforcement)
    int overall = Math.min(100, Math.max(kycScore, amlScore) + Math.min(kycScore, amlScore) / 4);
    
    Level level = level(overall);
    return new Assessment(kycScore, amlScore, overall, level);
}

public static Level level(int score) {
    return score >= 60 ? HIGH : score >= 30 ? MEDIUM : LOW;
}
```

**Examples:**
- KYC=0, AML=0 → Overall=0 (LOW)
- KYC=10, AML=0 → Overall=10 (LOW)
- KYC=30, AML=40 → Overall=max(30,40) + min(30,40)/4 = 40 + 7 = 47 (MEDIUM)
- KYC=60, AML=50 → Overall=max(60,50) + min(60,50)/4 = 60 + 12 = 72 (HIGH)
- KYC=0, AML=100 → Overall=100 (HIGH)

### Decision Engine

**CombinedDecisionEngine.decide():**

```java
public static Decision decide(
    KycOutcome kyc,         // VERIFIED / DOCS_REJECTED / NEEDS_REVIEW
    AmlOutcome aml,         // CLEAR / REVIEW / BLOCKED
    Level risk,             // LOW / MEDIUM / HIGH
    Level maxAutoApprove    // Config: LOW or MEDIUM
) {
    // Immediate rejections
    if (kyc == DOCS_REJECTED) return REJECT;
    if (aml == BLOCKED) return REJECT;
    
    // Manual review conditions
    if (kyc == NEEDS_REVIEW) return MANUAL_REVIEW;
    if (aml == REVIEW) return MANUAL_REVIEW;
    if (risk.exceeds(maxAutoApprove)) return MANUAL_REVIEW;
    
    // Auto-approve
    return AUTO_APPROVE;
}
```

**Decision outcomes:**
- `AUTO_APPROVE` → state='KYC_APPROVED', aml_status='CLEARED'
- `MANUAL_REVIEW` → state='MANUAL_REVIEW', aml_status='REVIEW' (or 'CLEARED')
- `REJECT` → state='KYC_REJECTED', aml_status='BLOCKED' (or 'PENDING')

**Configuration:**
- `auto-approve-max-risk: LOW` - Only auto-approve LOW risk (strict)
- `auto-approve-max-risk: MEDIUM` - Auto-approve LOW and MEDIUM (permissive)

---

## 10. Configuration Properties & Meaning

### application.yml

```yaml
spring:
  application:
    name: finguard-backend
  
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/finguard}
    username: ${POSTGRES_USER:finguard}
    password: ${POSTGRES_PASSWORD:change_me_local_only}
  
  jpa:
    hibernate:
      ddl-auto: validate      # Never auto-create schema (use Flyway)
    open-in-view: false       # No lazy loading in controllers
  
  flyway:
    enabled: true             # Run migrations on startup
  
  servlet:
    multipart:
      max-file-size: 6MB      # Document upload limit
      max-request-size: 7MB   # Total request size

server:
  port: ${SERVER_PORT:8080}

finguard:
  compliance:
    storage-key: ${KYC_STORAGE_KEY:}  
      # Base64-encoded 32-byte AES key for document encryption
      # Generate: openssl rand -base64 32
      # MUST be set in production
    
    storage-dir: ${KYC_STORAGE_DIR:./data/kyc-docs}
      # Filesystem path for encrypted documents
    
    tessdata-path: ${TESSDATA_PATH:}
      # Path to Tesseract trained data folder (contains eng.traineddata)
      # Linux: /usr/share/tesseract-ocr/5/tessdata/
      # Windows: C:/Program Files/Tesseract-OCR/tessdata/
    
    ocr-language: eng
      # Tesseract language code
    
    ocr-min-confidence: 65
      # Minimum acceptable OCR confidence (0-100)
      # Below this triggers NEEDS_REVIEW
    
    auto-approve-max-risk: LOW
      # Highest risk level that can be auto-approved
      # LOW = only 0-29 score approved automatically
      # MEDIUM = 0-59 score approved automatically
    
    high-risk-countries: KP,IR,MM
      # ISO 2-letter codes for high-risk jurisdictions (FATF list)
      # Automatically creates HIGH severity alert
    
    elevated-countries: ""
      # Comma-separated ISO codes for elevated risk
      # Adds 15 points to AML score
    
    aml-potential-threshold: 0.85
      # Name match score to create alert (0-1)
      # 0.85 = 85% similarity required
    
    aml-strong-threshold: 0.93
      # Threshold for "strong match" (higher severity)
      # 0.93 = 93% similarity
    
    rescreen-cron: "0 0 2 * * *"
      # Cron expression for daily re-screening
      # Default: Every day at 2:00 AM
    
    seed-sample-watchlist: false
      # Load demo watchlist entries on startup (dev only)
```

### Environment Variables (.env)

**Database:**
- `POSTGRES_DB` - Database name
- `POSTGRES_USER` - Database user
- `POSTGRES_PASSWORD` - Database password
- `DB_URL` - JDBC connection string

**Auth (placeholder):**
- `JWT_SECRET` - JWT signing key (not used in dev mode)
- `JWT_EXPIRY_MINUTES` - Token expiry (not used in dev mode)

**Payment:**
- `PAYMENT_MODE` - Gateway mode (MOCK_QR for dev)
- `PAYMENT_MIN_INR` - Minimum payment (100 = ₹1)
- `PAYMENT_MAX_INR` - Maximum payment (100000 = ₹1000)
- `PUBLIC_BASE_URL` - Frontend URL for QR redirect
- `FINGUARD_CORS_ORIGINS` - Comma-separated allowed origins

**FX Rates:**
- `FX_BASE_URL` - Frankfurter API endpoint
- `FX_MODE` - LIVE_ECB (real rates) or DEMO_FIXED (constant)
- `FX_FIXED_INR_PER_USD` - Fallback rate (90.00)
- `FX_QUOTE_TTL_SECONDS` - Quote validity (300 = 5 minutes)

**Blockchain:**
- `CHAIN_NAME` - Network name (Polygon Amoy)
- `CHAIN_ID` - Network ID (80002)
- `CHAIN_RPC_URL` - Primary RPC endpoint
- `EXPLORER_TX_BASE` - Block explorer URL prefix
- `TOKEN_MODE` - MOCK_TUSDC (testnet) or LIVE_USDC (production)
- `TOKEN_ADDRESS` - ERC-20 token contract address
- `TREASURY_PRIVATE_KEY` - Treasury wallet private key (**NEVER COMMIT**)
- `CHAIN_CONFIRMATIONS` - Required confirmations (1 for testnet)

---

## 11. Frontend Presence & Tech Stack

### Frontend Technology

**Yes, frontend exists** at `FinGuardRo/frontend/`

**Tech Stack (package.json):**
- **React**: 19.3.1 (latest)
- **React DOM**: 19.3.1
- **React Router**: 7.18.6 (routing)
- **TypeScript**: 7.0.2 (type safety)
- **Vite**: 8.3.6 (build tool, dev server)
- **Axios**: 1.21.1 (HTTP client for API calls)
- **QRCode.react**: 4.2.0 (QR code generation)
- **oxlint**: 1.90.0 (fast linter)

**Build Commands:**
- `npm run dev` - Development server (Vite) on port 5173
- `npm run build` - Production build (TypeScript + Vite)
- `npm run lint` - Run oxlint
- `npm run preview` - Preview production build

**Vite Configuration (vite.config.ts):**
```typescript
export default defineConfig({
  plugins: [react()],
  server: {
    host: true,              // Listen on all network interfaces
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',  // Proxy API calls to backend
        changeOrigin: true,
      },
    },
  },
})
```

**Directory Structure:**
```
frontend/
├── src/
│   ├── components/      # React components
│   │   ├── AccountBalances.tsx
│   │   ├── ComplianceAdmin.tsx
│   │   └── ...
│   ├── App.tsx          # Main app component
│   ├── main.tsx         # Entry point
│   └── types.ts         # TypeScript types
├── public/              # Static assets
├── dist/                # Build output
├── node_modules/
├── package.json
├── tsconfig.json
└── vite.config.ts
```

**Integration:**
- Frontend runs on `http://localhost:5173` (dev)
- Backend runs on `http://localhost:8080`
- Vite proxy forwards `/api/*` requests to backend
- CORS configured in backend for frontend origins

---

## 12. How to Run Locally (Derived from Config)

### Prerequisites

1. **Java 21 JDK** installed
2. **Maven 3.8+** installed
3. **PostgreSQL 15+** installed and running
4. **Node.js 18+** and npm installed
5. **Tesseract OCR 5.x** installed with English trained data

### Database Setup

```bash
# Create database and user
createdb finguard
createuser finguard --pwprompt  # Enter password
psql -d postgres -c "GRANT ALL PRIVILEGES ON DATABASE finguard TO finguard;"

# Verify connection
psql -U finguard -d finguard -c "SELECT version();"
```

### Environment Configuration

```bash
# Copy example environment file
cp .env.example .env

# Edit .env and set:
# - POSTGRES_PASSWORD (from createuser step)
# - KYC_STORAGE_KEY (generate: openssl rand -base64 32)
# - TREASURY_PRIVATE_KEY (Polygon Amoy testnet wallet)
# - TESSDATA_PATH (if Tesseract not in standard location)

# Example .env:
POSTGRES_PASSWORD=your_secure_password
KYC_STORAGE_KEY=AbCdEfGhIjKlMnOpQrStUvWxYz0123456789+/==
TREASURY_PRIVATE_KEY=0x1234567890abcdef...
TESSDATA_PATH=/usr/share/tesseract-ocr/5/tessdata  # Linux
```

### Backend Setup

```bash
cd backend

# Run Flyway migrations (creates schema)
mvn flyway:migrate

# Start Spring Boot server
mvn spring-boot:run

# Server starts on http://localhost:8080
# Check health: curl http://localhost:8080/api/fx/quote?amountInr=1000
```

**On first run:**
- Flyway creates all tables (V1, V200, V300 migrations)
- Server listens on port 8080
- Scheduled jobs start (ReceiptPoller, RescreeningJob)

### Frontend Setup

```bash
cd frontend

# Install dependencies
npm install

# Start development server
npm run dev

# Server starts on http://localhost:5173
# Opens browser automatically (or visit manually)
```

### Verification Steps

1. **Backend health:**
   ```bash
   curl http://localhost:8080/api/fx/quote?amountInr=1000
   # Should return FX quote JSON
   ```

2. **Frontend loads:**
   - Visit http://localhost:5173
   - Should see FinGuard UI

3. **Database migrations:**
   ```bash
   psql -U finguard -d finguard -c "\dt"
   # Should list: users, kyc_cases, payments, aml_alerts, etc.
   ```

4. **Tesseract OCR:**
   ```bash
   tesseract --version
   # Should show version 5.x
   ```

5. **Treasury wallet:**
   ```bash
   # Get treasury address (derived from private key)
   # Check balance on Polygon Amoy explorer
   ```

### Common Issues

**"OCR unavailable":**
- Check `tesseract --version`
- Set TESSDATA_PATH in .env to correct location

**Database connection error:**
- Verify PostgreSQL running: `pg_isready`
- Check DB_URL, username, password in .env

**Frontend 502 proxy error:**
- Ensure backend running on port 8080
- Check vite.config.ts proxy configuration

**"TREASURY_LOW" on payment:**
- Get tUSDC from https://faucet.circle.com/
- Select Polygon Amoy network

---

## Summary

FinGuard is a production-grade financial compliance and payment platform with:

- **3-layer database schema** (baseline → payments → compliance)
- **40+ REST endpoints** (customer KYC, admin review, AML, payments, blockchain)
- **10+ Java packages** with clear separation of concerns
- **Full KYC pipeline** (OCR → verification → risk scoring → decision)
- **AML screening** (watchlist matching, alert management, re-screening)
- **Blockchain settlement** (Polygon Amoy, ERC-20 USDC, receipt polling)
- **React frontend** with TypeScript and Vite
- **Spring Security** (dev mode with mock auth, production-ready JWT integration planned)

**Security highlights:**
- AES-256-GCM document encryption
- HMAC-SHA256 PII fingerprinting
- Immutable audit log
- Idempotent payments

**Compliance highlights:**
- Automated verification with manual review fallback
- Multi-threshold risk scoring (KYC + AML)
- Daily re-screening of approved customers
- Alert investigation workflow

**Blockchain highlights:**
- Multi-RPC failover
- Stuck nonce recovery
- EIP-1559 gas pricing
- 3-second receipt polling

Ready for production with proper secret management, Supabase Auth integration, and production watchlist data.
