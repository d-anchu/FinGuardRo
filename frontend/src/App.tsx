import React, { useEffect, useState } from 'react';
import { QRCodeSVG } from 'qrcode.react';
import { AccountBalances } from './components/AccountBalances';
import { StatusPill, StepRow } from './components/StatusPill';
import { PhonePeMobileScreen } from './components/PhonePeMobileScreen';
import { KycPortal } from './components/KycPortal';
import { ComplianceAdmin } from './components/ComplianceAdmin';
import { BrandIcon, ArrowRightIcon, RefreshIcon, ShieldCheckIcon } from './components/Icons';
import { DEFAULT_DEMO_USER_ID, DEFAULT_RECIPIENT, INITIAL_ACCOUNT1_INR } from './types';
import type { FxQuote, KycStatusResponse, PaymentRecord, TxDetails } from './types';

export function App() {
  const path = window.location.pathname;
  if (path.startsWith('/pay/mock/')) {
    const token = path.replace('/pay/mock/', '').split('/')[0];
    return <PhonePeMobileScreen token={token} />;
  }
  return <MainPaymentApp />;
}

function MainPaymentApp() {
  const [tab, setTab] = useState<'send' | 'history' | 'kyc' | 'admin'>('send');
  const [demoUserId] = useState<string>(DEFAULT_DEMO_USER_ID);
  const [kycStatus, setKycStatus] = useState<KycStatusResponse | null>(null);

  // Account 1 — demo INR wallet (sender)
  const [account1Inr, setAccount1Inr] = useState<number>(INITIAL_ACCOUNT1_INR);

  // Account 2 — on-chain USDC wallet (recipient)
  const [account2Usdc, setAccount2Usdc] = useState<string>('0.00');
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

  const fetchBalance = async (addr = recipient) => {
    if (!addr || !addr.startsWith('0x') || addr.length !== 42) return;
    setLoadingBalance(true);
    try {
      const res = await fetch(`/api/wallet/balance?address=${addr}`);
      if (res.ok) {
        const data = await res.json();
        setAccount2Usdc(Number(data.balanceUsdc || 0).toFixed(2));
      }
    } catch {
      // ignore transient errors
    } finally {
      setLoadingBalance(false);
    }
  };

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
      // ignore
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
          throw new Error('Could not fetch FX quote. Please try again.');
        }
      }

      const res = await fetch('/api/payments', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Idempotency-Key': generateIdempotencyKey(),
          'X-Demo-User-Id': demoUserId,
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
        if (res.status === 403) {
          throw new Error(err.message || 'KYC approval required before sending payments. Open the KYC tab to verify.');
        }
        throw new Error(err.message || err.error || `Server error (${res.status})`);
      }

      const created: PaymentRecord = await res.json();
      setActivePayment(created);
      setActiveTx(null);
      fetchHistory();
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Could not initiate payment';
      setErrorMsg(msg);
    } finally {
      setSubmitting(false);
    }
  };

  const fetchKycStatus = async () => {
    try {
      const res = await fetch('/api/kyc/status', {
        headers: { 'X-Demo-User-Id': demoUserId },
      });
      if (res.ok) {
        setKycStatus(await res.json());
      }
    } catch {
      // ignore
    }
  };

  const fetchHistory = async () => {
    try {
      const res = await fetch('/api/payments', {
        headers: { 'X-Demo-User-Id': demoUserId },
      });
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
    fetchKycStatus();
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
          if (['USDC_ALLOCATED', 'CHAIN_SUBMITTED', 'COMPLETED', 'CHAIN_FAILED'].includes(updated.status)) {
            const txRes = await fetch(`/api/usdc/transactions/${updated.id}`);
            if (txRes.ok) {
              const txJson = await txRes.json();
              setActiveTx(txJson.transaction || txJson);
            }
          }
          if (updated.status === 'COMPLETED') {
            fetchBalance(updated.walletAddress);
            fetchHistory();
            clearInterval(interval); // stop polling once fully settled
          }
        }
      } catch {
        // ignore
      }
    }, 2500);
    return () => clearInterval(interval);
  }, [activePayment]);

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
    <div style={s.page}>
      {/* ── TOP NAVIGATION BAR ── */}
      <header style={s.navbar}>
        <div style={s.navInner}>
          <div style={s.brand}>
            <div style={s.brandLogo}>
              <BrandIcon size={18} />
            </div>
            <span style={s.brandName} className="font-display">
              FinGuard Pay
            </span>
            <span style={s.testnetPill}>TESTNET</span>
          </div>
          <nav style={s.navTabs}>
            <button
              onClick={() => {
                setTab('send');
                setActivePayment(null);
              }}
              style={tab === 'send' ? s.navTabActive : s.navTab}
              className="fg-btn"
            >
              Send
            </button>
            <button
              onClick={() => {
                setTab('history');
                fetchHistory();
              }}
              style={tab === 'history' ? s.navTabActive : s.navTab}
              className="fg-btn"
            >
              Activity
            </button>
            <button
              onClick={() => {
                setTab('kyc');
                setActivePayment(null);
                fetchKycStatus();
              }}
              style={tab === 'kyc' ? s.navTabActive : s.navTab}
              className="fg-btn"
            >
              KYC
            </button>
            <button
              onClick={() => {
                setTab('admin');
                setActivePayment(null);
              }}
              style={tab === 'admin' ? s.navTabActive : s.navTab}
              className="fg-btn"
            >
              Compliance
            </button>
          </nav>
        </div>
      </header>

      <main style={s.container}>
        {/* ── DUAL ACCOUNT BALANCES ── */}
        <AccountBalances
          account1Inr={account1Inr}
          onTopUpAccount1={() => setAccount1Inr((prev) => prev + 25000)}
          account2Usdc={account2Usdc}
          recipientAddress={recipient || DEFAULT_RECIPIENT}
          loadingBalance={loadingBalance}
          onRefreshAccount2={() => fetchBalance(recipient)}
          quote={quote}
        />

        {/* ── QUICK ACTIONS ROW ── */}
        {tab === 'send' && !activePayment && (
          <div style={s.quickActionsRow}>
            {[
              { emoji: '🌍', label: 'International' },
              { emoji: '🏫', label: 'Tuition' },
              { emoji: '🏥', label: 'Medical' },
              { emoji: '💼', label: 'Business' },
            ].map(({ emoji, label }) => (
              <button
                key={label}
                type="button"
                style={s.quickAction}
                className="fg-btn"
              >
                <span style={{ fontSize: 20 }}>{emoji}</span>
                <span style={{ fontSize: 11, fontWeight: 600, color: 'var(--text-secondary)' }}>
                  {label}
                </span>
              </button>
            ))}
          </div>
        )}

        {/* ── SEND FORM ── */}
        {tab === 'send' && !activePayment && (
          <form onSubmit={handleCreatePayment} style={s.card} className="fg-fade-up">
            <div style={s.cardHeader}>
              <div>
                <h2 style={s.cardTitle}>International Transfer</h2>
                <p style={s.cardSub}>INR → USDC via Polygon blockchain</p>
              </div>
              <button
                type="button"
                onClick={() => setTab('kyc')}
                style={{
                  ...s.kycBadge,
                  border: 'none',
                  cursor: 'pointer',
                  backgroundColor: kycStatus?.status === 'APPROVED' ? undefined : '#fef3c7',
                  color: kycStatus?.status === 'APPROVED' ? undefined : '#92400e',
                }}
              >
                <ShieldCheckIcon size={13} />
                <span>
                  {kycStatus?.status === 'APPROVED'
                    ? 'KYC Verified'
                    : `KYC: ${kycStatus?.status ?? 'NOT_STARTED'}`}
                </span>
              </button>
            </div>

            {errorMsg && (
              <div style={s.errorBanner}>
                <span>{errorMsg}</span>
                {kycStatus?.status !== 'APPROVED' && (
                  <button
                    type="button"
                    onClick={() => setTab('kyc')}
                    style={{
                      marginLeft: 10,
                      padding: '4px 10px',
                      borderRadius: 6,
                      border: 'none',
                      backgroundColor: '#991b1b',
                      color: '#ffffff',
                      fontSize: 12,
                      fontWeight: 600,
                      cursor: 'pointer',
                    }}
                  >
                    Verify KYC →
                  </button>
                )}
              </div>
            )}

            {/* FROM → TO row */}
            <div style={s.fromToRow}>
              <div style={s.fromToBox}>
                <div style={s.fromToLabel}>From</div>
                <div style={s.fromToValue}>Account 1 (INR)</div>
                <div style={s.fromToSub}>SBI •••• 4821</div>
              </div>
              <div style={s.fromToArrow}>
                <ArrowRightIcon size={18} />
              </div>
              <div style={s.fromToBox}>
                <div style={s.fromToLabel}>To</div>
                <div style={s.fromToValue}>Account 2 (USDC)</div>
                <div style={s.fromToSub}>{(recipient || DEFAULT_RECIPIENT).slice(0, 6)}...{(recipient || DEFAULT_RECIPIENT).slice(-4)}</div>
              </div>
            </div>

            {/* Amount Input */}
            <div style={s.fieldGroup}>
              <label style={s.label}>You Send (INR)</label>
              <div style={s.amountInputWrap} className="fg-input">
                <span style={s.currencyPrefix}>₹</span>
                <input
                  type="number"
                  min={100}
                  max={100000}
                  value={amountInr}
                  onChange={(e) => setAmountInr(e.target.value)}
                  style={s.amountInput}
                  className="tabular-nums"
                  required
                />
              </div>
              <div style={s.quickAmounts}>
                {['500', '2500', '10000', '25000'].map((preset) => (
                  <button
                    type="button"
                    key={preset}
                    onClick={() => setAmountInr(preset)}
                    style={amountInr === preset ? s.presetBtnActive : s.presetBtn}
                    className="fg-btn"
                  >
                    ₹{Number(preset).toLocaleString('en-IN')}
                  </button>
                ))}
              </div>
            </div>

            {/* Conversion Summary */}
            <div style={s.rateBox}>
              <div style={s.rateRow}>
                <span style={s.rateLabel}>Live Exchange Rate</span>
                <span style={s.rateValue} className="tabular-nums">
                  {quote ? `1 USD = ₹${quote.rate}` : (
                    <span style={{ color: 'var(--text-muted)' }}>
                      <RefreshIcon size={12} spinning /> Loading...
                    </span>
                  )}
                </span>
              </div>
              <div style={s.rateRow}>
                <span style={s.rateLabel}>Network Fee</span>
                <span style={{ color: 'var(--success)', fontWeight: 700 }}>₹0 — Free</span>
              </div>
              <div style={s.rateRow}>
                <span style={s.rateLabel}>Settlement Time</span>
                <span style={s.rateValue}>~30 seconds</span>
              </div>
              <div style={s.rateDivider} />
              <div style={s.rateRow}>
                <span style={{ fontWeight: 700, color: 'var(--text-primary)', fontSize: 14 }}>
                  Account 2 Receives
                </span>
                <span style={s.receiveAmount} className="tabular-nums">
                  ${estimatedUsdc} USDC
                </span>
              </div>
            </div>

            {/* Recipient Wallet */}
            <div style={s.fieldGroup}>
              <label style={s.label}>Account 2 — Wallet Address</label>
              <input
                type="text"
                value={recipient}
                onChange={(e) => setRecipient(e.target.value)}
                onBlur={() => fetchBalance(recipient)}
                style={s.textInput}
                className="fg-input font-mono"
                placeholder="0x..."
                required
              />
            </div>

            {/* Purpose */}
            <div style={s.fieldGroup}>
              <label style={s.label}>Purpose of Transfer</label>
              <select
                value={purpose}
                onChange={(e) => setPurpose(e.target.value)}
                style={s.textInput}
                className="fg-input"
              >
                <option value="Tuition &amp; Living Support">Tuition &amp; Living Support</option>
                <option value="Family Maintenance">Family Maintenance</option>
                <option value="Medical Expenses">Medical Expenses</option>
                <option value="Freelance &amp; Services">Freelance &amp; Services</option>
              </select>
            </div>

            <button type="submit" disabled={submitting} style={s.primaryBtn} className="fg-btn">
              {submitting ? (
                <>
                  <RefreshIcon size={16} spinning /> Preparing QR...
                </>
              ) : (
                `Continue · Pay ₹${Number(amountInr || 0).toLocaleString('en-IN')}`
              )}
            </button>
          </form>
        )}

        {/* ── LIVE PAYMENT QR & STATUS TRACKER ── */}
        {tab === 'send' && activePayment && (
          <div style={s.card} className="fg-fade-up">
            {/* Header */}
            <div style={s.cardHeader}>
              <div>
                <div style={{ fontSize: 12, color: 'var(--text-muted)', fontWeight: 600 }}>
                  REF {activePayment.reference}
                </div>
                <h2 style={s.cardTitle} className="tabular-nums">
                  ₹{Number(activePayment.amountInr).toLocaleString('en-IN')}
                </h2>
              </div>
              <StatusPill status={activePayment.status} />
            </div>

            {/* Account 1 → Account 2 mini banner */}
            <div style={s.transferBanner}>
              <div style={s.transferBannerAcc}>
                <div style={s.transferBannerLabel}>Account 1</div>
                <div style={s.transferBannerVal}>
                  ₹{Number(activePayment.amountInr).toLocaleString('en-IN')}
                </div>
                <div style={s.transferBannerSub}>SBI •••• 4821</div>
              </div>
              <div style={s.transferBannerArrow}>→</div>
              <div style={s.transferBannerAcc}>
                <div style={s.transferBannerLabel}>Account 2</div>
                <div style={{ ...s.transferBannerVal, color: '#0f766e' }}>
                  {activeTx?.usdcAmount ? `$${activeTx.usdcAmount} USDC` : `~$${estimatedUsdc} USDC`}
                </div>
                <div style={s.transferBannerSub}>Polygon Wallet</div>
              </div>
            </div>

            {/* QR Code */}
            {activePayment.status === 'AWAITING_PAYMENT' && activePayment.qr?.payload && (
              <div style={s.qrSection}>
                <p style={s.qrInstruction}>
                  Scan with your phone to pay from <strong>Account 1</strong>
                </p>
                <div style={s.qrFrame}>
                  <QRCodeSVG
                    value={getMobileQrUrl(activePayment.qr.payload)}
                    size={200}
                    level="M"
                  />
                </div>
                <a
                  href={getLaptopPaymentUrl(activePayment.qr.payload)}
                  target="_blank"
                  rel="noreferrer"
                  style={s.mobileLink}
                >
                  Open Mobile Payment Screen ↗
                </a>
              </div>
            )}

            {/* Chain-failed error banner + retry */}
            {activePayment.status === 'CHAIN_FAILED' && (
              <div style={s.chainFailedBanner}>
                <div style={{ fontWeight: 700, marginBottom: 6 }}>⚠ Blockchain Settlement Failed</div>
                <div style={{ fontSize: 13, lineHeight: 1.5, wordBreak: 'break-word' }}>
                  {activeTx?.error || 'An error occurred during on-chain settlement. See backend logs for details.'}
                </div>
                <button
                  style={s.retryBtn}
                  className="fg-btn"
                  onClick={async () => {
                    try {
                      const res = await fetch(`/api/usdc/transactions/${activePayment.id}/retry`, { method: 'POST' });
                      if (!res.ok) {
                        const err = await res.json().catch(() => ({}));
                        throw new Error(err.message || `Retry failed (${res.status})`);
                      }
                    } catch (err: unknown) {
                      setErrorMsg(err instanceof Error ? err.message : 'Retry failed');
                    }
                  }}
                >
                  ↺ Retry Settlement
                </button>
              </div>
            )}

            {/* 4-Step Progress Tracker */}
            <div style={s.stepsBox}>
              <StepRow
                done
                active={activePayment.status === 'AWAITING_PAYMENT'}
                title="Transfer Request Created"
                subtitle="FX rate locked • Account 1 → Account 2"
              />
              <StepRow
                done={['PAID', 'USDC_ALLOCATED', 'CHAIN_SUBMITTED', 'COMPLETED'].includes(
                  activePayment.status,
                )}
                active={false}
                title="INR Payment Authorized"
                subtitle="Account 1 (SBI •••• 4821) debited"
              />
              <StepRow
                done={['CHAIN_SUBMITTED', 'COMPLETED'].includes(activePayment.status)}
                active={['PAID', 'USDC_ALLOCATED'].includes(activePayment.status)}
                title="USDC Settlement Dispatched"
                subtitle={
                  activeTx?.usdcAmount
                    ? `$${activeTx.usdcAmount} USDC sent on Polygon`
                    : 'Converting INR → USDC on-chain'
                }
              />
              <StepRow
                done={activePayment.status === 'COMPLETED'}
                active={activePayment.status === 'CHAIN_SUBMITTED'}
                title="Delivered to Account 2"
                subtitle={
                  activePayment.status === 'COMPLETED'
                    ? 'Funds live in Account 2 wallet ✓'
                    : 'Confirming on Polygon blockchain...'
                }
                isLast
              />
            </div>

            {/* Transaction receipt */}
            {activeTx?.txHash && (
              <div style={s.receiptBox}>
                <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginBottom: 6 }}>
                  <strong>Blockchain Receipt</strong>&nbsp;
                  <span className="font-mono" style={{ fontSize: 11 }}>
                    {activeTx.txHash.slice(0, 12)}...{activeTx.txHash.slice(-8)}
                  </span>
                </div>
                <a
                  href={`https://amoy.polygonscan.com/tx/${activeTx.txHash}`}
                  target="_blank"
                  rel="noreferrer"
                  style={s.mobileLink}
                >
                  View on PolygonScan ↗
                </a>
              </div>
            )}

            <button
              onClick={() => {
                setActivePayment(null);
                setActiveTx(null);
              }}
              style={s.secondaryBtn}
              className="fg-btn"
            >
              ← New Transfer
            </button>
          </div>
        )}

        {/* ── ACTIVITY / HISTORY ── */}
        {tab === 'history' && (
          <div style={s.card} className="fg-fade-up">
            <div style={s.cardHeader}>
              <div>
                <h2 style={s.cardTitle}>Transfer Activity</h2>
                <p style={s.cardSub}>Account 1 → Account 2 history</p>
              </div>
              <button onClick={fetchHistory} style={s.refreshBtnDark} className="fg-btn">
                <RefreshIcon size={13} />
                <span>Refresh</span>
              </button>
            </div>

            {payments.length === 0 ? (
              <div style={s.emptyState}>
                <div style={{ fontSize: 36, marginBottom: 10 }}>📭</div>
                <div style={{ fontWeight: 600, color: 'var(--text-secondary)' }}>
                  No transfers yet
                </div>
                <div style={{ fontSize: 13, color: 'var(--text-muted)', marginTop: 4 }}>
                  Your Account 1 → Account 2 activity will appear here.
                </div>
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                {payments.map((p) => (
                  <div
                    key={p.id}
                    onClick={() => {
                      setActivePayment(p);
                      setTab('send');
                    }}
                    style={s.historyRow}
                    className="fg-card-hover"
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                      <div style={s.historyIcon}>↑</div>
                      <div>
                        <div style={{ fontWeight: 700, color: 'var(--text-primary)' }} className="tabular-nums">
                          ₹{Number(p.amountInr).toLocaleString('en-IN')}
                        </div>
                        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 2 }}>
                          {p.purpose} · {p.reference}
                        </div>
                      </div>
                    </div>
                    <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'flex-end', gap: 6 }}>
                      <StatusPill status={p.status} />
                      <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>
                        {new Date(p.createdAt).toLocaleDateString('en-IN', {
                          day: 'numeric',
                          month: 'short',
                        })}
                      </div>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {/* ── KYC VERIFICATION ── */}
        {tab === 'kyc' && (
          <KycPortal
            userId={demoUserId}
            kycStatus={kycStatus}
            onRefresh={fetchKycStatus}
            onGoToSend={() => setTab('send')}
          />
        )}

        {/* ── COMPLIANCE ADMIN (KYC & AML) ── */}
        {tab === 'admin' && (
          <ComplianceAdmin onCaseUpdated={fetchKycStatus} />
        )}
      </main>
    </div>
  );
}

/* ============================================================
   STYLES
   ============================================================ */
const s: Record<string, React.CSSProperties> = {
  page: {
    minHeight: '100vh',
    backgroundColor: 'var(--bg-app)',
    color: 'var(--text-primary)',
  },

  /* NAV */
  navbar: {
    backgroundColor: '#ffffff',
    borderBottom: '1px solid var(--border)',
    padding: '12px 20px',
    position: 'sticky',
    top: 0,
    zIndex: 100,
    backdropFilter: 'blur(8px)',
  },
  navInner: {
    maxWidth: 820,
    margin: '0 auto',
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  brand: { display: 'flex', alignItems: 'center', gap: 10 },
  brandLogo: {
    width: 34,
    height: 34,
    borderRadius: 10,
    background: 'linear-gradient(135deg, #5b21b6, #7c3aed)',
    color: '#ffffff',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    boxShadow: '0 2px 8px rgba(91, 33, 182, 0.3)',
  },
  brandName: {
    fontWeight: 800,
    fontSize: 18,
    color: 'var(--text-primary)',
    letterSpacing: '-0.01em',
  },
  testnetPill: {
    fontSize: 9,
    fontWeight: 800,
    letterSpacing: '0.07em',
    color: '#d97706',
    backgroundColor: '#fef3c7',
    border: '1px solid #fcd34d',
    borderRadius: 999,
    padding: '3px 7px',
  },
  navTabs: { display: 'flex', gap: 4 },
  navTab: {
    border: 'none',
    background: 'transparent',
    padding: '7px 16px',
    borderRadius: 10,
    fontSize: 14,
    fontWeight: 600,
    color: 'var(--text-muted)',
    cursor: 'pointer',
  },
  navTabActive: {
    border: 'none',
    background: 'var(--brand-soft)',
    padding: '7px 16px',
    borderRadius: 10,
    fontSize: 14,
    fontWeight: 700,
    color: 'var(--brand-primary)',
    cursor: 'pointer',
  },

  /* LAYOUT */
  container: {
    maxWidth: 820,
    margin: '24px auto',
    padding: '0 16px 60px',
    display: 'flex',
    flexDirection: 'column',
    gap: 18,
  },

  /* QUICK ACTIONS */
  quickActionsRow: {
    display: 'grid',
    gridTemplateColumns: 'repeat(4, 1fr)',
    gap: 10,
  },
  quickAction: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    gap: 6,
    padding: '12px 8px',
    backgroundColor: '#ffffff',
    border: '1px solid var(--border)',
    borderRadius: 14,
    cursor: 'pointer',
  },

  /* CARDS */
  card: {
    backgroundColor: '#ffffff',
    borderRadius: 18,
    padding: '22px 24px',
    boxShadow: 'var(--shadow-sm)',
    border: '1px solid var(--border)',
  },
  cardHeader: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    marginBottom: 20,
  },
  cardTitle: {
    margin: 0,
    fontSize: 18,
    fontWeight: 800,
    color: 'var(--text-primary)',
    letterSpacing: '-0.01em',
  },
  cardSub: {
    margin: '3px 0 0',
    fontSize: 13,
    color: 'var(--text-muted)',
  },
  kycBadge: {
    display: 'inline-flex',
    alignItems: 'center',
    gap: 5,
    backgroundColor: 'var(--success-bg)',
    color: 'var(--success)',
    fontSize: 12,
    fontWeight: 700,
    padding: '5px 10px',
    borderRadius: 999,
  },

  /* FROM → TO ROW */
  fromToRow: {
    display: 'flex',
    alignItems: 'center',
    gap: 10,
    backgroundColor: 'var(--surface-muted)',
    borderRadius: 14,
    padding: '14px 16px',
    marginBottom: 18,
    border: '1px solid var(--border)',
  },
  fromToBox: { flex: 1 },
  fromToLabel: { fontSize: 10, fontWeight: 700, letterSpacing: '0.06em', color: 'var(--text-muted)', textTransform: 'uppercase' },
  fromToValue: { fontSize: 14, fontWeight: 700, color: 'var(--text-primary)', marginTop: 2 },
  fromToSub: { fontSize: 11, color: 'var(--text-muted)', marginTop: 2 },
  fromToArrow: {
    width: 32,
    height: 32,
    borderRadius: '50%',
    backgroundColor: 'var(--brand-soft)',
    color: 'var(--brand-primary)',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
  },

  /* FORM FIELDS */
  fieldGroup: { marginBottom: 16 },
  label: { display: 'block', fontSize: 13, fontWeight: 700, color: 'var(--text-secondary)', marginBottom: 7 },
  amountInputWrap: {
    display: 'flex',
    alignItems: 'center',
    border: '1.5px solid var(--border-strong)',
    borderRadius: 14,
    padding: '6px 16px',
    backgroundColor: '#ffffff',
    transition: 'border-color 0.18s, box-shadow 0.18s',
  },
  currencyPrefix: { fontSize: 24, fontWeight: 800, color: 'var(--text-secondary)', marginRight: 8 },
  amountInput: {
    border: 'none',
    outline: 'none',
    fontSize: 28,
    fontWeight: 800,
    width: '100%',
    padding: '8px 0',
    color: 'var(--text-primary)',
    backgroundColor: 'transparent',
  },
  quickAmounts: { display: 'flex', gap: 8, marginTop: 10 },
  presetBtn: {
    flex: 1,
    padding: '7px 0',
    borderRadius: 10,
    border: '1px solid var(--border)',
    backgroundColor: 'var(--surface-subtle)',
    fontSize: 13,
    fontWeight: 600,
    color: 'var(--text-secondary)',
    cursor: 'pointer',
  },
  presetBtnActive: {
    flex: 1,
    padding: '7px 0',
    borderRadius: 10,
    border: '1px solid var(--brand-border)',
    backgroundColor: 'var(--brand-soft)',
    fontSize: 13,
    fontWeight: 700,
    color: 'var(--brand-primary)',
    cursor: 'pointer',
  },

  /* RATE BOX */
  rateBox: {
    backgroundColor: 'var(--surface-muted)',
    borderRadius: 14,
    padding: '14px 16px',
    marginBottom: 16,
    border: '1px solid var(--border)',
  },
  rateRow: { display: 'flex', justifyContent: 'space-between', alignItems: 'center', fontSize: 13, marginBottom: 8 },
  rateLabel: { color: 'var(--text-muted)' },
  rateValue: { fontWeight: 600, color: 'var(--text-primary)' },
  rateDivider: { height: 1, backgroundColor: 'var(--border)', margin: '10px 0' },
  receiveAmount: { fontSize: 17, fontWeight: 800, color: 'var(--brand-primary)' },

  textInput: {
    width: '100%',
    boxSizing: 'border-box',
    padding: '12px 14px',
    borderRadius: 12,
    border: '1.5px solid var(--border-strong)',
    fontSize: 14,
    color: 'var(--text-primary)',
    backgroundColor: '#ffffff',
    transition: 'border-color 0.18s, box-shadow 0.18s',
  },

  /* ERROR */
  errorBanner: {
    backgroundColor: 'var(--danger-bg)',
    color: 'var(--danger)',
    padding: '10px 14px',
    borderRadius: 12,
    fontSize: 13,
    fontWeight: 500,
    marginBottom: 16,
    border: '1px solid #fca5a5',
  },

  /* CHAIN FAILED */
  chainFailedBanner: {
    backgroundColor: '#fff7ed',
    color: '#92400e',
    border: '1px solid #fed7aa',
    borderRadius: 12,
    padding: '14px 16px',
    marginBottom: 18,
    fontSize: 13,
  },
  retryBtn: {
    marginTop: 12,
    padding: '9px 18px',
    borderRadius: 10,
    border: '1.5px solid #f97316',
    backgroundColor: '#fff7ed',
    color: '#c2410c',
    fontSize: 13,
    fontWeight: 700,
    cursor: 'pointer',
  },

  /* BUTTONS */
  primaryBtn: {
    width: '100%',
    padding: '15px',
    borderRadius: 14,
    border: 'none',
    background: 'linear-gradient(135deg, #5b21b6 0%, #7c3aed 100%)',
    color: '#ffffff',
    fontSize: 15,
    fontWeight: 700,
    cursor: 'pointer',
    marginTop: 6,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    boxShadow: '0 6px 20px rgba(91, 33, 182, 0.28)',
  },
  secondaryBtn: {
    width: '100%',
    padding: '12px',
    borderRadius: 12,
    border: '1px solid var(--border-strong)',
    backgroundColor: '#ffffff',
    color: 'var(--text-secondary)',
    fontSize: 14,
    fontWeight: 600,
    cursor: 'pointer',
    marginTop: 18,
  },
  refreshBtnDark: {
    display: 'inline-flex',
    alignItems: 'center',
    gap: 6,
    backgroundColor: 'var(--surface-muted)',
    color: 'var(--text-secondary)',
    border: '1px solid var(--border)',
    borderRadius: 10,
    padding: '7px 12px',
    fontSize: 13,
    fontWeight: 600,
    cursor: 'pointer',
  },

  /* TRACKER TRANSFER BANNER */
  transferBanner: {
    display: 'flex',
    alignItems: 'center',
    gap: 10,
    backgroundColor: 'var(--surface-muted)',
    borderRadius: 14,
    padding: '14px 16px',
    marginBottom: 20,
    border: '1px solid var(--border)',
  },
  transferBannerAcc: { flex: 1 },
  transferBannerLabel: { fontSize: 10, fontWeight: 700, letterSpacing: '0.06em', color: 'var(--text-muted)', textTransform: 'uppercase' },
  transferBannerVal: { fontSize: 16, fontWeight: 800, color: 'var(--text-primary)', marginTop: 3 },
  transferBannerSub: { fontSize: 11, color: 'var(--text-muted)', marginTop: 2 },
  transferBannerArrow: {
    fontSize: 20,
    color: 'var(--brand-primary)',
    fontWeight: 800,
    flexShrink: 0,
  },

  /* QR */
  qrSection: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    backgroundColor: 'var(--brand-soft)',
    borderRadius: 16,
    padding: '20px 16px',
    marginBottom: 20,
    border: '1px solid var(--brand-border)',
  },
  qrInstruction: { margin: '0 0 14px', fontSize: 13.5, fontWeight: 600, color: '#4c1d95', textAlign: 'center' },
  qrFrame: {
    backgroundColor: '#ffffff',
    padding: 12,
    borderRadius: 14,
    boxShadow: '0 4px 14px rgba(0,0,0,0.08)',
  },
  mobileLink: {
    marginTop: 14,
    fontSize: 13,
    fontWeight: 700,
    color: 'var(--brand-primary)',
    textDecoration: 'none',
    display: 'inline-block',
  },

  /* STEPS */
  stepsBox: {
    display: 'flex',
    flexDirection: 'column',
    padding: '4px 2px',
    marginBottom: 4,
  },

  /* RECEIPT */
  receiptBox: {
    marginTop: 16,
    padding: '12px 14px',
    backgroundColor: 'var(--success-bg)',
    borderRadius: 12,
    border: '1px solid #6ee7b7',
  },

  /* HISTORY */
  historyRow: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
    padding: '14px 16px',
    borderRadius: 14,
    border: '1px solid var(--border)',
    cursor: 'pointer',
    backgroundColor: '#ffffff',
  },
  historyIcon: {
    width: 36,
    height: 36,
    borderRadius: 10,
    backgroundColor: 'var(--brand-soft)',
    color: 'var(--brand-primary)',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    fontSize: 18,
    fontWeight: 800,
    flexShrink: 0,
  },
  emptyState: {
    textAlign: 'center',
    padding: '40px 0 20px',
    color: 'var(--text-muted)',
  },
};

export default App;
