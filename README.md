# FinGuard

A production-grade financial compliance and blockchain payment platform for secure KYC verification, AML screening, and USDC settlements on Polygon Amoy.

---

## Overview

**FinGuard** is a comprehensive financial compliance platform that combines identity verification (KYC), anti-money laundering (AML) screening, and blockchain-based settlements. The system automates document verification using OCR technology, performs fuzzy watchlist matching against sanctions and PEP lists, and settles approved payments using USDC on the Polygon Amoy testnet.

**Key Capabilities:**
- **KYC Document Verification** - Upload identity documents (Passport, Aadhaar, PAN, etc.), extract text using Tesseract OCR, verify identity fields against applicant claims
- **AML Watchlist Screening** - Fuzzy name matching against sanctions, PEP, and adverse media lists with automated re-screening
- **Risk Scoring & Decision Engine** - Three-component risk algorithm (KYC + AML + overall) with configurable auto-approval thresholds
- **Blockchain Settlements** - ERC-20 USDC transfers on Polygon Amoy with EIP-1559 gas optimization and multi-RPC fallback
- **Mock Payment Gateway** - QR code-based UPI simulation for development and testing
- **Audit Trail** - Immutable compliance logs with encrypted document storage (AES-256-GCM)

---

## Architecture Diagram

```mermaid
graph TB
    subgraph Frontend
        UI[React 19 + Vite]
    end
    
    subgraph Backend["Spring Boot 3.4.3 (Java 21)"]
        API[REST API Layer]
        KYC[KYC Module]
        AML[AML Module]
        PAY[Payment Module]
        CHAIN[Blockchain Module]
        FX[FX Module]
    end
    
    subgraph External
        DB[(PostgreSQL)]
        OCR[Tesseract OCR]
        POLYGON[Polygon Amoy<br/>USDC ERC-20]
        FXAPI[Frankfurter API<br/>ECB Rates]
    end
    
    UI -->|HTTP/REST| API
    API --> KYC
    API --> AML
    API --> PAY
    API --> CHAIN
    API --> FX
    
    KYC -->|Flyway Migrations| DB
    KYC -->|Document Text Extraction| OCR
    AML -->|Watchlist Queries| DB
    PAY -->|Payment Records| DB
    CHAIN -->|USDC Transfers| POLYGON
    CHAIN -->|Transaction State| DB
    FX -->|Exchange Rates| FXAPI
    FX -->|Quote Cache| DB
```

---

## Technology Stack

| Component | Technology | Version |
|-----------|-----------|---------|
| **Backend Framework** | Spring Boot | 3.4.3 |
| **Language** | Java | 21 |
| **Build Tool** | Maven | 3.8+ |
| **Database** | PostgreSQL | 14+ |
| **Migration Tool** | Flyway | (managed by Spring Boot) |
| **Security** | Spring Security | (managed by Spring Boot) |
| **Blockchain Library** | Web3j | 4.10.3 |
| **OCR Engine** | Tesseract (via Tess4j) | 5.13.0 |
| **PDF Processing** | Apache PDFBox | 3.0.3 |
| **Frontend Framework** | React | 19.3.1 |
| **Frontend Build** | Vite | 8.3.6 |
| **Frontend Language** | TypeScript | 7.0.2 |
| **HTTP Client** | Axios | 1.21.1 |
| **Blockchain Network** | Polygon Amoy Testnet | Chain ID 80002 |
| **Token Standard** | ERC-20 (USDC) | 6 decimals |

---

## Prerequisites

Before running FinGuard locally, ensure you have:

1. **Java Development Kit (JDK) 21**
   - [OpenJDK 21](https://adoptium.net/) or [Oracle JDK 21](https://www.oracle.com/java/technologies/downloads/#java21)
   - Verify: `java -version`

2. **Apache Maven 3.8+**
   - [Download Maven](https://maven.apache.org/download.cgi)
   - Verify: `mvn -version`

3. **PostgreSQL 14+**
   - [Download PostgreSQL](https://www.postgresql.org/download/)
   - Running on default port 5432

4. **Tesseract OCR**
   - **Linux/WSL:** `sudo apt install tesseract-ocr tesseract-ocr-eng`
   - **macOS:** `brew install tesseract`
   - **Windows:** [Download installer](https://github.com/UB-Mannheim/tesseract/wiki)
   - Verify: `tesseract --version`
   - Note the path to `tessdata` directory (contains `eng.traineddata`)

5. **Node.js 18+ and npm**
   - [Download Node.js](https://nodejs.org/)
   - Verify: `node -v && npm -v`

6. **Git**
   - [Download Git](https://git-scm.com/downloads)
   - Verify: `git --version`

---

## Quick Start

### 1. Clone Repository

```bash
git clone <repository-url>
cd FinGuardRo
```

### 2. Database Setup

Create PostgreSQL database and user:

```bash
# Connect to PostgreSQL as superuser
psql -U postgres

# In psql shell, run:
CREATE DATABASE finguard;
CREATE USER finguard WITH PASSWORD 'change_me_local_only';
GRANT ALL PRIVILEGES ON DATABASE finguard TO finguard;

# Exit psql
\q
```

**PostgreSQL Authentication Note:** If you encounter authentication errors, ensure your `pg_hba.conf` allows password authentication. Change the method from `scram-sha-256` to `md5` for localhost connections, then restart PostgreSQL.

### 3. Configure Environment Variables

Copy the example environment file and fill in values:

```bash
# From project root
cp .env.example .env
```

Edit `.env` and configure the following **required** variables:

```bash
# Database Configuration
DB_URL=jdbc:postgresql://localhost:5432/finguard
POSTGRES_USER=finguard
POSTGRES_PASSWORD=change_me_local_only

# KYC Storage Encryption Key (REQUIRED - generate new key)
KYC_STORAGE_KEY=$(openssl rand -base64 32)

# KYC Document Storage Directory
KYC_STORAGE_DIR=./data/kyc-docs

# Tesseract OCR Path (adjust to your installation)
# Linux/WSL: /usr/share/tesseract-ocr/4.00/tessdata
# macOS: /usr/local/share/tessdata or /opt/homebrew/share/tessdata
# Windows: C:\Program Files\Tesseract-OCR\tessdata
TESSDATA_PATH=/usr/share/tesseract-ocr/4.00/tessdata

# Blockchain Configuration
CHAIN_RPC_URL=https://polygon-amoy.drpc.org
CHAIN_ID=80002
TOKEN_ADDRESS=0x03Bf4CBB1995E6C0f7eA3c10d48d0D581e894E04
TREASURY_PRIVATE_KEY=<your_testnet_private_key_here>

# Frontend Configuration
PUBLIC_BASE_URL=http://localhost:5173
FINGUARD_CORS_ORIGINS=http://localhost:5173
```

**Important:** 
- Generate a new `KYC_STORAGE_KEY` using `openssl rand -base64 32` - **never use the example value**
- For `TREASURY_PRIVATE_KEY`, export a testnet wallet's private key from MetaMask (do NOT use mainnet keys)
- Fund your treasury wallet with MATIC and test USDC from [Polygon Amoy Faucet](https://faucet.polygon.technology/)

### 4. Run Backend

```bash
cd backend

# Build the project
mvn clean package

# Run with dev authentication profile
mvn spring-boot:run -Dspring-boot.run.profiles=devauth

# Or run the JAR directly
java -jar target/finguard-backend-0.0.1-SNAPSHOT.jar
```

**Backend will start on:** http://localhost:8080

**First-run note:** Flyway will automatically create database tables from migration files on startup. Check logs for successful migration.

### 5. Run Frontend

Open a new terminal:

```bash
cd frontend

# Install dependencies (first time only)
npm install

# Start dev server
npm run dev
```

**Frontend will start on:** http://localhost:5173

**Access the application:** Open http://localhost:5173 in your browser.

### 6. Verify Setup

1. **Check backend logs** - Should show "Started FinGuardApplication in X seconds" with no errors
2. **Check database migrations** - Connect to PostgreSQL and run:
   ```sql
   SELECT version, description, installed_on FROM flyway_schema_history ORDER BY installed_rank;
   ```
   Should show 3 migrations: V1, V200, V300
3. **Test frontend** - Navigate to http://localhost:5173, page should load without console errors

---

## Environment Variables

Complete reference of environment variables (see `.env.example`):

| Variable | Description | Example Value |
|----------|-------------|---------------|
| **Database** |
| `DB_URL` | PostgreSQL JDBC connection string | `jdbc:postgresql://localhost:5432/finguard` |
| `POSTGRES_USER` | Database username | `finguard` |
| `POSTGRES_PASSWORD` | Database password | `change_me_local_only` |
| **Server** |
| `SERVER_PORT` | Backend HTTP port | `8080` |
| **KYC & Compliance** |
| `KYC_STORAGE_KEY` | Base64-encoded 32-byte AES encryption key | `<output of openssl rand -base64 32>` |
| `KYC_STORAGE_DIR` | Directory for encrypted document storage | `./data/kyc-docs` |
| `TESSDATA_PATH` | Path to Tesseract trained data directory | `/usr/share/tesseract-ocr/4.00/tessdata` |
| **Blockchain** |
| `CHAIN_RPC_URL` | Polygon Amoy RPC endpoint | `https://polygon-amoy.drpc.org` |
| `CHAIN_ID` | Blockchain chain ID | `80002` |
| `TOKEN_ADDRESS` | USDC token contract address | `0x03Bf4CBB1995E6C0f7eA3c10d48d0D581e894E04` |
| `TREASURY_PRIVATE_KEY` | Treasury wallet private key (testnet only!) | `<export from MetaMask testnet wallet>` |
| `CHAIN_CONFIRMATIONS` | Required block confirmations | `1` |
| **Payment** |
| `PAYMENT_MODE` | Payment gateway mode | `MOCK_QR` |
| `PUBLIC_BASE_URL` | Base URL for QR code links | `http://localhost:5173` |
| **FX Exchange** |
| `FX_BASE_URL` | Exchange rate API endpoint | `https://api.frankfurter.dev/v1` |
| `FX_MODE` | FX rate mode (LIVE_ECB or DEMO_FIXED) | `LIVE_ECB` |
| `FX_FIXED_INR_PER_USD` | Fixed exchange rate for demo mode | `90.00` |
| **CORS** |
| `FINGUARD_CORS_ORIGINS` | Comma-separated allowed origins | `http://localhost:5173` |
| **Auth (Dev Mode)** |
| `JWT_SECRET` | JWT signing secret (placeholder) | `finguard_local_dev_secret_key_minimum_32_characters_long` |

---

## Project Structure

```
FinGuardRo/
├── backend/                          # Spring Boot backend application
│   ├── src/main/java/com/finguard/
│   │   ├── blockchain/              # Polygon Amoy integration, USDC transfers
│   │   ├── payment/                 # Payment lifecycle, mock gateway
│   │   ├── fx/                      # Foreign exchange rates
│   │   ├── compliance/              # KYC and AML modules
│   │   │   ├── kyc/                # Document upload, OCR, verification
│   │   │   ├── aml/                # Watchlist screening, alerts
│   │   │   ├── core/               # Risk scoring, decision engine
│   │   │   └── infra/              # Encryption, storage, audit
│   │   ├── config/                  # Spring Security, CORS
│   │   └── common/                  # Shared utilities
│   ├── src/main/resources/
│   │   ├── db/migration/           # Flyway SQL migrations
│   │   └── application.yml         # Application configuration
│   └── pom.xml                     # Maven dependencies
├── frontend/                        # React + Vite frontend application
│   ├── src/
│   │   ├── components/             # React components
│   │   ├── App.tsx                 # Main application component
│   │   └── main.tsx                # React entry point
│   ├── package.json                # npm dependencies
│   └── vite.config.ts              # Vite configuration
├── data/                            # Runtime data directory
│   └── kyc-docs/                   # Encrypted document storage (created on first run)
├── contracts/                       # Smart contract files (if any)
├── .env.example                     # Environment variable template
└── README.md                        # This file
```

---

## Key Features

- **Identity Document Verification**
  - Supports Passport, Aadhaar, PAN, Driving Licence, Voter ID
  - Tesseract OCR text extraction with preprocessing (grayscale, contrast enhancement)
  - Automated field validation (name, DOB, document number format, expiry date)
  - Encrypted storage (AES-256-GCM) with HMAC fingerprinting for duplicate detection

- **AML Watchlist Screening**
  - Fuzzy name matching using Levenshtein distance algorithm
  - Multiple watchlist types: Sanctions, PEP (Politically Exposed Persons), Adverse Media
  - Date-of-birth confidence adjustment (±5% boost/penalty)
  - High-risk jurisdiction detection (FATF call-for-action countries)
  - Automated daily re-screening at 2:00 AM UTC

- **Risk Assessment & Auto-Approval**
  - Three-component risk scoring (KYC score, AML score, overall score 0-100)
  - Risk levels: LOW (<30), MEDIUM (30-59), HIGH (≥60)
  - Configurable auto-approval threshold (default: LOW risk only)
  - Combined decision engine routes cases to auto-approve, manual review, or rejection

- **Manual Review Workflow**
  - Back-office reviewer interface for case investigation
  - View encrypted documents (audit logged access)
  - OCR correction capability for low-confidence extractions
  - Alert investigation with notes, escalation, and resolution tracking

- **Blockchain Settlements**
  - ERC-20 USDC transfers on Polygon Amoy testnet
  - Multi-RPC fallback (5 endpoints with automatic rotation)
  - EIP-1559 gas optimization (priority tip 150 Gwei, dynamic max fee)
  - Stuck nonce recovery mechanism
  - Transaction receipt polling with 3-minute timeout
  - Retry logic (max 3 attempts) for failed transfers

- **Foreign Exchange Integration**
  - Live rates from Frankfurter API (European Central Bank data)
  - INR → USD → USDC conversion with 6-decimal precision
  - Quote caching with 5-minute TTL

- **Compliance Audit Trail**
  - Immutable audit log (UPDATE/DELETE operations blocked by trigger)
  - Tracks all KYC/AML actions with actor, timestamp, and detail JSON
  - Document access logging for regulatory compliance

---

## Data Flow

End-to-end KYC verification flow:

```mermaid
sequenceDiagram
    participant Customer
    participant Frontend
    participant Backend
    participant Tesseract
    participant DB
    participant AML
    participant Blockchain
    
    Customer->>Frontend: Fill KYC form + upload documents
    Frontend->>Backend: POST /api/kyc/application
    Frontend->>Backend: POST /api/kyc/documents (file upload)
    Backend->>DB: Store encrypted document
    
    Customer->>Frontend: Click Submit
    Frontend->>Backend: POST /api/kyc/submit
    Backend->>Backend: Validate completeness
    Backend->>Tesseract: Extract text from document
    Tesseract-->>Backend: OCR result + confidence
    Backend->>Backend: Extract fields (name, DOB, number)
    Backend->>Backend: Verify fields vs application
    Backend->>DB: Save OCR results
    
    Backend->>AML: Screen applicant name
    AML->>DB: Query watchlist_entries
    AML-->>Backend: Match results (score, severity)
    Backend->>DB: Create aml_alerts if hits found
    
    Backend->>Backend: Compute risk scores (KYC + AML)
    Backend->>Backend: Decision engine logic
    
    alt Auto-approved (LOW risk, no hits)
        Backend->>DB: Update case state = KYC_APPROVED
        Backend->>DB: Set aml_status = CLEARED
        Backend-->>Frontend: Status: Approved
    else Manual review required
        Backend->>DB: Update case state = MANUAL_REVIEW
        Backend-->>Frontend: Status: Under Review
        
        Note over Backend: Reviewer investigates
        Backend->>Backend: Reviewer approves case
        Backend->>DB: Update state = KYC_APPROVED
    end
    
    Customer->>Frontend: Create payment
    Frontend->>Backend: POST /api/payments
    Backend->>Backend: Check KYC approved + AML cleared
    Backend->>DB: Create payment record
    Backend-->>Frontend: Payment created with QR code
    
    Customer->>Frontend: Approve mock payment
    Frontend->>Backend: POST /api/mockpay/{token}/approve
    Backend->>DB: Update payment state = PAID
    Backend->>Backend: Async settlement starts
    Backend->>DB: Get FX quote (INR → USD)
    Backend->>Backend: Calculate USDC amount
    Backend->>Blockchain: Send ERC-20 transfer
    Blockchain-->>Backend: Transaction hash
    Backend->>DB: Update state = CHAIN_SUBMITTED
    
    loop Every 3 seconds
        Backend->>Blockchain: Poll for receipt
        Blockchain-->>Backend: Receipt (success/pending)
    end
    
    Backend->>DB: Update state = COMPLETED
    Backend-->>Frontend: Payment complete
```

---

## Troubleshooting

### PostgreSQL Authentication Fails

**Error:** `FATAL: password authentication failed for user "finguard"`

**Solution:**
1. Check `pg_hba.conf` file (location: `/etc/postgresql/14/main/pg_hba.conf` on Linux)
2. Find the line for local connections and change method from `scram-sha-256` to `md5`:
   ```
   # Before:
   host    all    all    127.0.0.1/32    scram-sha-256
   
   # After:
   host    all    all    127.0.0.1/32    md5
   ```
3. Restart PostgreSQL: `sudo systemctl restart postgresql`
4. Verify user password: `psql -U finguard -d finguard -h localhost`

### Tesseract Not Found

**Error:** `net.sourceforge.tess4j.TesseractException: Error initializing tesseract`

**Solution:**
1. Verify Tesseract is installed: `tesseract --version`
2. Find tessdata directory:
   - Linux: `dpkg -L tesseract-ocr-eng | grep tessdata`
   - macOS: `brew list tesseract | grep tessdata`
   - Windows: Check installation directory (default: `C:\Program Files\Tesseract-OCR\tessdata`)
3. Set `TESSDATA_PATH` in `.env` to the directory **containing** `eng.traineddata`
4. Restart backend

### Web3j / RPC Connection Issues

**Error:** `java.net.ConnectException: Connection timed out` or `Chain RPC call failed`

**Solution:**
1. Test RPC endpoint manually:
   ```bash
   curl -X POST https://polygon-amoy.drpc.org \
     -H "Content-Type: application/json" \
     -d '{"jsonrpc":"2.0","method":"eth_blockNumber","params":[],"id":1}'
   ```
2. If timeout, try alternative RPC:
   - `https://polygon-amoy-bor-rpc.publicnode.com`
   - `https://polygon-amoy.api.onfinality.io/public`
   - `https://polygon-amoy.gateway.tenderly.co`
3. Update `CHAIN_RPC_URL` in `.env`
4. Backend automatically rotates through 5 fallback RPCs on failure

### Port Conflicts

**Error:** `Port 8080 is already in use` or `Port 5173 is already in use`

**Solution:**
1. **Backend:** Change port in `.env`:
   ```bash
   SERVER_PORT=8081
   ```
2. **Frontend:** Vite will automatically try next available port, or specify in `vite.config.ts`
3. Update `PUBLIC_BASE_URL` and `FINGUARD_CORS_ORIGINS` to match new ports

### Treasury Wallet Insufficient Balance

**Error:** `TREASURY_LOW: Insufficient USDC balance`

**Solution:**
1. Check treasury wallet address (derived from `TREASURY_PRIVATE_KEY`)
2. Get testnet MATIC from [Polygon Faucet](https://faucet.polygon.technology/)
3. Get test USDC from [Polygon Amoy Faucet](https://faucet.polygon.technology/) (switch token to USDC)
4. Verify balance: 
   ```bash
   curl http://localhost:8080/api/wallet/balance?address=<your_treasury_address>
   ```

### Flyway Migration Fails

**Error:** `FlywayException: Validate failed: Migrations have failed validation`

**Solution:**
1. Check if database was manually modified
2. View migration status:
   ```sql
   SELECT * FROM flyway_schema_history;
   ```
3. If corrupted, drop database and recreate:
   ```sql
   DROP DATABASE finguard;
   CREATE DATABASE finguard;
   GRANT ALL PRIVILEGES ON DATABASE finguard TO finguard;
   ```
4. Restart backend (Flyway will re-run migrations)

### CORS Errors in Browser

**Error:** `Access to XMLHttpRequest at 'http://localhost:8080/api/...' has been blocked by CORS policy`

**Solution:**
1. Add your frontend origin to `FINGUARD_CORS_ORIGINS` in `.env`:
   ```bash
   FINGUARD_CORS_ORIGINS=http://localhost:5173,http://192.168.1.100:5173
   ```
2. For mobile testing on LAN, add your machine's IP address
3. Restart backend
4. Check CORS configuration in `backend/src/main/java/com/finguard/config/SecurityConfig.java`

---

## Contributing

Contributions are welcome! Please follow these guidelines:

1. **Fork the repository** and create a feature branch
2. **Write tests** for new features (see `backend/src/test/`)
3. **Follow existing code style** (Spring Boot conventions, React best practices)
4. **Update documentation** if adding new features or changing APIs
5. **Test locally** before submitting:
   - Backend: `mvn test`
   - Frontend: `npm run lint`
6. **Submit a pull request** with clear description of changes

**Code Style:**
- Java: Follow Spring Boot coding conventions
- TypeScript/React: Use functional components, hooks, TypeScript strict mode
- SQL: Use Flyway versioned migrations (never alter existing migrations)
- Commit messages: Use conventional commits (`feat:`, `fix:`, `chore:`, `docs:`, `refactor:`)

---

## License

<!-- TODO: Add license information -->

**Note:** This is a development/demo project using testnet infrastructure. Do NOT use testnet private keys or configuration in production environments.

---

## Support & Contact

For issues, questions, or feature requests:
- Open an issue on the project repository
- Review the investigation report at `backend/.agents/tasks/investigation.md`
- Check backend README at `backend/README.md` for detailed module documentation

---

**FinGuard** - Secure financial compliance for the blockchain era.
