# FinGuard Backend

Comprehensive documentation for the FinGuard Spring Boot backend service.

---

## Overview

The FinGuard backend is a **Spring Boot 3.4.3** application running on **Java 21** that provides REST APIs for:

- **KYC (Know Your Customer)** - Identity document verification using Tesseract OCR
- **AML (Anti-Money Laundering)** - Watchlist screening with fuzzy name matching
- **Risk Assessment** - Automated risk scoring and decision engine
- **Payment Processing** - Mock payment gateway with QR code flow
- **Blockchain Settlements** - USDC transfers on Polygon Amoy using Web3j
- **Foreign Exchange** - Live INR/USD rates from European Central Bank

The backend uses **PostgreSQL** for data persistence with **Flyway** migrations, **Spring Security** for authentication (dev mode bypass enabled), and event-driven processing for KYC workflows.

---

## Package Architecture

```mermaid
graph TB
    subgraph API["REST API Layer"]
        KC[KycController]
        KAC[KycAdminController]
        AAC[AmlAdminController]
        PC[PaymentController]
        MGC[MockGatewayController]
        WCC[WalletAndChainController]
        FXC[FxController]
    end
    
    subgraph Compliance["Compliance Modules"]
        KYC[KYC Module<br/>kyc/]
        AML[AML Module<br/>aml/]
        CORE[Compliance Core<br/>core/]
        INFRA[Infrastructure<br/>infra/]
    end
    
    subgraph Payment["Payment Module"]
        PS[PaymentService]
        PSM[PaymentStateMachine]
    end
    
    subgraph Blockchain["Blockchain Module"]
        TS[TokenService]
        CSS[ChainSettlementService]
        RP[ReceiptPoller]
    end
    
    subgraph FX["FX Module"]
        FS[FxService]
        CS[ConversionService]
    end
    
    subgraph Data["Data Layer"]
        DB[(PostgreSQL)]
        FLYWAY[Flyway Migrations]
        REPOS[JPA Repositories]
    end
    
    KC --> KYC
    KAC --> KYC
    AAC --> AML
    PC --> PS
    MGC --> PS
    WCC --> TS
    FXC --> FS
    
    KYC --> CORE
    KYC --> INFRA
    AML --> CORE
    AML --> INFRA
    
    PS --> Payment
    PS --> FX
    PS --> Blockchain
    
    CSS --> TS
    CSS --> DB
    RP --> TS
    
    KYC --> REPOS
    AML --> REPOS
    PS --> REPOS
    
    REPOS --> DB
    FLYWAY --> DB
```

### Package Responsibilities

| Package | Responsibility |
|---------|---------------|
| **`/blockchain`** | Polygon Amoy integration, Web3j wrappers, USDC transfers, receipt polling, gas management |
| **`/payment`** | Payment lifecycle, state machine, mock gateway, idempotency, payment-to-blockchain orchestration |
| **`/fx`** | Foreign exchange rates (Frankfurter API), INR/USD quotes, USDC conversion calculations |
| **`/compliance/kyc`** | Customer-facing KYC APIs, document upload, OCR processing, verification, review workflows |
| **`/compliance/aml`** | Watchlist screening, alert investigation, re-screening scheduler, CSV import |
| **`/compliance/core`** | Risk scoring algorithms, decision engine, name matching, document validators, field extractors |
| **`/compliance/infra`** | AES encryption, document storage, Tesseract OCR wrapper, audit logging, exception handling |
| **`/compliance/api`** | REST controllers for KYC and AML admin endpoints |
| **`/common`** | KYC gateway interface (used by payment module), shared DTOs, cross-module contracts |
| **`/config`** | Spring Security config, CORS, dev authentication filter, component scanning |

---

## Domain Model

### Core Entities

Based on Flyway migrations (`V1__baseline.sql`, `V200__payments.sql`, `V300__kyc_aml_engine.sql`):

#### **users** (V1)
- `id` (UUID, PK) - User identifier
- `email` (VARCHAR, UNIQUE) - Login email
- `password_hash` (VARCHAR) - Bcrypt password hash
- `full_name` (VARCHAR) - Display name
- `role` (VARCHAR) - `CUSTOMER` | `ADMIN`
- `created_at`, `updated_at` (TIMESTAMP)

**Note:** Application is transitioning to Supabase Auth; foreign key to `kyc_cases` removed in V300.

#### **kyc_cases** (V1 + V300)
Central identity verification record. Fields:

- **Identification:**
  - `id` (UUID, PK)
  - `user_id` (UUID, INDEX) - Links to Supabase user (no FK constraint)
  
- **State Management:**
  - `state` - `PENDING`, `SUBMITTED`, `PROCESSING`, `MANUAL_REVIEW`, `KYC_APPROVED`, `KYC_REJECTED`
  - `aml_status` - `PENDING`, `CLEARED`, `REVIEW`, `BLOCKED`
  - `risk_level` - `LOW`, `MEDIUM`, `HIGH`
  
- **Applicant Details:**
  - `full_name`, `date_of_birth`, `nationality` (2-letter ISO)
  - `residence_country`, `address`
  
- **Declared Document:**
  - `declared_doc_type` - `PASSPORT`, `AADHAAR`, `PAN`, `DRIVING_LICENCE`, `VOTER_ID`
  - `declared_doc_number_masked` - Visible masked format (e.g., `ABCD****234F`)
  - `declared_doc_number_hmac` - SHA-256 HMAC fingerprint (never plaintext)
  
- **Risk Scores (0-100):**
  - `kyc_risk_score`, `aml_risk_score`, `overall_risk_score`
  
- **Decision:**
  - `decision` - `APPROVE`, `REJECT`, `ESCALATE`
  - `decision_reason` (TEXT)
  - `decided_by` (UUID), `decided_at` (TIMESTAMP)
  
- **Timestamps:**
  - `created_at`, `updated_at`, `submitted_at`

**Unique Constraints:**
- One live case per `user_id` (excluding rejected cases)
- One identity document (`declared_doc_type` + `declared_doc_number_hmac`) per live case

#### **kyc_documents** (V300)
Uploaded identity files, encrypted at rest:

- `id` (UUID, PK)
- `case_id` (UUID, FK → `kyc_cases`)
- `doc_type` - Declared document type
- `original_filename` (VARCHAR) - Client upload filename
- `content_type` - Validated via magic bytes: `application/pdf`, `image/jpeg`, `image/png`
- `file_size_bytes` (BIGINT) - Max 5MB per file
- `sha256_hash` (CHAR 64) - File deduplication
- `storage_key` (VARCHAR 36) - UUID pointing to encrypted blob
- `status` - `PENDING`, `PROCESSING`, `VERIFIED`, `REJECTED`
- `rejection_reason` (TEXT)
- `needs_review` (BOOLEAN) - Manual OCR correction required
- `uploaded_at` (TIMESTAMP)

**Limits:** Max 6 documents per case.

#### **kyc_ocr_results** (V300)
OCR extraction results:

- `id` (UUID, PK)
- `document_id` (UUID, FK → `kyc_documents`)
- **Extracted Fields:**
  - `full_name`, `date_of_birth`, `address`
  - `document_number_masked` - OCR-extracted number (masked)
  - `document_expiry` (DATE)
- **Confidence:**
  - `mean_confidence` (NUMERIC 5,2) - Average OCR confidence %
  - `confidence_by_field` (JSONB) - Per-field confidence map
- **Verification:**
  - `verification_checks` (JSONB) - Array of check objects: `{check, outcome, detail}`
- **Security:**
  - `raw_text_enc` (TEXT) - AES-encrypted full OCR text (PII protection)
- **Manual Correction:**
  - `manually_corrected` (BOOLEAN)
  - `corrected_by` (UUID), `corrected_at` (TIMESTAMP)
