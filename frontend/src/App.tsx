import React, { useEffect, useState } from 'react';
import { QRCodeSVG } from 'qrcode.react';

const DEFAULT_RECIPIENT = '0xB774B2443eBFDC942C8F7760Bf1f6cd54D47e3fA';

interface FxQuote {
  id: string;
  rate: number;
  source: string;
  expiresAt: string;
}

interface PaymentRecord {
  id: string;
  reference: string;
  status: string;
  amountInr: number;
  purpose: string;
  walletAddress: string;
  qr?: { payload: string; expiresAt: string };
  createdAt: string;
  paidAt?: string;
}

interface TxDetails {
  txHash?: string;
  usdcAmount?: number;
  exchangeRate?: number;
  blockchainStatus?: string;
  blockNumber?: number;
  error?: string;
}

export function App() {
  const path = window.location.pathname;
  if (path.startsWith('/pay/mock/')) {
    const token = path.replace('/pay/mock/', '').split('/')[0];
    return <PhonePeMobileScreen token={token} />;
  }
  return <MainPaymentApp />;
}

/* ============================================================================
   1. MAIN PAYMENT APP (Clean, Simple Balance + Send + Live Tracking)
   ============================================================================ */
function MainPaymentApp() {
  const [tab, setTab] = useState<'send' | 'history'>('send');
  const [balance, setBalance] = useState<string>('0.00');
  const [loadingBalance, setLoadingBalance] = useState<boolean>(false);

  // Send Form State
  const [amountInr, setAmountInr] = useState<string>('10000');
  const [purpose, setPurpose] = useState<string>('Tuition & Living Support');
  const [recipient, setRecipient] = useState<string>(DEFAULT_RECIPIENT);
  const [quote, setQuote] = useState<FxQuote | null>(null);
  const [submitting, setSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string>('');

  // Active Payment & History State
  const [activePayment, setActivePayment] = useState<PaymentRecord | null>(null);
  const [activeTx, setActiveTx] = useState<TxDetails | null>(null);
  const [payments, setPayments] = useState<PaymentRecord[]>([]);
  const [lanIp, setLanIp] = useState<string>('');

  // Fetch live wallet balance
  const fetchBalance = async (addr = recipient) => {
    if (!addr || !addr.startsWith('0x') || addr.length !== 42) return;
    setLoadingBalance(true);
    try {
      const res = await fetch(`/api/wallet/balance?address=${addr}`);
      if (res.ok) {
        const data = await res.json();
        setBalance(Number(data.balanceUsdc || 0).toFixed(2));
      }
    } catch {
      // ignore transient network errors
    } finally {
      setLoadingBalance(false);
    }
  };

  // Fetch live FX quote
  const fetchQuote = async (inr = amountInr || '10000') => {
    try {
      const res = await fetch(`/api/fx/quote?amountInr=${encodeURIComponent(inr)}`);
      if (res.ok) {
        const raw = await res.json();
        const data = raw.quote || raw;
        const normalized: FxQuote = {
          id: data.id || data.quoteId,
          rate: Number(data.rate ?? data.inrPerUsd),
          source: data.source,
          expiresAt: data.expiresAt || data.validUntil,
        };
        setQuote(normalized);
        return normalized;
      }
    } catch {
      // ignore transient network errors
    }
    return null;
  };

  const generateIdempotencyKey = () => {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID();
    }
    return 'req-' + Date.now() + '-' + Math.random().toString(36).slice(2, 10);
  };

  const handleCreatePayment = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg('');
    setSubmitting(true);
    try {
      let currentQuote = quote;
      if (!currentQuote || !currentQuote.id) {
        currentQuote = await fetchQuote(amountInr);
        if (!currentQuote || !currentQuote.id) {
          throw new Error('Could not fetch FX quote');
        }
      }

      const res = await fetch('/api/payments', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Idempotency-Key': generateIdempotencyKey(),
        },
        body: JSON.stringify({
          amountInr: Number(amountInr),
          purpose,
          walletAddress: recipient.trim(),
          method: 'MOCK_QR',
          quoteId: currentQuote!.id,
        }),
      });

      if (!res.ok) {
        const err = await res.json().catch(() => ({}));
        throw new Error(err.message || err.error || `Server error (${res.status})`);
      }

      const created: PaymentRecord = await res.json();
      setActivePayment(created);
      setActiveTx(null);
      fetchHistory();
    } catch (err: any) {
      setErrorMsg(err.message || 'Could not initiate payment');
    } finally {
      setSubmitting(false);
    }
  };

  // Fetch payment history
  const fetchHistory = async () => {
    try {
      const res = await fetch('/api/payments');
      if (res.ok) {
        const data = await res.json();
        setPayments(data);
      }
    } catch {
      // ignore
    }
  };

  useEffect(() => {
    fetchBalance(DEFAULT_RECIPIENT);
    fetchQuote();
    fetchHistory();
    fetch('/api/payments/mock/host-info')
      .then((res) => (res.ok ? res.json() : null))
      .then((data) => {
        if (data?.lanIp) setLanIp(data.lanIp);
      })
      .catch(() => {});
  }, []);

  // Poll active payment status every 2.5s
  useEffect(() => {
    if (!activePayment) return;
    const interval = setInterval(async () => {
      try {
        const res = await fetch(`/api/payments/${activePayment.id}`);
        if (res.ok) {
          const updated: PaymentRecord = await res.json();
          setActivePayment(updated);
          if (['CHAIN_SUBMITTED', 'COMPLETED', 'CHAIN_FAILED'].includes(updated.status)) {
            const txRes = await fetch(`/api/usdc/transactions/${updated.id}`);
            if (txRes.ok) {
              const txJson = await txRes.json();
              setActiveTx(txJson.transaction || txJson);
            }
          }
          if (updated.status === 'COMPLETED') {
            fetchBalance(updated.walletAddress);
            fetchHistory();
          }
        }
      } catch {
        // ignore
      }
    }, 2500);
    return () => clearInterval(interval);
  }, [activePayment]);

  // Resolve relative /pay/mock/<token> for laptop new-tab vs phone Wi-Fi QR
  const resolvePayPath = (rawPayload?: string) => {
    if (!rawPayload) return '';
    if (rawPayload.startsWith('/')) return rawPayload;
    try {
      const parsed = new URL(rawPayload);
      return parsed.pathname + parsed.search;
    } catch {
      return rawPayload.startsWith('http') ? rawPayload : `/${rawPayload}`;
    }
  };

  const getLaptopPaymentUrl = (rawPayload?: string) => {
    const payPath = resolvePayPath(rawPayload);
    if (!payPath) return '';
    if (payPath.startsWith('http')) return payPath;
    return `${window.location.origin}${payPath}`;
  };

  const getMobileQrUrl = (rawPayload?: string) => {
    const payPath = resolvePayPath(rawPayload);
    if (!payPath) return '';
    if (payPath.startsWith('http')) return payPath;
    const isLoopback =
      window.location.hostname === 'localhost' || window.location.hostname === '127.0.0.1';
    if (isLoopback && lanIp) {
      const port = window.location.port ? `:${window.location.port}` : ':5173';
      return `${window.location.protocol}//${lanIp}${port}${payPath}`;
    }
    return `${window.location.origin}${payPath}`;
  };

  const estimatedUsdc =
    quote && Number(amountInr) > 0 ? (Number(amountInr) / quote.rate).toFixed(2) : '0.00';

  return (
    <div style={styles.page}>
      {/* Top Navigation Bar */}
      <header style={styles.navbar}>
        <div style={styles.navInner}>
          <div style={styles.brand}>
            <div style={styles.brandLogo}>F</div>
            <span style={styles.brandName}>FinGuard Pay</span>
          </div>
          <nav style={styles.navTabs}>
            <button
              onClick={() => {
                setTab('send');
                setActivePayment(null);
              }}
              style={tab === 'send' ? styles.navTabActive : styles.navTab}
            >
              Send Money
            </button>
            <button
              onClick={() => {
                setTab('history');
                fetchHistory();
              }}
              style={tab === 'history' ? styles.navTabActive : styles.navTab}
            >
              Activity
            </button>
          </nav>
        </div>
      </header>

      <main style={styles.container}>
        {/* Wallet Balance Banner */}
        <section style={styles.balanceCard}>
          <div>
            <div style={styles.balanceLabel}>Recipient Wallet Balance</div>
            <div style={styles.balanceAmount}>
              ${balance} <span style={styles.balanceCurrency}>USDC</span>
            </div>
            <div style={styles.balanceAddress}>
              {recipient.slice(0, 8)}...{recipient.slice(-6)}
            </div>
          </div>
          <button
            onClick={() => fetchBalance(recipient)}
            style={styles.refreshBtn}
            disabled={loadingBalance}
          >
            {loadingBalance ? 'Updating...' : '↻ Refresh'}
          </button>
        </section>

        {/* TAB 1: SEND MONEY OR LIVE TRACKER */}
        {tab === 'send' && !activePayment && (
          <form onSubmit={handleCreatePayment} style={styles.card}>
            <div style={styles.cardHeader}>
              <h2 style={styles.cardTitle}>Send International Transfer</h2>
              <span style={styles.verifiedBadge}>✓ KYC Verified</span>
            </div>

            {errorMsg && <div style={styles.errorBanner}>{errorMsg}</div>}

            {/* Amount Input */}
            <div style={styles.fieldGroup}>
              <label style={styles.label}>You Send (INR)</label>
              <div style={styles.amountInputWrap}>
                <span style={styles.currencyPrefix}>₹</span>
                <input
                  type="number"
                  min={100}
                  max={100000}
                  value={amountInr}
                  onChange={(e) => setAmountInr(e.target.value)}
                  style={styles.amountInput}
                  required
                />
              </div>
              <div style={styles.quickAmounts}>
                {['500', '2500', '10000', '25000'].map((preset) => (
                  <button
                    type="button"
                    key={preset}
                    onClick={() => setAmountInr(preset)}
                    style={amountInr === preset ? styles.presetBtnActive : styles.presetBtn}
                  >
                    ₹{Number(preset).toLocaleString('en-IN')}
                  </button>
                ))}
              </div>
            </div>

            {/* Conversion Summary Box */}
            <div style={styles.rateBox}>
              <div style={styles.rateRow}>
                <span style={styles.rateLabel}>Live Exchange Rate</span>
                <span style={styles.rateValue}>
                  {quote ? `1 USD = ₹${quote.rate}` : 'Loading rate...'}
                </span>
              </div>
              <div style={styles.rateRow}>
                <span style={styles.rateLabel}>Transfer Fee</span>
                <span style={{ color: '#059669', fontWeight: 600 }}>₹0 (Free)</span>
              </div>
              <div style={styles.divider} />
              <div style={styles.rateRow}>
                <span style={{ fontWeight: 600, color: '#111827' }}>Recipient Gets</span>
                <span style={styles.receiveAmount}>${estimatedUsdc} USDC</span>
              </div>
            </div>

            {/* Recipient Wallet */}
            <div style={styles.fieldGroup}>
              <label style={styles.label}>Recipient Wallet Address</label>
              <input
                type="text"
                value={recipient}
                onChange={(e) => setRecipient(e.target.value)}
                onBlur={() => fetchBalance(recipient)}
                style={styles.textInput}
                placeholder="0x..."
                required
              />
            </div>

            {/* Purpose */}
            <div style={styles.fieldGroup}>
              <label style={styles.label}>Purpose of Transfer</label>
              <select
                value={purpose}
                onChange={(e) => setPurpose(e.target.value)}
                style={styles.textInput}
              >
                <option value="Tuition & Living Support">Tuition & Living Support</option>
                <option value="Family Maintenance">Family Maintenance</option>
                <option value="Medical Expenses">Medical Expenses</option>
                <option value="Freelance & Services">Freelance & Services</option>
              </select>
            </div>

            <button type="submit" disabled={submitting} style={styles.primaryBtn}>
              {submitting ? 'Preparing QR...' : `Continue to Pay ₹${Number(amountInr || 0).toLocaleString('en-IN')}`}
            </button>
          </form>
        )}

        {/* LIVE PAYMENT QR & STATUS TRACKER */}
        {tab === 'send' && activePayment && (
          <div style={styles.card}>
            <div style={styles.cardHeader}>
              <div>
                <div style={{ fontSize: 13, color: '#6b7280' }}>Reference {activePayment.reference}</div>
                <h2 style={styles.cardTitle}>
                  ₹{Number(activePayment.amountInr).toLocaleString('en-IN')}
                </h2>
              </div>
              <StatusPill status={activePayment.status} />
            </div>

            {activePayment.status === 'AWAITING_PAYMENT' && activePayment.qr?.payload && (
              <div style={styles.qrSection}>
                <p style={styles.qrInstruction}>
                  Scan with your phone camera to pay via UPI PIN
                </p>
                <div style={styles.qrFrame}>
                  <QRCodeSVG
                    value={getMobileQrUrl(activePayment.qr.payload)}
                    size={210}
                    level="M"
                  />
                </div>
                <a
                  href={getLaptopPaymentUrl(activePayment.qr.payload)}
                  target="_blank"
                  rel="noreferrer"
                  style={styles.mobileLink}
                >
                  Open Mobile Payment Screen ↗
                </a>
              </div>
            )}

            {/* Simple 4-Step Progress Tracker */}
            <div style={styles.stepsBox}>
              <StepRow
                done={true}
                active={activePayment.status === 'AWAITING_PAYMENT'}
                title="Payment Request Created"
                subtitle="Exchange rate locked"
              />
              <StepRow
                done={['PAID', 'USDC_ALLOCATED', 'CHAIN_SUBMITTED', 'COMPLETED'].includes(activePayment.status)}
                active={false}
                title="INR Payment Authorized"
                subtitle="Verified via mobile PIN"
              />
              <StepRow
                done={['CHAIN_SUBMITTED', 'COMPLETED'].includes(activePayment.status)}
                active={['PAID', 'USDC_ALLOCATED'].includes(activePayment.status)}
                title="USDC Settlement Dispatched"
                subtitle={activeTx?.usdcAmount ? `$${activeTx.usdcAmount} USDC sent` : 'Converting INR to USDC'}
              />
              <StepRow
                done={activePayment.status === 'COMPLETED'}
                active={activePayment.status === 'CHAIN_SUBMITTED'}
                title="Delivered to Recipient Wallet"
                subtitle={
                  activePayment.status === 'COMPLETED'
                    ? 'Funds available immediately'
                    : 'Confirming transfer...'
                }
              />
            </div>

            {activeTx?.txHash && (
              <div style={styles.receiptBox}>
                <div style={{ fontSize: 13, color: '#374151', marginBottom: 6 }}>
                  <strong>Transaction Receipt:</strong>{' '}
                  <span style={{ fontFamily: 'monospace' }}>
                    {activeTx.txHash.slice(0, 12)}...{activeTx.txHash.slice(-8)}
                  </span>
                </div>
                <a
                  href={`https://amoy.polygonscan.com/tx/${activeTx.txHash}`}
                  target="_blank"
                  rel="noreferrer"
                  style={styles.mobileLink}
                >
                  View Official Settlement Receipt ↗
                </a>
              </div>
            )}

            <button
              onClick={() => {
                setActivePayment(null);
                setActiveTx(null);
              }}
              style={styles.secondaryBtn}
            >
              ← Make Another Transfer
            </button>
          </div>
        )}

        {/* TAB 2: ACTIVITY / HISTORY */}
        {tab === 'history' && (
          <div style={styles.card}>
            <div style={styles.cardHeader}>
              <h2 style={styles.cardTitle}>Recent Transfers</h2>
              <button onClick={fetchHistory} style={styles.refreshBtnDark}>
                Refresh
              </button>
            </div>
            {payments.length === 0 ? (
              <p style={{ color: '#6b7280', textAlign: 'center', padding: '24px 0' }}>
                No transfers yet.
              </p>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
                {payments.map((p) => (
                  <div
                    key={p.id}
                    onClick={() => {
                      setActivePayment(p);
                      setTab('send');
                    }}
                    style={styles.historyRow}
                  >
                    <div>
                      <div style={{ fontWeight: 600, color: '#111827' }}>
                        ₹{Number(p.amountInr).toLocaleString('en-IN')}
                      </div>
                      <div style={{ fontSize: 13, color: '#6b7280' }}>
                        {p.purpose} • {p.reference}
                      </div>
                    </div>
                    <StatusPill status={p.status} />
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </main>
    </div>
  );
}

/* ============================================================================
   2. PHONEPE-STYLE MOBILE PAYMENT & 4-DIGIT UPI PIN SCREEN
   ============================================================================ */
function PhonePeMobileScreen({ token }: { token: string }) {
  const [payment, setPayment] = useState<PaymentRecord | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [step, setStep] = useState<'review' | 'pin' | 'processing' | 'success'>('review');
  const [pin, setPin] = useState<string>('');
  const [error, setError] = useState<string>('');

  useEffect(() => {
    fetch(`/api/payments/mock/${token}`)
      .then(async (res) => {
        if (!res.ok) throw new Error('Payment link expired or already completed');
        return res.json();
      })
      .then((data) => {
        setPayment(data);
        setLoading(false);
      })
      .catch((err) => {
        setError(err.message);
        setLoading(false);
      });
  }, [token]);

  const handleDigit = (digit: string) => {
    if (pin.length < 4) {
      setPin((prev) => prev + digit);
      setError('');
    }
  };

  const handleBackspace = () => {
    setPin((prev) => prev.slice(0, -1));
  };

  const handleSubmitPin = async () => {
    if (pin.length !== 4) {
      setError('Please enter your 4-digit UPI PIN');
      return;
    }
    setStep('processing');
    try {
      const res = await fetch(`/api/payments/mock/${token}/approve`, {
        method: 'POST',
      });
      if (!res.ok) {
        const err = await res.json().catch(() => ({}));
        throw new Error(err.message || 'Payment authorization failed');
      }
      setStep('success');
    } catch (err: any) {
      setError(err.message || 'Payment failed');
      setStep('pin');
      setPin('');
    }
  };

  if (loading) {
    return (
      <div style={phoneStyles.screen}>
        <div style={phoneStyles.centerBox}>Loading payment details...</div>
      </div>
    );
  }

  if (error && !payment) {
    return (
      <div style={phoneStyles.screen}>
        <div style={phoneStyles.header}>
          <span style={{ fontWeight: 700, fontSize: 18 }}>UPI Payment</span>
        </div>
        <div style={phoneStyles.centerBox}>
          <div style={{ fontSize: 40, marginBottom: 12 }}>⚠️</div>
          <div style={{ fontWeight: 600, color: '#111827', marginBottom: 6 }}>{error}</div>
          <div style={{ fontSize: 13, color: '#6b7280' }}>
            Please generate a fresh payment QR code.
          </div>
        </div>
      </div>
    );
  }

  return (
    <div style={phoneStyles.screen}>
      {/* PhonePe-Style Purple Header */}
      <div style={phoneStyles.header}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
          <div style={phoneStyles.avatar}>FG</div>
          <div>
            <div style={{ fontWeight: 700, fontSize: 16 }}>FinGuard Global Remittance</div>
            <div style={{ fontSize: 12, opacity: 0.85 }}>finguard.pay@okicici • Verified Merchant</div>
          </div>
        </div>
      </div>

      {/* STEP 1: REVIEW PAYMENT */}
      {step === 'review' && payment && (
        <div style={phoneStyles.body}>
          <div style={phoneStyles.amountCard}>
            <div style={{ fontSize: 13, color: '#6b7280', marginBottom: 4 }}>Amount Payable</div>
            <div style={{ fontSize: 36, fontWeight: 800, color: '#111827' }}>
              ₹{Number(payment.amountInr).toLocaleString('en-IN')}
            </div>
            <div style={phoneStyles.purposeTag}>{payment.purpose}</div>
          </div>

          <div style={phoneStyles.bankCard}>
            <div style={{ fontSize: 12, color: '#6b7280', marginBottom: 8, fontWeight: 600 }}>
              PAYING FROM
            </div>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                <div style={phoneStyles.bankIcon}>SBI</div>
                <div>
                  <div style={{ fontWeight: 700, color: '#111827', fontSize: 15 }}>
                    State Bank of India
                  </div>
                  <div style={{ fontSize: 13, color: '#6b7280' }}>Savings •••• 4821</div>
                </div>
              </div>
              <span style={{ color: '#5f259f', fontWeight: 700, fontSize: 13 }}>UPI</span>
            </div>
          </div>

          <div style={{ marginTop: 'auto', paddingTop: 20 }}>
            <button onClick={() => setStep('pin')} style={phoneStyles.payBtn}>
              Proceed to Pay ₹{Number(payment.amountInr).toLocaleString('en-IN')}
            </button>
          </div>
        </div>
      )}

      {/* STEP 2: 4-DIGIT UPI PIN ENTRY */}
      {step === 'pin' && payment && (
        <div style={phoneStyles.pinContainer}>
          <div style={phoneStyles.pinTopBar}>
            <div>
              <div style={{ fontSize: 12, color: '#6b7280' }}>State Bank of India •••• 4821</div>
              <div style={{ fontWeight: 700, fontSize: 15, color: '#111827' }}>
                Sending ₹{Number(payment.amountInr).toLocaleString('en-IN')}
              </div>
            </div>
            <span style={{ fontWeight: 800, color: '#5f259f', fontSize: 14 }}>UPI</span>
          </div>

          <div style={phoneStyles.pinPromptArea}>
            <div style={{ fontSize: 15, fontWeight: 600, color: '#111827', marginBottom: 18 }}>
              ENTER 4-DIGIT UPI PIN
            </div>

            <div style={phoneStyles.pinDotsRow}>
              {[0, 1, 2, 3].map((idx) => (
                <div
                  key={idx}
                  style={{
                    ...phoneStyles.pinBox,
                    borderColor: pin.length === idx ? '#5f259f' : '#d1d5db',
                  }}
                >
                  {pin[idx] ? '●' : ''}
                </div>
              ))}
            </div>

            {error && (
              <div style={{ color: '#dc2626', fontSize: 13, marginTop: 12, fontWeight: 500 }}>
                {error}
              </div>
            )}

            <div style={phoneStyles.securityNote}>
              🔒 UPI PIN keeps your account secure. Enter any 4 digits to authorize.
            </div>
          </div>

          {/* Numeric Keypad */}
          <div style={phoneStyles.keypad}>
            {['1', '2', '3', '4', '5', '6', '7', '8', '9'].map((digit) => (
              <button
                key={digit}
                type="button"
                onClick={() => handleDigit(digit)}
                style={phoneStyles.keyBtn}
              >
                {digit}
              </button>
            ))}
            <button type="button" onClick={handleBackspace} style={phoneStyles.keyBtn}>
              ⌫
            </button>
            <button type="button" onClick={() => handleDigit('0')} style={phoneStyles.keyBtn}>
              0
            </button>
            <button
              type="button"
              onClick={handleSubmitPin}
              style={{
                ...phoneStyles.keyBtn,
                backgroundColor: pin.length === 4 ? '#5f259f' : '#e5e7eb',
                color: pin.length === 4 ? '#ffffff' : '#9ca3af',
              }}
            >
              ✓
            </button>
          </div>
        </div>
      )}

      {/* STEP 3: PROCESSING */}
      {step === 'processing' && (
        <div style={phoneStyles.centerBox}>
          <div style={phoneStyles.spinner} />
          <div style={{ fontWeight: 700, fontSize: 18, color: '#111827', marginTop: 16 }}>
            Processing Payment...
          </div>
          <div style={{ fontSize: 13, color: '#6b7280', marginTop: 4 }}>
            Authorizing with your bank
          </div>
        </div>
      )}

      {/* STEP 4: SUCCESS */}
      {step === 'success' && payment && (
        <div style={phoneStyles.successScreen}>
          <div style={phoneStyles.checkCircle}>✓</div>
          <div style={{ fontSize: 22, fontWeight: 800, color: '#ffffff', marginTop: 16 }}>
            Payment of ₹{Number(payment.amountInr).toLocaleString('en-IN')} Successful
          </div>
          <div style={{ fontSize: 14, color: 'rgba(255,255,255,0.85)', marginTop: 6 }}>
            Paid to FinGuard Global Remittance
          </div>
          <div style={phoneStyles.successCard}>
            <div style={{ fontSize: 12, color: '#6b7280' }}>Reference ID</div>
            <div style={{ fontWeight: 700, color: '#111827', marginTop: 2 }}>
              {payment.reference}
            </div>
            <div style={{ fontSize: 12, color: '#059669', marginTop: 10, fontWeight: 600 }}>
              ● International USDC settlement started
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

/* ============================================================================
   HELPER COMPONENTS
   ============================================================================ */
function StatusPill({ status }: { status: string }) {
  const map: Record<string, { bg: string; fg: string; label: string }> = {
    AWAITING_PAYMENT: { bg: '#fef3c7', fg: '#92400e', label: 'Awaiting Scan' },
    PAID: { bg: '#dbeafe', fg: '#1e40af', label: 'Authorized' },
    USDC_ALLOCATED: { bg: '#dbeafe', fg: '#1e40af', label: 'Converting' },
    CHAIN_SUBMITTED: { bg: '#e0e7ff', fg: '#3730a3', label: 'Sending USDC' },
    COMPLETED: { bg: '#d1fae5', fg: '#065f46', label: 'Delivered' },
    CHAIN_FAILED: { bg: '#fee2e2', fg: '#991b1b', label: 'Delayed' },
  };
  const s = map[status] || { bg: '#f3f4f6', fg: '#374151', label: status };
  return (
    <span
      style={{
        backgroundColor: s.bg,
        color: s.fg,
        padding: '4px 12px',
        borderRadius: 999,
        fontSize: 12,
        fontWeight: 700,
      }}
    >
      {s.label}
    </span>
  );
}

function StepRow({
  done,
  active,
  title,
  subtitle,
}: {
  done: boolean;
  active: boolean;
  title: string;
  subtitle: string;
}) {
  return (
    <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
      <div
        style={{
          width: 26,
          height: 26,
          borderRadius: '50%',
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          fontSize: 13,
          fontWeight: 700,
          backgroundColor: done ? '#10b981' : active ? '#5f259f' : '#e5e7eb',
          color: done || active ? '#ffffff' : '#6b7280',
        }}
      >
        {done ? '✓' : active ? '•' : ''}
      </div>
      <div>
        <div style={{ fontWeight: 600, fontSize: 14, color: '#111827' }}>{title}</div>
        <div style={{ fontSize: 12, color: '#6b7280' }}>{subtitle}</div>
      </div>
    </div>
  );
}

/* ============================================================================
   CLEAN FINTECH STYLES
   ============================================================================ */
const styles: Record<string, React.CSSProperties> = {
  page: {
    minHeight: '100vh',
    backgroundColor: '#f4f5f7',
    fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif',
    color: '#111827',
  },
  navbar: {
    backgroundColor: '#ffffff',
    borderBottom: '1px solid #e5e7eb',
    padding: '14px 20px',
  },
  navInner: {
    maxWidth: 540,
    margin: '0 auto',
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  brand: { display: 'flex', alignItems: 'center', gap: 10 },
  brandLogo: {
    width: 32,
    height: 32,
    borderRadius: 8,
    backgroundColor: '#5f259f',
    color: '#ffffff',
    fontWeight: 800,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    fontSize: 18,
  },
  brandName: { fontWeight: 700, fontSize: 18, color: '#111827' },
  navTabs: { display: 'flex', gap: 8 },
  navTab: {
    border: 'none',
    background: 'transparent',
    padding: '6px 12px',
    borderRadius: 8,
    fontSize: 14,
    fontWeight: 600,
    color: '#6b7280',
    cursor: 'pointer',
  },
  navTabActive: {
    border: 'none',
    background: '#f3e8ff',
    padding: '6px 12px',
    borderRadius: 8,
    fontSize: 14,
    fontWeight: 700,
    color: '#5f259f',
    cursor: 'pointer',
  },
  container: {
    maxWidth: 540,
    margin: '24px auto',
    padding: '0 16px 40px',
    display: 'flex',
    flexDirection: 'column',
    gap: 16,
  },
  balanceCard: {
    background: 'linear-gradient(135deg, #5f259f 0%, #3b136b 100%)',
    borderRadius: 16,
    padding: '20px 22px',
    color: '#ffffff',
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
    boxShadow: '0 8px 20px rgba(95, 37, 159, 0.18)',
  },
  balanceLabel: { fontSize: 13, opacity: 0.85, fontWeight: 500 },
  balanceAmount: { fontSize: 30, fontWeight: 800, marginTop: 4, letterSpacing: '-0.5px' },
  balanceCurrency: { fontSize: 15, fontWeight: 600, opacity: 0.9 },
  balanceAddress: { fontSize: 12, opacity: 0.75, fontFamily: 'monospace', marginTop: 4 },
  refreshBtn: {
    backgroundColor: 'rgba(255,255,255,0.16)',
    color: '#ffffff',
    border: 'none',
    borderRadius: 10,
    padding: '8px 14px',
    fontSize: 13,
    fontWeight: 600,
    cursor: 'pointer',
  },
  refreshBtnDark: {
    backgroundColor: '#f3f4f6',
    color: '#374151',
    border: 'none',
    borderRadius: 8,
    padding: '6px 12px',
    fontSize: 13,
    fontWeight: 600,
    cursor: 'pointer',
  },
  card: {
    backgroundColor: '#ffffff',
    borderRadius: 16,
    padding: 22,
    boxShadow: '0 2px 10px rgba(0,0,0,0.04)',
    border: '1px solid #e5e7eb',
  },
  cardHeader: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 18,
  },
  cardTitle: { margin: 0, fontSize: 18, fontWeight: 700, color: '#111827' },
  verifiedBadge: {
    backgroundColor: '#ecfdf5',
    color: '#047857',
    fontSize: 12,
    fontWeight: 700,
    padding: '4px 10px',
    borderRadius: 999,
  },
  errorBanner: {
    backgroundColor: '#fef2f2',
    color: '#b91c1c',
    padding: '10px 14px',
    borderRadius: 10,
    fontSize: 13,
    marginBottom: 14,
  },
  fieldGroup: { marginBottom: 16 },
  label: { display: 'block', fontSize: 13, fontWeight: 600, color: '#374151', marginBottom: 6 },
  amountInputWrap: {
    display: 'flex',
    alignItems: 'center',
    border: '1.5px solid #d1d5db',
    borderRadius: 12,
    padding: '4px 14px',
    backgroundColor: '#ffffff',
  },
  currencyPrefix: { fontSize: 22, fontWeight: 700, color: '#374151', marginRight: 6 },
  amountInput: {
    border: 'none',
    outline: 'none',
    fontSize: 24,
    fontWeight: 700,
    width: '100%',
    padding: '8px 0',
    color: '#111827',
  },
  quickAmounts: { display: 'flex', gap: 8, marginTop: 8 },
  presetBtn: {
    flex: 1,
    padding: '6px 0',
    borderRadius: 8,
    border: '1px solid #e5e7eb',
    backgroundColor: '#f9fafb',
    fontSize: 13,
    fontWeight: 600,
    color: '#374151',
    cursor: 'pointer',
  },
  presetBtnActive: {
    flex: 1,
    padding: '6px 0',
    borderRadius: 8,
    border: '1px solid #5f259f',
    backgroundColor: '#f3e8ff',
    fontSize: 13,
    fontWeight: 700,
    color: '#5f259f',
    cursor: 'pointer',
  },
  rateBox: {
    backgroundColor: '#f9fafb',
    borderRadius: 12,
    padding: 14,
    marginBottom: 16,
    border: '1px solid #f3f4f6',
  },
  rateRow: { display: 'flex', justifyContent: 'space-between', fontSize: 13, marginBottom: 6 },
  rateLabel: { color: '#6b7280' },
  rateValue: { fontWeight: 600, color: '#111827' },
  divider: { height: 1, backgroundColor: '#e5e7eb', margin: '8px 0' },
  receiveAmount: { fontSize: 16, fontWeight: 800, color: '#5f259f' },
  textInput: {
    width: '100%',
    boxSizing: 'border-box',
    padding: '11px 12px',
    borderRadius: 10,
    border: '1.5px solid #d1d5db',
    fontSize: 14,
    color: '#111827',
    backgroundColor: '#ffffff',
  },
  primaryBtn: {
    width: '100%',
    padding: '14px',
    borderRadius: 12,
    border: 'none',
    backgroundColor: '#5f259f',
    color: '#ffffff',
    fontSize: 16,
    fontWeight: 700,
    cursor: 'pointer',
    marginTop: 4,
  },
  secondaryBtn: {
    width: '100%',
    padding: '12px',
    borderRadius: 12,
    border: '1px solid #d1d5db',
    backgroundColor: '#ffffff',
    color: '#374151',
    fontSize: 14,
    fontWeight: 600,
    cursor: 'pointer',
    marginTop: 16,
  },
  qrSection: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    backgroundColor: '#faf5ff',
    borderRadius: 14,
    padding: 20,
    marginBottom: 18,
    border: '1px solid #e9d5ff',
  },
  qrInstruction: { margin: '0 0 12px', fontSize: 14, fontWeight: 600, color: '#4c1d95' },
  qrFrame: {
    backgroundColor: '#ffffff',
    padding: 12,
    borderRadius: 12,
    boxShadow: '0 2px 8px rgba(0,0,0,0.06)',
  },
  mobileLink: {
    marginTop: 12,
    fontSize: 13,
    fontWeight: 600,
    color: '#5f259f',
    textDecoration: 'none',
  },
  stepsBox: {
    display: 'flex',
    flexDirection: 'column',
    gap: 14,
    padding: '8px 4px',
  },
  receiptBox: {
    marginTop: 16,
    padding: 12,
    backgroundColor: '#f0fdf4',
    borderRadius: 10,
    border: '1px solid #bbf7d0',
  },
  historyRow: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
    padding: '12px 14px',
    borderRadius: 12,
    border: '1px solid #e5e7eb',
    cursor: 'pointer',
  },
};

const phoneStyles: Record<string, React.CSSProperties> = {
  screen: {
    minHeight: '100vh',
    maxWidth: 440,
    margin: '0 auto',
    backgroundColor: '#f5f6fa',
    fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif',
    display: 'flex',
    flexDirection: 'column',
  },
  header: {
    backgroundColor: '#5f259f',
    color: '#ffffff',
    padding: '18px 16px',
  },
  avatar: {
    width: 40,
    height: 40,
    borderRadius: '50%',
    backgroundColor: '#ffffff',
    color: '#5f259f',
    fontWeight: 800,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    fontSize: 15,
  },
  body: {
    flex: 1,
    padding: 16,
    display: 'flex',
    flexDirection: 'column',
    gap: 14,
  },
  amountCard: {
    backgroundColor: '#ffffff',
    borderRadius: 16,
    padding: '24px 16px',
    textAlign: 'center',
    boxShadow: '0 2px 8px rgba(0,0,0,0.05)',
  },
  purposeTag: {
    display: 'inline-block',
    marginTop: 10,
    backgroundColor: '#f3f4f6',
    color: '#374151',
    padding: '4px 12px',
    borderRadius: 999,
    fontSize: 12,
    fontWeight: 600,
  },
  bankCard: {
    backgroundColor: '#ffffff',
    borderRadius: 16,
    padding: 16,
    boxShadow: '0 2px 8px rgba(0,0,0,0.05)',
  },
  bankIcon: {
    width: 38,
    height: 38,
    borderRadius: 10,
    backgroundColor: '#1d4ed8',
    color: '#ffffff',
    fontWeight: 800,
    fontSize: 12,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
  },
  payBtn: {
    width: '100%',
    padding: '16px',
    borderRadius: 14,
    border: 'none',
    backgroundColor: '#5f259f',
    color: '#ffffff',
    fontSize: 16,
    fontWeight: 700,
    cursor: 'pointer',
  },
  pinContainer: {
    flex: 1,
    backgroundColor: '#ffffff',
    display: 'flex',
    flexDirection: 'column',
    justifyContent: 'space-between',
  },
  pinTopBar: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
    padding: '14px 18px',
    backgroundColor: '#f9fafb',
    borderBottom: '1px solid #e5e7eb',
  },
  pinPromptArea: {
    padding: '32px 20px',
    textAlign: 'center',
  },
  pinDotsRow: {
    display: 'flex',
    justifyContent: 'center',
    gap: 14,
  },
  pinBox: {
    width: 48,
    height: 52,
    borderBottom: '3px solid #d1d5db',
    fontSize: 24,
    fontWeight: 800,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    color: '#111827',
  },
  securityNote: {
    marginTop: 24,
    backgroundColor: '#fefce8',
    color: '#854d0e',
    padding: '10px 14px',
    borderRadius: 10,
    fontSize: 12,
  },
  keypad: {
    display: 'grid',
    gridTemplateColumns: 'repeat(3, 1fr)',
    backgroundColor: '#f3f4f6',
    borderTop: '1px solid #e5e7eb',
  },
  keyBtn: {
    height: 62,
    border: '0.5px solid #e5e7eb',
    backgroundColor: '#ffffff',
    fontSize: 22,
    fontWeight: 600,
    color: '#111827',
    cursor: 'pointer',
  },
  centerBox: {
    flex: 1,
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    justifyContent: 'center',
    padding: 24,
    textAlign: 'center',
  },
  spinner: {
    width: 44,
    height: 44,
    border: '4px solid #e5e7eb',
    borderTopColor: '#5f259f',
    borderRadius: '50%',
  },
  successScreen: {
    flex: 1,
    backgroundColor: '#059669',
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    justifyContent: 'center',
    padding: 24,
    textAlign: 'center',
  },
  checkCircle: {
    width: 72,
    height: 72,
    borderRadius: '50%',
    backgroundColor: '#ffffff',
    color: '#059669',
    fontSize: 38,
    fontWeight: 900,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
  },
  successCard: {
    marginTop: 24,
    backgroundColor: '#ffffff',
    borderRadius: 14,
    padding: '16px 24px',
    width: '100%',
    maxWidth: 300,
  },
};

export default App;