- `created_at` (TIMESTAMP)

#### **watchlist_entries** (V300)
AML watchlist (sanctions, PEP, adverse media):

- `id` (UUID, PK)
- `list_type` - `SANCTIONS`, `PEP`, `ADVERSE_MEDIA`
- `name` (VARCHAR) - Primary name
- `aliases` (TEXT) - Pipe-separated alternate names (e.g., `John Doe|J. Doe`)
- `date_of_birth` (DATE, nullable)
- `country` (CHAR 2) - ISO code
- `source` (VARCHAR) - Data provider (OFAC, UN, EU, MANUAL)
- `category` (VARCHAR) - Subcategory (Narcotics, Terrorism, etc.)
- `detail` (TEXT) - Free-text description
- `active` (BOOLEAN) - Soft delete flag
- `created_at`, `updated_at` (TIMESTAMP)

#### **aml_screenings** (V300)
Screening runs:

- `id` (UUID, PK)
- `case_id` (UUID, FK → `kyc_cases`)
- `trigger` - `ONBOARDING`, `RESCREEN`
- `status` - `CLEAR`, `POTENTIAL_MATCH`
- `screened_names` (JSONB) - Array of names checked
- `match_count` (INT) - Number of hits
- `screened_at` (TIMESTAMP)

#### **aml_matches** (V300)
Individual watchlist hits:

- `id` (UUID, PK)
- `screening_id` (UUID, FK → `aml_screenings`)
- `case_id` (UUID, FK → `kyc_cases`, INDEX)
- `entry_id` (UUID, FK → `watchlist_entries`)
- `alert_id` (UUID, FK → `aml_alerts`, nullable)
- `matched_name` (VARCHAR) - Customer name that matched
- `similarity_score` (NUMERIC 5,4) - Fuzzy match score (0.0-1.0)
- `dob_relation` - `MATCH`, `CONFLICT`, `YEAR_MATCH`, `UNKNOWN`
- `disposition` - `OPEN`, `FALSE_POSITIVE`, `TRUE_MATCH`
- `matched_at` (TIMESTAMP)

**Unique Constraint:** `(case_id, entry_id)` - Prevents duplicate alerts on re-screening.

#### **aml_alerts** (V300)
Investigation queue for analysts:

- `id` (UUID, PK)
- `case_id` (UUID, FK → `kyc_cases`)
- `alert_type` - `SANCTIONS`, `PEP`, `ADVERSE_MEDIA`, `HIGH_RISK_JURISDICTION`
- `severity` - `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`
- `status` - `OPEN`, `INVESTIGATING`, `ESCALATED`, `RESOLVED`
- `summary` (TEXT) - Alert description
- `assigned_to` (UUID, nullable) - Analyst user ID
- `resolution` - `FALSE_POSITIVE`, `TRUE_MATCH` (nullable until resolved)
- `resolution_note` (TEXT)
- `created_at`, `resolved_at` (TIMESTAMP)

#### **aml_alert_notes** (V300)
Investigation notes/comments:

- `id` (UUID, PK)
- `alert_id` (UUID, FK → `aml_alerts`)
- `author_id` (UUID) - User who wrote note
- `note_text` (TEXT)
- `created_at` (TIMESTAMP)

#### **payments** (V200)
Payment lifecycle tracking:

- **Identification:**
  - `id` (UUID, PK)
  - `reference` (VARCHAR 24, UNIQUE) - Customer-facing payment ID
  - `idempotency_key` (VARCHAR, UNIQUE) - Duplicate prevention
  
- **Amount:**
  - `amount_paise` (BIGINT) - INR amount in smallest unit (100 paise = 1 rupee)
  - `currency` (VARCHAR 3) - `INR`
  
- **State:**
  - `status` - State machine: `CREATED` → `AWAITING_PAYMENT` → `PAID` → `CONVERTING` → `USDC_ALLOCATED` → `CHAIN_SUBMITTED` → `COMPLETED`
  - Failure states: `CHAIN_FAILED`, `FAILED`, `EXPIRED`, `CANCELLED`
  
- **Mock Payment:**
  - `payment_method` (VARCHAR) - `MOCK_QR`
  - `mock_token` (CHAR 32, UNIQUE) - UUID for QR code URL
  - `expires_at` (TIMESTAMP) - 5-minute TTL for mock payment
  
- **KYC Snapshot:**
  - `kyc_case_id` (UUID, FK → `kyc_cases`)
  - `kyc_approved_at` (TIMESTAMP) - Snapshot of approval time
  
- **Blockchain:**
  - `wallet_address` (CHAR 42) - Recipient Ethereum address
  - `fx_quote_id` (UUID, FK → `fx_quotes`)
  
- **Metadata:**
  - `purpose` (VARCHAR) - Payment reason
  - `created_at`, `updated_at` (TIMESTAMP)

#### **usdc_transactions** (V200)
Blockchain settlement records:

- `id` (UUID, PK)
- `payment_id` (UUID, FK → `payments`, UNIQUE) - One-to-one relationship
- **Conversion:**
  - `usd_amount` (NUMERIC 15,2) - Fiat USD equivalent
  - `usdc_amount` (NUMERIC 15,6) - USDC with 6 decimals
  - `usdc_base_units` (BIGINT) - Integer base units (amount × 10^6)
  - `exchange_rate` (NUMERIC 10,4) - INR per USD
- **Blockchain:**
  - `token_address` (CHAR 42) - USDC contract address
  - `network` (VARCHAR) - `Polygon Amoy`
  - `chain_id` (INT) - 80002
  - `tx_hash` (CHAR 66, nullable) - Transaction hash with `0x` prefix
  - `block_number` (BIGINT, nullable)
  - `blockchain_status` - `PENDING`, `SUBMITTED`, `CONFIRMED`, `FAILED`
- **Retry:**
  - `attempts` (INT, default 0) - Max 3
  - `error_message` (TEXT)
- `created_at`, `updated_at` (TIMESTAMP)

#### **fx_quotes** (V1)
Exchange rate snapshots:

- `id` (UUID, PK)
- `inr_per_usd` (NUMERIC 10,4) - Exchange rate
- `source` (VARCHAR) - `ECB` (Frankfurter API) or `DEMO_FIXED`
- `rate_date` (DATE) - Rate effective date
- `is_demo` (BOOLEAN)
- `valid_until` (TIMESTAMP) - Quote expiry (default 5 minutes)
- `created_at` (TIMESTAMP)

#### **kyc_audit_log** (V300)
Immutable compliance audit trail:

- `id` (BIGSERIAL, PK)
- `case_id` (UUID, FK → `kyc_cases`)
- `actor` (VARCHAR) - User ID or `"SYSTEM"`
- `action` (VARCHAR) - Event type: `APPLICATION_CREATED`, `DOCUMENT_UPLOADED`, `SUBMITTED`, `AML_SCREENED`, `DECISION`, etc.
- `detail` (JSONB) - Structured metadata
- `created_at` (TIMESTAMP, default CURRENT_TIMESTAMP)

**Immutability:** Trigger prevents UPDATE/DELETE operations (throws exception).

---

## REST API Reference

### Authentication

**Dev Mode (Current):** All endpoints permit unauthenticated access. Demo user UUID is injected via `X-Demo-User-Id` header (default: `11111111-1111-1111-1111-111111111111`). Admin endpoints require `X-Demo-Role: ADMIN` header.

**Production (TODO):** Replace with Supabase JWT validation. Extract user ID from `sub` claim, roles from custom claims.

---

### Public Endpoints

#### Foreign Exchange

| Method | Path | Description | Request | Response |
|--------|------|-------------|---------|----------|
| `GET` | `/api/fx/quote?amountInr={amount}` | Get INR/USD quote and USDC conversion | Query: `amountInr` (paise) | `{quoteId, inrPaise, usdCents, usdcAmount, rate, validUntil}` |

**Example:**
```bash
curl "http://localhost:8080/api/fx/quote?amountInr=10000"
```

---

#### Mock Payment Gateway

| Method | Path | Description | Request | Response |
|--------|------|-------------|---------|----------|
| `GET` | `/api/mockpay/{token}` | View mock payment summary (QR landing page) | Path: `token` | `{amount, reference, status, expiresAt}` |
| `POST` | `/api/mockpay/{token}/approve` | Approve mock payment (simulates UPI success) | Path: `token` | `{success: true}` |
| `POST` | `/api/mockpay/{token}/decline` | Decline mock payment | Path: `token` | `{success: true}` |
| `GET` | `/api/mockpay/host-info` | Get server LAN IP (for QR code generation) | - | `{hostname, ip}` |

---

#### Payments

| Method | Path | Description | Auth | Request Body | Response |
|--------|------|-------------|------|--------------|----------|
| `POST` | `/api/payments` | Create new payment | User | `{amountPaise, walletAddress, purpose}` + Header: `Idempotency-Key` | `{id, reference, status, qrCodeUrl, ...}` |
| `GET` | `/api/payments/{id}` | Get payment details | User | - | `{id, reference, status, amountPaise, ...}` |
| `GET` | `/api/payments` | List user's payments | User | Query: `status` (optional) | `[{id, reference, ...}]` |
| `POST` | `/api/payments/{id}/cancel` | Cancel pending payment | User | - | `{success: true}` |

**Payment State Machine:**
```
CREATED → AWAITING_PAYMENT → PAID → CONVERTING → USDC_ALLOCATED → CHAIN_SUBMITTED → COMPLETED

Failure states: CHAIN_FAILED, FAILED, EXPIRED, CANCELLED
```

---

#### Blockchain & Wallet

| Method | Path | Description | Auth | Request | Response |
|--------|------|-------------|------|---------|----------|
| `GET` | `/api/wallet/balance?address={address}` | Check USDC balance on Polygon Amoy | User | Query: `address` (42-char hex) | `{address, balance, usdcFormatted}` |
| `GET` | `/api/usdc/transactions/{paymentId}` | Get blockchain transaction details | User | Path: `paymentId` | `{txHash, status, blockNumber, ...}` |
| `POST` | `/api/usdc/transactions/{paymentId}/retry` | Retry failed blockchain transfer (max 3 attempts) | User | Path: `paymentId` | `{success: true}` |
| `GET` | `/api/demo/summary/{paymentId}` | Admin view: Payment + KYC + blockchain summary | Admin | Path: `paymentId` | `{payment, kyc, usdc, ...}` |

---

#### KYC (Customer)

Customer-facing identity verification workflow:

| Method | Path | Description | Auth | Request Body | Response |
|--------|------|-------------|------|--------------|----------|
| `GET` | `/api/kyc/status` | Get application status and document list | User | - | `{state, amlStatus, documents: [...]}` |
| `PUT` | `/api/kyc/application` | Save/update identity details (before submission) | User | `{fullName, dateOfBirth, nationality, residenceCountry, address, docType, docNumber}` | `{caseId, state}` |
| `POST` | `/api/kyc/documents` | Upload identity document (multipart/form-data, max 5MB) | User | Form: `docType`, `file` | `{documentId, status}` |
| `DELETE` | `/api/kyc/documents/{id}` | Delete uploaded document (before submission) | User | Path: `id` | `{success: true}` |
| `POST` | `/api/kyc/submit` | Submit application for processing (triggers OCR pipeline) | User | - | `{caseId, state: "PROCESSING"}` |

**Upload Limits:**
- Max file size: 5 MB
- Max files per case: 6
- Supported types: PDF, JPEG, PNG (validated via magic bytes)

---

### Admin Endpoints

**Require:** `X-Demo-Role: ADMIN` header in dev mode.

#### KYC Admin

Back-office document review and decision-making:

| Method | Path | Description | Request | Response |
|--------|------|-------------|---------|----------|
| `GET` | `/api/admin/kyc/cases?state={state}` | List cases (filter by state) | Query: `state` (optional) | `[{caseId, fullName, state, amlStatus, ...}]` |
| `GET` | `/api/admin/kyc/cases/{id}` | Case details with OCR results and verification checks | Path: `id` | `{case, documents: [{doc, ocrResult, checks}]}` |
| `GET` | `/api/admin/kyc/documents/{id}/content` | Stream decrypted document (audited, never cached) | Path: `id` | Binary file stream |
| `PUT` | `/api/admin/kyc/documents/{id}/ocr` | Correct OCR extraction (manual data entry) | Path: `id`, Body: `{fullName, dateOfBirth, documentNumber, ...}` | `{success: true}` |
| `POST` | `/api/admin/kyc/documents/{id}/verify` | Approve document | Path: `id` | `{documentId, status: "VERIFIED"}` |
| `POST` | `/api/admin/kyc/documents/{id}/reject` | Reject document with reason | Path: `id`, Body: `{reason}` | `{documentId, status: "REJECTED"}` |
| `POST` | `/api/admin/kyc/cases/{id}/decision` | Final onboarding decision | Path: `id`, Body: `{decision: "APPROVE" | "REJECT" | "ESCALATE", reason}` | `{caseId, state, decision}` |

**Document Access Audit:** Every `GET /api/admin/kyc/documents/{id}/content` request is logged to `kyc_audit_log` with actor and timestamp.

---

#### AML Admin

Alert investigation and watchlist management:

| Method | Path | Description | Request | Response |
|--------|------|-------------|---------|----------|
| `GET` | `/api/admin/aml/alerts?status={status}` | List alerts (filter by status) | Query: `status` (optional) | `[{alertId, alertType, severity, status, ...}]` |
| `GET` | `/api/admin/aml/alerts/{id}` | Alert details with matches and notes | Path: `id` | `{alert, matches: [...], notes: [...]}` |
| `POST` | `/api/admin/aml/alerts/{id}/start` | Assign alert to analyst | Path: `id` | `{alertId, status: "INVESTIGATING", assignedTo}` |
| `POST` | `/api/admin/aml/alerts/{id}/notes` | Add investigation note | Path: `id`, Body: `{noteText}` | `{noteId, alertId}` |
| `POST` | `/api/admin/aml/alerts/{id}/escalate` | Escalate to senior analyst | Path: `id` | `{alertId, status: "ESCALATED"}` |
| `POST` | `/api/admin/aml/alerts/{id}/resolve` | Resolve alert | Path: `id`, Body: `{resolution: "FALSE_POSITIVE" | "TRUE_MATCH", resolutionNote}` | `{alertId, status: "RESOLVED"}` |
| `GET` | `/api/admin/aml/watchlist/count` | Get active watchlist entry count | - | `{total, sanctions, pep, adverseMedia}` |
| `POST` | `/api/admin/aml/watchlist` | Add watchlist entry | Body: `{listType, name, aliases, dateOfBirth, country, source, category, detail}` | `{entryId}` |
| `POST` | `/api/admin/aml/watchlist/import` | Bulk import CSV (multipart/form-data) | Form: `file` | `{imported, skipped, errors: [...]}` |
| `DELETE` | `/api/admin/aml/watchlist/{id}` | Deactivate entry (soft delete) | Path: `id` | `{success: true}` |
| `POST` | `/api/admin/aml/rescreen` | Trigger manual re-screening of approved customers | - | `{rescreened, alertsCreated}` |

**CSV Import Format:**
```csv
list_type,name,aliases,date_of_birth,country,source,category,detail
SANCTIONS,John Doe,J. Doe|Johnny,1980-01-15,US,OFAC,Narcotics,Details here
PEP,Jane Smith,,1975-06-22,GB,MANUAL,Government Official,
```

---

## Database

### Flyway Migrations

Migrations are located in `src/main/resources/db/migration/`:

| File | Description | Tables Created |
|------|-------------|----------------|
| `V1__baseline.sql` | Core user and KYC case tables | `users`, `kyc_cases`, `fx_quotes` |
| `V200__payments.sql` | Payment and USDC transaction tables | `payments`, `usdc_transactions` |
| `V300__kyc_aml_engine.sql` | Full compliance engine | `kyc_documents`, `kyc_ocr_results`, `watchlist_entries`, `aml_screenings`, `aml_matches`, `aml_alerts`, `aml_alert_notes`, `kyc_audit_log` + triggers |

**Migration Process:**
1. Flyway automatically runs on application startup
2. Tracks applied migrations in `flyway_schema_history` table
3. Each migration is transactional (rollback on failure)

**Check Migration Status:**
```sql
SELECT version, description, installed_on, success 
FROM flyway_schema_history 
ORDER BY installed_rank;
```

### Entity Relationship Diagram

```mermaid
erDiagram
    users ||--o{ kyc_cases : "has"
    kyc_cases ||--o{ kyc_documents : "contains"
    kyc_documents ||--o| kyc_ocr_results : "has"
    kyc_cases ||--o{ aml_screenings : "undergoes"
    aml_screenings ||--o{ aml_matches : "produces"
    watchlist_entries ||--o{ aml_matches : "matched_by"
    aml_matches }o--|| aml_alerts : "linked_to"
    kyc_cases ||--o{ aml_alerts : "has"
    aml_alerts ||--o{ aml_alert_notes : "contains"
    kyc_cases ||--o{ kyc_audit_log : "logged"
    kyc_cases ||--o{ payments : "linked_to"
    payments ||--|| usdc_transactions : "settles_via"
    payments }o--|| fx_quotes : "uses_rate"
```

**Key Relationships:**
- One user → many KYC cases (but only one live case at a time)
- One KYC case → up to 6 documents
- One document → one OCR result
- One KYC case → many AML screenings (onboarding + re-screens)
- One screening → many matches
- One match → one alert (optional, if severity threshold met)
- One payment → one USDC transaction (one-to-one)

---

## Security & Authentication

### Current State (Dev Mode)

**Spring Security** is enabled but authentication is temporarily bypassed for rapid development. The `DevAuthenticationFilter` (in `SecurityConfig.java`) injects a demo user identity from HTTP headers:

- **User Injection:** Header `X-Demo-User-Id` (default: `11111111-1111-1111-1111-111111111111`)
- **Role Injection:** Header `X-Demo-Role: ADMIN` grants `ROLE_ADMIN` authority
- **All endpoints:** `permitAll()` (no token validation required)

**Testing as Admin:**
```bash
curl -H "X-Demo-User-Id: 11111111-1111-1111-1111-111111111111" \
     -H "X-Demo-Role: ADMIN" \
     http://localhost:8080/api/admin/kyc/cases
```

### Production TODO (Supabase Integration)

Replace `DevAuthenticationFilter` with JWT validation filter:

1. **Extract JWT** from `Authorization: Bearer <token>` header
2. **Validate signature** using Supabase public key (from `/.well-known/jwks.json`)
3. **Extract user ID** from `sub` claim
4. **Extract roles** from custom claims (e.g., `app_metadata.roles`)
5. **Re-enable authorization rules:**
   ```java
   .requestMatchers("/api/admin/**").hasRole("ADMIN")
   .requestMatchers("/api/**").authenticated()
   ```

### Data Protection

#### Encryption at Rest

**Algorithm:** AES-256-GCM (authenticated encryption)

**What's Encrypted:**
- Identity document files (PDF, JPEG, PNG)
- Raw OCR text (full Tesseract output)
- Sensitive PII fields (as needed)

**Key Management:**
- 32-byte encryption key stored in `KYC_STORAGE_KEY` environment variable
- Key must be Base64-encoded
- Generate: `openssl rand -base64 32`
- **Never commit key to source control**

**Implementation:** `CryptoService.java` provides `encrypt(byte[])` and `decrypt(byte[])` methods.

#### Document Number Security

**Problem:** Document numbers (Aadhaar, PAN, etc.) are sensitive PII that must be:
- Searchable for duplicate detection
- Never stored in plaintext
- Displayable in masked format

**Solution:**
1. **Customer submits:** Plaintext number (e.g., `ABCDE1234F`)
2. **Backend normalizes:** Uppercase, remove spaces
3. **Backend generates:**
   - **HMAC-SHA256 fingerprint:** `declared_doc_number_hmac` (for uniqueness checks)
   - **Masked version:** `declared_doc_number_masked` = `ABCD****234F` (for display)
4. **Backend never stores plaintext**
5. **OCR comparison:**
   - OCR extracts number → compute HMAC
   - If HMAC matches `declared_doc_number_hmac` → verifier receives plaintext for validation
   - If no match → verifier receives sentinel `"\u0000NO-MATCH"` (always fails check)

**Result:** Duplicate detection works, verification works, but plaintext is never persisted.

#### Audit Trail

**kyc_audit_log** table is **immutable**:
- Trigger (`prevent_audit_log_modification`) blocks UPDATE/DELETE operations
- All KYC/AML actions logged with actor, timestamp, and detail JSON
- Satisfies regulatory requirements for compliance recordkeeping

**Logged Events:**
- `APPLICATION_CREATED`, `APPLICATION_UPDATED`
- `DOCUMENT_UPLOADED`, `DOCUMENT_DELETED`
- `SUBMITTED`, `PROCESSING_STARTED`
- `OCR_COMPLETED`, `OCR_CORRECTED`
- `DOCUMENT_VERIFIED`, `DOCUMENT_REJECTED`
- `AML_SCREENED`, `AML_ALERT_CREATED`, `AML_ALERT_RESOLVED`
- `DECISION`, `CASE_APPROVED`, `CASE_REJECTED`

### CORS Configuration

Configured in `SecurityConfig.java`:

**Allowed Origins:** (from `FINGUARD_CORS_ORIGINS` env var)
- `http://localhost:5173`
- `http://127.0.0.1:5173`
- `http://*:5173` (wildcard for LAN testing)
- Custom origins (comma-separated)

**Allowed Methods:** `GET`, `POST`, `PUT`, `DELETE`, `OPTIONS`

**Credentials:** `true` (cookies/auth headers allowed)

**Max Age:** 3600 seconds (preflight cache)

---

## KYC Compliance Module

### Document Upload and Storage

**Entry Point:** `POST /api/kyc/documents`

**Flow:**
1. **Multipart validation:**
   - Content-Type: `multipart/form-data`
   - Form fields: `docType` (enum), `file` (binary)
   - Max file size: 5 MB
   - Max files per case: 6

2. **File type validation (magic bytes):**
   - Checks first few bytes of file, **not** client-provided `Content-Type` header
   - Supported: PDF (`%PDF`), JPEG (`FF D8 FF`), PNG (`89 50 4E 47`)
   - Rejects if mismatch (prevents header spoofing)

3. **Deduplication:**
   - Compute SHA-256 hash of file content
   - Check if hash already exists in `kyc_documents` for this case
   - Reject duplicate files

4. **Encryption:**
   - `CryptoService.encrypt(fileBytes)` → AES-GCM ciphertext
   - Generate UUID `storage_key`
   - Save encrypted blob to `{KYC_STORAGE_DIR}/{storage_key}.enc`

5. **Database record:**
   - Insert into `kyc_documents` with status = `PENDING`
   - Store: `original_filename`, validated `content_type`, `file_size_bytes`, `sha256_hash`, `storage_key`

6. **Audit log:**
   - Log `DOCUMENT_UPLOADED` action with document ID and type

**Storage Structure:**
```
data/kyc-docs/
├── 1a2b3c4d-5e6f-7g8h-9i0j-1k2l3m4n5o6p.enc
├── 2b3c4d5e-6f7g-8h9i-0j1k-2l3m4n5o6p7q.enc
└── ...
```

### OCR Pipeline

**Trigger:** `POST /api/kyc/submit` → `KycSubmittedEvent` → `DocumentOcrService.processAllPendingDocuments()`

**Pipeline Steps:**

#### 1. Document Retrieval
- Load encrypted file from storage using `storage_key`
- Decrypt using `CryptoService.decrypt(ciphertext)`

#### 2. File Type Detection
- Re-validate magic bytes (defense in depth)
- Determine: PDF or image (JPEG/PNG)

#### 3. Image Preparation
- **If PDF:** Convert pages to `BufferedImage[]` using PDFBox
- **If image:** Load directly
- **Preprocessing:**
  - Convert to grayscale (reduces noise)
  - Enhance contrast (improves OCR accuracy)
  - Implemented in `DocumentImages.preprocessForOcr()`

#### 4. Tesseract OCR
- **Engine:** `OcrEngine.java` wraps Tess4j
- **Configuration:**
  - Language: `eng` (English)
  - PSM (Page Segmentation Mode): Auto-detect
  - Min confidence: 65% (configurable via `finguard.compliance.ocr-min-confidence`)
- **Output:**
  - `rawText` - Full extracted text
  - `meanConfidence` - Average confidence across all words
  - `confidenceByWord` - Per-word confidence map

**Fallback:** If Tesseract unavailable (missing `TESSDATA_PATH`), document status → `PROCESSING` with `needs_review = TRUE`, sends to manual queue.

#### 5. Field Extraction
- **Service:** `IdentityFieldExtractor.java`
- **Input:** Raw OCR text, declared document type
- **Logic:** Doc type-specific regex patterns:
  - **Passport:** MRZ parsing (Machine Readable Zone)
  - **Aadhaar:** 12-digit number extraction, DOB patterns
  - **PAN:** `ABCDE1234F` format
  - **Driving Licence:** State-specific formats
  - **Voter ID:** Alphanumeric patterns
- **Output:**
  - `fullName`, `dateOfBirth`, `documentNumber`, `documentExpiry`, `address`
  - `confidenceByField` - Per-field confidence (derived from word confidences)

#### 6. Document Verification
- **Service:** `DocumentVerifier.java`
- **Checks:**
  1. **OCR Confidence:** `meanConfidence >= minThreshold` (default 65%)
  2. **Name Match:** Fuzzy match (Levenshtein) between OCR name and application `full_name` (threshold 85%)
  3. **DOB Match:** Exact match between OCR DOB and application `date_of_birth`
  4. **Document Number Format:** Regex validation per doc type (e.g., Aadhaar must be 12 digits)
  5. **Document Number Match:** Compare HMAC(OCR number) vs `declared_doc_number_hmac`
  6. **Expiry Date:** Must be future-dated
- **Verification Checks JSON:**
  ```json
  [
    {"check": "OCR_CONFIDENCE", "outcome": "PASS", "detail": "Mean confidence 87.3%"},
    {"check": "NAME_MATCH", "outcome": "PASS", "detail": "Similarity 92%"},
    {"check": "DOB_MATCH", "outcome": "FAIL", "detail": "OCR: 1990-05-15, Application: 1990-06-15"},
    {"check": "NUMBER_FORMAT", "outcome": "PASS", "detail": "Valid PAN format"},
    {"check": "NUMBER_MATCH", "outcome": "PASS", "detail": "HMAC match"},
    {"check": "EXPIRY_VALID", "outcome": "PASS", "detail": "Expires 2030-12-31"}
  ]
  ```
- **Outcome:** `VERIFIED`, `REJECTED`, or `NEEDS_REVIEW`

#### 7. OCR Result Storage
- Insert into `kyc_ocr_results`:
  - Extracted fields (document number masked)
  - `mean_confidence`, `confidence_by_field` (JSONB)
  - `verification_checks` (JSONB array)
  - `raw_text_enc` - Encrypted full OCR text (PII protection)

#### 8. Document Status Update
- Update `kyc_documents.status`:
  - `VERIFIED` - All checks passed
  - `REJECTED` - Critical check failed (e.g., name mismatch, expired)
  - `PROCESSING` with `needs_review = TRUE` - Borderline confidence or partial failures

### Identity Verification

**ApplicantValidator.java** - Form validation rules:
- Full name: 2-100 characters, alphabetic + spaces
- Date of birth: Age 18-120 years
- Nationality, residence: Valid ISO 3166-1 alpha-2 codes
- Document type: Valid enum value
- Document number: Non-empty, length appropriate for doc type

**DocumentNumbers.java** - Doc number validation/masking:
- **Aadhaar:** 12 digits (regex: `^\d{12}$`)
- **PAN:** Format `ABCDE1234F` (regex: `^[A-Z]{5}\d{4}[A-Z]$`)
- **Passport:** Alphanumeric, 8-10 characters
- **Driving Licence:** State-specific (varies)
- **Voter ID:** Alphanumeric, 10 characters
- **Masking:** Shows first 4 + last 4 characters, hides middle (e.g., `ABCD****234F`)

### Decision Engine

**Service:** `KycDecisionService.java`

**Entry Point:** `recompute(caseId)` - Called after:
- All documents OCR-processed
- Reviewer verifies/rejects document
- Reviewer corrects OCR
- AML screening completes
- AML alert resolved

**Decision Logic (CombinedDecisionEngine.java):**

**Inputs:**
1. **KYC Outcome:** Derived from document verification results
   - `VERIFIED` - All documents verified
   - `DOCS_REJECTED` - Any document rejected
   - `NEEDS_REVIEW` - Any document needs manual review
2. **AML Outcome:** Derived from screening results
   - `CLEAR` - No matches or all false positives
   - `REVIEW` - Open alerts under investigation
   - `BLOCKED` - Confirmed sanctions match
3. **Risk Level:** `LOW`, `MEDIUM`, `HIGH` (from `RiskScorer`)
4. **Auto-approve Threshold:** Configurable (default: `LOW`)

**Decision Tree:**
```
IF documents rejected THEN
    state = KYC_REJECTED, aml_status unchanged
    
ELSE IF aml_outcome = BLOCKED THEN
    state = KYC_REJECTED, aml_status = BLOCKED
    
ELSE IF aml_outcome = REVIEW THEN
    state = MANUAL_REVIEW, aml_status = REVIEW
    
ELSE IF kyc_outcome = NEEDS_REVIEW THEN
    state = MANUAL_REVIEW, aml_status = PENDING or CLEARED
    
ELSE IF risk_level > auto_approve_threshold THEN
    state = MANUAL_REVIEW, aml_status unchanged
    
ELSE (all clear)
    state = KYC_APPROVED, aml_status = CLEARED
```

**Database Updates:**
- Update `kyc_cases`: `state`, `aml_status`, `risk_level`, `overall_risk_score`, `decision`, `decision_reason`
- Insert `kyc_audit_log` entry: `DECISION` action

**Payment Unlock:** Only cases with `state = KYC_APPROVED` AND `aml_status = CLEARED` can create payments (enforced by `KycGateway.requireApproved()`).

---

## AML Screening Module

### Watchlist Data Model

**WatchlistService.java** - CRUD operations + CSV import

**Data Sources:**
- **Sanctions:** OFAC, UN Security Council, EU, UK Treasury
- **PEP (Politically Exposed Persons):** Government officials, state-owned enterprise executives
- **Adverse Media:** Individuals linked to financial crimes, fraud, corruption

**In-Memory Cache:** `WatchlistService` caches all active entries on startup and after updates (refresh triggered by add/import/delete operations). Fuzzy matching queries cache, not database.

**Bootstrap Data:** If `finguard.compliance.seed-sample-watchlist = true`, demo watchlist data is populated on first run (for testing).

### Screening Algorithm

**Service:** `ScreeningService.java`

**Entry Point:** `screenCase(caseId, trigger)`

**Triggers:**
- `ONBOARDING` - After KYC document processing completes
- `RESCREEN` - Scheduled job or manual admin trigger

**Process:**

#### 1. Name Collection
- Application `full_name`
- All OCR-extracted `full_name` fields from verified documents
- Deduplicated list (e.g., `["John Doe", "J. Doe"]`)

#### 2. Fuzzy Matching (WatchlistMatcher.java)
For each customer name × watchlist entry:
- **Primary name match:** Compute Levenshtein similarity between customer name and entry.name
- **Alias matching:** Compute similarity vs each entry in entry.aliases (pipe-separated)
- **Best match:** Keep highest similarity score
- **Optimization:** Skip if score < 0.7 (not interesting)

**Levenshtein Similarity:**
```java
similarity = 1 - (editDistance / max(length1, length2))
```

**Example:**
- Customer: "John Doe"
- Watchlist: "Jon Doe"
- Edit distance: 1 (delete 'h')
- Similarity: 1 - (1 / 8) = 0.875 (87.5%)

#### 3. Date-of-Birth Adjustment
If watchlist entry has `date_of_birth`:
- **MATCH** (exact DOB): +5% confidence boost
- **CONFLICT** (different DOB): -20% penalty
- **YEAR_MATCH** (same year, different day): No adjustment
- **UNKNOWN** (customer DOB missing): No adjustment

**Example:**
- Base similarity: 87%
- DOB conflict: 87% - 20% = 67%
- Final score: 67% (below threshold, no alert)

#### 4. Threshold Filtering
- **Potential match:** adjusted score ≥ 85% (`finguard.compliance.aml-potential-threshold`)
- **Strong match:** adjusted score ≥ 93% (`finguard.compliance.aml-strong-threshold`)
- Only potential+ matches proceed to alert creation

#### 5. Alert Creation
For each match ≥ 85%:

**Alert Type:** Matches watchlist `list_type` (SANCTIONS, PEP, ADVERSE_MEDIA)

**Severity:**
| List Type | Strong Match (≥93%) | Potential Match (≥85%) |
|-----------|---------------------|------------------------|
| SANCTIONS | CRITICAL | HIGH |
| PEP | HIGH | MEDIUM |
| ADVERSE_MEDIA | MEDIUM | LOW |

**Alert Summary:**
```
Potential SANCTIONS match: John Doe vs Jon Doe (OFAC)
Similarity: 87.5% (adjusted from 87.5%, DOB: MATCH)
Entry: Jon Doe, DOB 1980-01-15, US, Source: OFAC
Category: Narcotics trafficking
```

**Database Records:**
- Insert `aml_screenings` (one per case screening run)
- Insert `aml_matches` (one per watchlist hit) with `disposition = OPEN`
- Insert `aml_alerts` (one per hit) with `status = OPEN`

**Deduplication:** `aml_matches` has UNIQUE constraint `(case_id, entry_id)`. Re-screening never creates duplicate alerts for previously reviewed matches.

#### 6. Jurisdiction Check
- If customer's `nationality` or `residence_country` in `high-risk-countries` list (default: `KP,IR,MM` - North Korea, Iran, Myanmar):
  - Create `HIGH_RISK_JURISDICTION` alert with severity `HIGH`
- If in `elevated-countries` list:
  - Create alert with severity `MEDIUM`

**FATF Countries (default high-risk):**
- **KP** - North Korea (FATF call-for-action)
- **IR** - Iran (FATF call-for-action)
- **MM** - Myanmar (FATF call-for-action)

### Alerting

**AmlAlertService.java** - Investigation workflow

**Alert Lifecycle:**
```
OPEN → INVESTIGATING → ESCALATED (optional) → RESOLVED
```

**Analyst Actions:**

1. **Start Investigation:** `POST /api/admin/aml/alerts/{id}/start`
   - Status → `INVESTIGATING`
   - `assigned_to` = current analyst user ID
   - Audit logged

2. **Add Notes:** `POST /api/admin/aml/alerts/{id}/notes`
   - Insert into `aml_alert_notes`
   - Tracks investigation progress, evidence, analyst observations

3. **Escalate:** `POST /api/admin/aml/alerts/{id}/escalate`
   - Status → `ESCALATED`
   - Signals need for senior analyst or compliance officer review

4. **Resolve:** `POST /api/admin/aml/alerts/{id}/resolve`
   - **Resolution Types:**
     - `FALSE_POSITIVE` - Different person (name coincidence, spelling variant)
     - `TRUE_MATCH` - Confirmed hit (same individual on watchlist)
   - Updates all linked `aml_matches.disposition`
   - Status → `RESOLVED`
   - Triggers `KycDecisionService.recompute()` to re-evaluate case

**Disposition Propagation:**
- One alert can link multiple `aml_matches` (if same watchlist entry matched multiple customer names)
- Resolving alert updates disposition for all linked matches
- **TRUE_MATCH on sanctions** → `aml_outcome = BLOCKED` → case rejected

### Scheduled Re-screening

**Service:** `RescreeningJob.java` (scheduled via `@Scheduled`)

**Cron Expression:** `0 0 2 * * *` (daily at 2:00 AM UTC)
- Configurable via `finguard.compliance.rescreen-cron`

**Process:**
1. Query all cases with `state = KYC_APPROVED` AND `aml_status = CLEARED`
2. For each case:
   - Call `ScreeningService.screenCase(caseId, trigger = RESCREEN)`
   - If new matches found → create new alerts
   - If new alerts → update `aml_status = REVIEW` (blocks payments until resolved)
3. Log results: `{rescreened: 150, newAlertsCreated: 3}`

**Use Case:** Watchlist updates (new sanctions, PEP additions) trigger re-checks of previously approved customers.

---

## Blockchain Integration

### Network Configuration

**Blockchain:** Polygon Amoy (Ethereum testnet sidechain)

**Chain Details:**
- **Chain ID:** 80002
- **Native Token:** MATIC (for gas)
- **Settlement Token:** Test USDC (tUSDC) - ERC-20 at `0x03Bf4CBB1995E6C0f7eA3c10d48d0D581e894E04`
- **Decimals:** 6 (1 USDC = 1,000,000 base units)
- **Block Time:** ~2 seconds
- **Block Explorer:** https://amoy.polygonscan.com/

**RPC Endpoints (5 fallbacks):**
1. `https://polygon-amoy-bor-rpc.publicnode.com` (primary)
2. `https://polygon-amoy.api.onfinality.io/public`
3. `https://polygon-amoy.gateway.tenderly.co`
4. `https://polygon-amoy.drpc.org`
5. `https://rpc-amoy.polygon.technology` (fallback)

**TokenService.java** automatically rotates to next RPC on HTTP timeout or JSON-RPC error.

### USDC Token Operations

**TokenService.java** - Web3j wrapper for ERC-20 operations

**Core Methods:**

#### `transfer(recipientAddress, amountBaseUnits)`
Sends USDC from treasury wallet to recipient.

**Parameters:**
- `recipientAddress` - 42-char hex address (e.g., `0x742d35...`)
- `amountBaseUnits` - Integer USDC amount (e.g., `1000000` = 1 USDC)

**Process:**
1. **Nonce management:**
   - Query pending nonce: `eth_getTransactionCount(treasuryAddress, "pending")`
   - Query confirmed nonce: `eth_getTransactionCount(treasuryAddress, "latest")`
   - If `pendingNonce > confirmedNonce` → stuck transactions detected → run nonce recovery
2. **Nonce recovery (if stuck):**
   - Send self-transfer with 0 value and high gas (250 Gwei tip, 750 Gwei max)
   - Wait up to 30 seconds for nonces to clear
   - Retry up to 3 times
3. **Gas pricing (EIP-1559):**
   - Query current base fee: `eth_gasPrice`
   - `maxPriorityFeePerGas` = 150 Gwei (incentive for fast inclusion)
   - `maxFeePerGas` = max(3 × baseFee, 650 Gwei) (dynamic with floor)
4. **Transaction construction:**
   - **To:** USDC token contract address
   - **Data:** `transfer(address,uint256)` ABI-encoded
   - **Gas limit:** 100,000 units (ERC-20 transfer)
   - **Chain ID:** 80002 (prevents replay on other chains)
5. **Signing:**
   - Sign with treasury private key (from `TREASURY_PRIVATE_KEY` env var)
   - EIP-1559 Type 2 transaction format
6. **Broadcast:**
   - `eth_sendRawTransaction(signedTx)`
   - Returns transaction hash (66-char with `0x` prefix)
7. **Error handling:**
   - Insufficient MATIC → throw `TREASURY_LOW` (need gas for tx)
   - Insufficient USDC → throw `TREASURY_LOW` (need tokens)
   - RPC timeout → rotate to next endpoint, retry
   - Nonce collision → retry with incremented nonce

**Return:** Transaction hash (e.g., `0xabc123...`)

#### `balanceOf(address)`
Queries USDC balance for any address.

**Process:**
1. Call `balanceOf(address)` on USDC contract (read-only, no gas)
2. Returns integer base units (e.g., `50000000` = 50 USDC)
3. Formats to decimal: `50000000 / 10^6 = 50.000000`

#### `rotateRpc()`
Switches to next RPC endpoint in fallback list (called on failure).

### Settlement Flow

**ChainSettlementService.java** - Payment → blockchain pipeline

**Entry Point:** `settlePaidPaymentAsync(paymentId)` - Called from `PaymentService` when mock payment approved

**Async Execution:** Method annotated `@Async` - runs in background thread pool, doesn't block HTTP response

**Flow:**

#### 1. Load Payment
- Query `payments` by ID
- Validate state = `PAID` (idempotent: skip if already `CONVERTING` or later)

#### 2. Allocate USDC
- **State:** `PAID` → `CONVERTING`
- **FX Conversion:**
  - Load `fx_quotes` by payment's `fx_quote_id`
  - Convert INR (paise) → USD: `amountUSD = amountPaise / 100 / inrPerUsd`
  - Convert USD → USDC: `usdcAmount = amountUSD` (1:1 peg)
  - Convert to base units: `usdcBaseUnits = usdcAmount × 10^6`
- **Create USDC Transaction Record:**
  - Insert into `usdc_transactions`:
    - `payment_id`, `usd_amount`, `usdc_amount`, `usdc_base_units`, `exchange_rate`
    - `token_address`, `network`, `chain_id`
    - `blockchain_status = PENDING`, `attempts = 0`
- **State:** `CONVERTING` → `USDC_ALLOCATED`

#### 3. Dispatch to Blockchain
- **KYC Check:** `KycGateway.requireApproved(userId)` - Throws if not KYC_APPROVED + AML CLEARED
- **Treasury Balance Check:** `TokenService.balanceOf(treasuryAddress)` - Throws `TREASURY_LOW` if insufficient
- **Send Transfer:**
  - `TokenService.transfer(walletAddress, usdcBaseUnits)`
  - Returns transaction hash
- **Update Records:**
  - `usdc_transactions`: `tx_hash`, `blockchain_status = SUBMITTED`, `attempts++`
  - `payments`: `status = CHAIN_SUBMITTED`, `updated_at`
- **Audit Log:** `kyc_audit_log` entry (links payment to KYC case)

**Error Handling:**
- **KYC not approved:** State → `FAILED`, reason: `KYC_REQUIRED`
- **Treasury low:** State → `CHAIN_FAILED`, reason: `TREASURY_LOW`
- **RPC timeout:** State → `CHAIN_FAILED`, reason: `CHAIN_RPC_ERROR`
- **Nonce stuck:** Auto-recovery, then retry (max 3 attempts)

### Transaction Receipt Polling

**ReceiptPoller.java** - Scheduled blockchain confirmation checker

**Trigger:** `@Scheduled(fixedDelay = 3000)` - Runs every 3 seconds

**Process:**

#### 1. Find Pending Transactions
Query `usdc_transactions` where:
- `blockchain_status = SUBMITTED`
- `tx_hash IS NOT NULL`
- `updated_at > NOW() - 3 minutes` (timeout threshold)

#### 2. Poll Receipts
For each pending transaction:
- Call `eth_getTransactionReceipt(txHash)` via Web3j
- **Receipt null:** Transaction not yet mined (continue waiting)
- **Receipt exists:** Parse status field

#### 3. Status Handling
- **Status = 0x1 (success):**
  - Update `usdc_transactions`: `blockchain_status = CONFIRMED`, `block_number`
  - Update `payments`: `status = COMPLETED`
  - Audit log: `PAYMENT_COMPLETED`
- **Status = 0x0 (reverted):**
  - Update `usdc_transactions`: `blockchain_status = FAILED`, `error_message = "Transaction reverted"`
  - Update `payments`: `status = CHAIN_FAILED`
  - Audit log: `PAYMENT_FAILED`
- **Timeout (>3 min):**
  - Same as reverted
  - Error message: `"Receipt not received within 3 minutes"`

#### 4. Recovery for Stuck Payments
Additionally polls for payments where:
- `status = PAID`
- `updated_at < NOW() - 5 seconds` (async settlement should have started)

If found → re-queue `ChainSettlementService.settlePaidPaymentAsync(paymentId)` (handles race conditions or async executor failures).

### Wallet Management

**WalletAndChainController.java** - Admin endpoints

**Balance Check:**
```bash
GET /api/wallet/balance?address=0x742d35Cc6634C0532925a3b844Bc9e7595f0bEb2
```

**Response:**
```json
{
  "address": "0x742d35Cc6634C0532925a3b844Bc9e7595f0bEb2",
  "balanceBaseUnits": "50000000",
  "usdcFormatted": "50.000000"
}
```

**Transaction Details:**
```bash
GET /api/usdc/transactions/{paymentId}
```

**Response:**
```json
{
  "txHash": "0xabc123...",
  "status": "CONFIRMED",
  "blockNumber": 12345678,
  "usdcAmount": "50.000000",
  "recipientAddress": "0x742d35...",
  "explorerUrl": "https://amoy.polygonscan.com/tx/0xabc123..."
}
```

**Manual Retry:**
```bash
POST /api/usdc/transactions/{paymentId}/retry
```

Retries failed blockchain transfer (max 3 attempts tracked in `usdc_transactions.attempts`).

---

## Configuration Reference

### application.yml Properties

Located in `src/main/resources/application.yml`:

```yaml
# Server Configuration
server:
  port: ${SERVER_PORT:8080}

# Database Configuration
spring:
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/finguard}
    username: ${POSTGRES_USER:finguard}
    password: ${POSTGRES_PASSWORD:change_me_local_only}
    driver-class-name: org.postgresql.Driver
  
  # JPA/Hibernate Configuration
  jpa:
    hibernate:
      ddl-auto: validate  # Flyway manages schema, Hibernate only validates
    show-sql: false
    properties:
      hibernate:
        dialect: org.hibernate.dialect.PostgreSQLDialect
        format_sql: true
  
  # Flyway Configuration
  flyway:
    enabled: true
    baseline-on-migrate: true
    locations: classpath:db/migration
  
  # Multipart File Upload
  servlet:
    multipart:
      max-file-size: 6MB      # Max single file size (KYC documents)
      max-request-size: 7MB   # Max total request size

# KYC & Compliance Configuration
finguard:
  compliance:
    # Document Storage
    storage-key: ${KYC_STORAGE_KEY:}  # Base64 32-byte AES key (REQUIRED)
    storage-dir: ${KYC_STORAGE_DIR:./data/kyc-docs}
    
    # OCR Configuration
    tessdata-path: ${TESSDATA_PATH:}  # Path to tessdata directory (REQUIRED for OCR)
    ocr-language: eng
    ocr-min-confidence: 65  # Minimum OCR confidence % (0-100)
    
    # Risk & Decision Configuration
    auto-approve-max-risk: LOW  # Highest risk level for auto-approval (LOW | MEDIUM)
    
    # AML Configuration
    high-risk-countries: KP,IR,MM  # FATF call-for-action (North Korea, Iran, Myanmar)
    elevated-countries: ""         # Medium-risk jurisdictions (comma-separated)
    aml-potential-threshold: 0.85  # Fuzzy match threshold for potential hit (0.0-1.0)
    aml-strong-threshold: 0.93     # Threshold for strong match (0.0-1.0)
    rescreen-cron: "0 0 2 * * *"   # Daily at 2:00 AM UTC
    seed-sample-watchlist: false   # Populate demo data on startup

# Payment Configuration
payment:
  mode: ${PAYMENT_MODE:MOCK_QR}
  min-inr-paise: ${PAYMENT_MIN_INR:10000}    # 100 INR (100 × 100 paise)
  max-inr-paise: ${PAYMENT_MAX_INR:10000000} # 100,000 INR
  public-base-url: ${PUBLIC_BASE_URL:http://localhost:5173}

# Foreign Exchange Configuration
fx:
  base-url: ${FX_BASE_URL:https://api.frankfurter.dev/v1}
  mode: ${FX_MODE:LIVE_ECB}  # LIVE_ECB | DEMO_FIXED
  fixed-inr-per-usd: ${FX_FIXED_INR_PER_USD:90.00}
  quote-ttl-seconds: ${FX_QUOTE_TTL_SECONDS:300}  # 5 minutes

# Blockchain Configuration
blockchain:
  chain-name: ${CHAIN_NAME:Polygon Amoy}
  chain-id: ${CHAIN_ID:80002}
  rpc-url: ${CHAIN_RPC_URL:https://polygon-amoy-bor-rpc.publicnode.com}
  explorer-tx-base: ${EXPLORER_TX_BASE:https://amoy.polygonscan.com/tx/}
  token-mode: ${TOKEN_MODE:MOCK_TUSDC}
  token-address: ${TOKEN_ADDRESS:0x03Bf4CBB1995E6C0f7eA3c10d48d0D581e894E04}
  treasury-private-key: ${TREASURY_PRIVATE_KEY:}  # TESTNET ONLY (REQUIRED)
  confirmations: ${CHAIN_CONFIRMATIONS:1}

# CORS Configuration
cors:
  allowed-origins: ${FINGUARD_CORS_ORIGINS:http://localhost:5173}

# JWT Configuration (Placeholder for Supabase integration)
jwt:
  secret: ${JWT_SECRET:finguard_local_dev_secret_key_minimum_32_characters_long}
  expiry-minutes: ${JWT_EXPIRY_MINUTES:60}
```

### Environment Variable Priority

Configuration sources (highest to lowest priority):
1. **Environment variables** (`.env` file or system env)
2. **application.yml** defaults
3. **Spring Boot defaults**

**Example:** If `.env` has `SERVER_PORT=9090`, it overrides `application.yml` default of `8080`.

---

## Running Tests

### Execute All Tests

```bash
cd backend
mvn test
```

### Test Coverage

**Current Test Structure:** <!-- TODO: verify -->
- Unit tests for core logic (risk scoring, name matching, validators)
- Integration tests for database operations (JPA repositories)
- Service layer tests with mocked dependencies

**Test Conventions:**
- Test classes: `*Test.java` (e.g., `RiskScorerTest.java`)
- Located in: `src/test/java/com/finguard/`
- Use JUnit 5, Mockito, Spring Boot Test

### Run Specific Test Class

```bash
mvn test -Dtest=RiskScorerTest
```

### Generate Test Coverage Report

```bash
mvn clean test jacoco:report

# View report at: target/site/jacoco/index.html
```

---

## Build & Deployment

### Build JAR

```bash
cd backend

# Clean build
mvn clean package

# Output: target/finguard-backend-0.0.1-SNAPSHOT.jar
```

### Run JAR

```bash
# Standard run
java -jar target/finguard-backend-0.0.1-SNAPSHOT.jar

# With profile
java -Dspring.profiles.active=devauth -jar target/finguard-backend-0.0.1-SNAPSHOT.jar

# With custom port
java -Dserver.port=9090 -jar target/finguard-backend-0.0.1-SNAPSHOT.jar
```

### Docker Deployment

**Dockerfile (example):**
```dockerfile
FROM eclipse-temurin:21-jre-alpine

# Install Tesseract OCR
RUN apk add --no-cache tesseract-ocr tesseract-ocr-data-eng

# Create app directory
WORKDIR /app

# Copy JAR
COPY target/finguard-backend-0.0.1-SNAPSHOT.jar app.jar

# Copy environment config
COPY .env .env

# Expose port
EXPOSE 8080

# Run application
ENTRYPOINT ["java", "-jar", "app.jar"]
```

**Build & Run:**
```bash
# Build JAR first
mvn clean package

# Build Docker image
docker build -t finguard-backend:latest .

# Run container
docker run -p 8080:8080 --env-file .env finguard-backend:latest
```

### Production Checklist

Before deploying to production:

- [ ] Generate new `KYC_STORAGE_KEY` (never use dev keys)
- [ ] Replace `TREASURY_PRIVATE_KEY` with mainnet wallet (or use production testnet)
- [ ] Update `CHAIN_RPC_URL` to production RPC (Infura, Alchemy, QuickNode)
- [ ] Configure production database credentials
- [ ] Enable Supabase JWT authentication (remove dev filter)
- [ ] Set up monitoring (Spring Actuator + Prometheus)
- [ ] Configure CORS for production frontend domain
- [ ] Set up SSL/TLS certificates (reverse proxy or Spring Boot HTTPS)
- [ ] Enable database backups (PostgreSQL pg_dump)
- [ ] Set up encrypted backup for `KYC_STORAGE_DIR`
- [ ] Configure log aggregation (ELK, Splunk, CloudWatch)
- [ ] Set up alerting for blockchain failures, treasury low balance
- [ ] Review and harden Spring Security config (re-enable `.authenticated()`)
- [ ] Perform security audit (OWASP dependency check, penetration testing)

---

## Additional Resources

- **Main README:** `../README.md` - Root-level project documentation
- **Investigation Report:** `.agents/tasks/investigation.md` - Detailed codebase analysis
- **Flyway Migrations:** `src/main/resources/db/migration/` - Database schema history
- **Spring Boot Docs:** https://docs.spring.io/spring-boot/docs/3.4.3/reference/
- **Web3j Docs:** https://docs.web3j.io/4.10.3/
- **Polygon Amoy Docs:** https://docs.polygon.technology/

---

**FinGuard Backend** - Built with Spring Boot for financial compliance and blockchain settlements.
