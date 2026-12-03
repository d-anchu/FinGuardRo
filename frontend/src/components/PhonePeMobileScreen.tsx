import React, { useEffect, useState } from 'react';
import type { PaymentRecord } from '../types';
import { ShieldCheckIcon } from './Icons';

export function PhonePeMobileScreen({ token }: { token: string }) {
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
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Payment failed';
      setError(msg);
      setStep('pin');
      setPin('');
    }
  };

  if (loading) {
    return (
      <div style={phoneStyles.screen}>
        <div style={phoneStyles.centerBox}>
          <div style={phoneStyles.spinner} className="fg-spin" />
          <div style={{ marginTop: 14, color: '#475569', fontWeight: 600 }}>
            Loading payment request...
          </div>
        </div>
      </div>
    );
  }

  if (error && !payment) {
    return (
      <div style={phoneStyles.screen}>
        <div style={phoneStyles.header}>
          <span style={{ fontWeight: 700, fontSize: 18 }}>FinGuard UPI</span>
        </div>
        <div style={phoneStyles.centerBox}>
          <div style={phoneStyles.errorIcon}>!</div>
          <div style={{ fontWeight: 700, fontSize: 16, color: '#0f172a', marginBottom: 6 }}>
            {error}
          </div>
          <div style={{ fontSize: 13, color: '#64748b' }}>
            Please generate a fresh payment QR code from the main dashboard.
          </div>
        </div>
      </div>
    );
  }

  return (
    <div style={phoneStyles.screen}>
      {/* PhonePe-Style Header */}
      <div style={phoneStyles.header}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <div style={phoneStyles.avatar}>FG</div>
          <div>
            <div style={{ fontWeight: 700, fontSize: 16 }}>FinGuard Global Remittance</div>
            <div style={phoneStyles.merchantSub}>
              <ShieldCheckIcon size={13} />
              <span>finguard.pay@okicici • Verified</span>
            </div>
          </div>
        </div>
      </div>

      {/* STEP 1: REVIEW PAYMENT */}
      {step === 'review' && payment && (
        <div style={phoneStyles.body} className="fg-fade-up">
          <div style={phoneStyles.amountCard}>
            <div style={{ fontSize: 13, color: '#64748b', fontWeight: 600 }}>Amount Payable</div>
            <div
              style={{ fontSize: 38, fontWeight: 800, color: '#0f172a', marginTop: 4 }}
              className="tabular-nums font-display"
            >
              ₹{Number(payment.amountInr).toLocaleString('en-IN')}
            </div>
            <div style={phoneStyles.purposeTag}>{payment.purpose}</div>
          </div>

          <div style={phoneStyles.bankCard}>
            <div style={{ fontSize: 11, color: '#64748b', marginBottom: 10, fontWeight: 700, letterSpacing: '0.05em' }}>
              DEBITING FROM ACCOUNT 1
            </div>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                <div style={phoneStyles.bankIcon}>SBI</div>
                <div>
                  <div style={{ fontWeight: 700, color: '#0f172a', fontSize: 15 }}>
                    State Bank of India
                  </div>
                  <div style={{ fontSize: 13, color: '#64748b' }}>Account 1 •••• 4821</div>
                </div>
              </div>
              <span style={phoneStyles.upiBadge}>UPI</span>
            </div>
          </div>

          <div style={{ marginTop: 'auto', paddingTop: 20 }}>
            <button onClick={() => setStep('pin')} style={phoneStyles.payBtn} className="fg-btn">
              Proceed to Pay ₹{Number(payment.amountInr).toLocaleString('en-IN')}
            </button>
          </div>
        </div>
      )}

      {/* STEP 2: 4-DIGIT UPI PIN ENTRY */}
      {step === 'pin' && payment && (
        <div style={phoneStyles.pinContainer} className="fg-fade-up">
          <div style={phoneStyles.pinTopBar}>
            <div>
              <div style={{ fontSize: 12, color: '#64748b' }}>Account 1 • SBI •••• 4821</div>
              <div style={{ fontWeight: 700, fontSize: 15, color: '#0f172a' }} className="tabular-nums">
                Sending ₹{Number(payment.amountInr).toLocaleString('en-IN')}
              </div>
            </div>
            <span style={{ fontWeight: 800, color: '#5b21b6', fontSize: 14 }}>UPI</span>
          </div>

          <div style={phoneStyles.pinPromptArea}>
            <div style={{ fontSize: 14, fontWeight: 700, color: '#0f172a', marginBottom: 20, letterSpacing: '0.04em' }}>
              ENTER 4-DIGIT UPI PIN
            </div>

            <div style={phoneStyles.pinDotsRow}>
              {[0, 1, 2, 3].map((idx) => (
                <div
                  key={idx}
                  style={{
                    ...phoneStyles.pinBox,
                    borderColor: pin.length === idx ? '#5b21b6' : '#cbd5e1',
                  }}
                >
                  {pin[idx] ? '●' : ''}
                </div>
              ))}
            </div>

            {error && (
              <div style={{ color: '#dc2626', fontSize: 13, marginTop: 14, fontWeight: 600 }}>
                {error}
              </div>
            )}

            <div style={phoneStyles.securityNote}>
              Enter any 4 digits to authorize this demo UPI transfer.
            </div>
          </div>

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
                backgroundColor: pin.length === 4 ? '#5b21b6' : '#e2e8f0',
                color: pin.length === 4 ? '#ffffff' : '#94a3b8',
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
          <div style={phoneStyles.spinner} className="fg-spin" />
          <div style={{ fontWeight: 700, fontSize: 18, color: '#0f172a', marginTop: 16 }}>
            Authorizing Payment...
          </div>
          <div style={{ fontSize: 13, color: '#64748b', marginTop: 4 }}>
            Verifying with State Bank of India
          </div>
        </div>
      )}

      {/* STEP 4: SUCCESS */}
      {step === 'success' && payment && (
        <div style={phoneStyles.successScreen} className="fg-fade-up">
          <div style={phoneStyles.checkCircle}>✓</div>
          <div style={{ fontSize: 22, fontWeight: 800, color: '#ffffff', marginTop: 18 }} className="tabular-nums">
            ₹{Number(payment.amountInr).toLocaleString('en-IN')} Paid Successfully
          </div>
          <div style={{ fontSize: 14, color: 'rgba(255,255,255,0.88)', marginTop: 6 }}>
            Paid to FinGuard Global Remittance
          </div>
          <div style={phoneStyles.successCard}>
            <div style={{ fontSize: 11, color: '#64748b', fontWeight: 700, textTransform: 'uppercase' }}>
              Reference ID
            </div>
            <div style={{ fontWeight: 700, color: '#0f172a', marginTop: 4 }} className="font-mono">
              {payment.reference}
            </div>
            <div style={{ fontSize: 12, color: '#059669', marginTop: 12, fontWeight: 600 }}>
              ● Settling USDC to Account 2
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

const phoneStyles: Record<string, React.CSSProperties> = {
  screen: {
    minHeight: '100vh',
    maxWidth: 440,
    margin: '0 auto',
    backgroundColor: '#f3f5f9',
    display: 'flex',
    flexDirection: 'column',
    boxShadow: '0 0 40px rgba(15, 23, 42, 0.08)',
  },
  header: {
    background: 'linear-gradient(135deg, #5b21b6 0%, #4c1d95 100%)',
    color: '#ffffff',
    padding: '18px 16px',
  },
  avatar: {
    width: 40,
    height: 40,
    borderRadius: 12,
    backgroundColor: '#ffffff',
    color: '#5b21b6',
    fontWeight: 800,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    fontSize: 15,
  },
  merchantSub: {
    display: 'flex',
    alignItems: 'center',
    gap: 5,
    fontSize: 12,
    opacity: 0.9,
    marginTop: 2,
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
    borderRadius: 18,
    padding: '26px 16px',
    textAlign: 'center',
    border: '1px solid #e2e8f0',
    boxShadow: '0 2px 10px rgba(15, 23, 42, 0.04)',
  },
  purposeTag: {
    display: 'inline-block',
    marginTop: 12,
    backgroundColor: '#f1f5f9',
    color: '#334155',
    padding: '5px 14px',
    borderRadius: 999,
    fontSize: 12,
    fontWeight: 600,
  },
  bankCard: {
    backgroundColor: '#ffffff',
    borderRadius: 18,
    padding: 16,
    border: '1px solid #e2e8f0',
    boxShadow: '0 2px 10px rgba(15, 23, 42, 0.04)',
  },
  bankIcon: {
    width: 40,
    height: 40,
    borderRadius: 10,
    backgroundColor: '#1d4ed8',
    color: '#ffffff',
    fontWeight: 800,
    fontSize: 12,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
  },
  upiBadge: {
    color: '#5b21b6',
    backgroundColor: '#f5f3ff',
    padding: '4px 10px',
    borderRadius: 8,
    fontWeight: 800,
    fontSize: 12,
  },
  payBtn: {
    width: '100%',
    padding: '16px',
    borderRadius: 14,
    border: 'none',
    backgroundColor: '#5b21b6',
    color: '#ffffff',
    fontSize: 16,
    fontWeight: 700,
    cursor: 'pointer',
    boxShadow: '0 8px 20px rgba(91, 33, 182, 0.25)',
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
    backgroundColor: '#f8fafc',
    borderBottom: '1px solid #e2e8f0',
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
    borderBottom: '3px solid #cbd5e1',
    fontSize: 24,
    fontWeight: 800,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    color: '#0f172a',
  },
  securityNote: {
    marginTop: 24,
    backgroundColor: '#f5f3ff',
    color: '#5b21b6',
    padding: '10px 14px',
    borderRadius: 10,
    fontSize: 12,
    fontWeight: 500,
  },
  keypad: {
    display: 'grid',
    gridTemplateColumns: 'repeat(3, 1fr)',
    backgroundColor: '#f8fafc',
    borderTop: '1px solid #e2e8f0',
  },
  keyBtn: {
    height: 62,
    border: '0.5px solid #e2e8f0',
    backgroundColor: '#ffffff',
    fontSize: 22,
    fontWeight: 600,
    color: '#0f172a',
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
  errorIcon: {
    width: 48,
    height: 48,
    borderRadius: '50%',
    backgroundColor: '#fef2f2',
    color: '#dc2626',
    fontSize: 24,
    fontWeight: 800,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 14,
  },
  spinner: {
    width: 44,
    height: 44,
    border: '4px solid #e2e8f0',
    borderTopColor: '#5b21b6',
    borderRadius: '50%',
  },
  successScreen: {
    flex: 1,
    background: 'linear-gradient(160deg, #059669 0%, #047857 100%)',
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
    boxShadow: '0 10px 25px rgba(0, 0, 0, 0.15)',
  },
  successCard: {
    marginTop: 24,
    backgroundColor: '#ffffff',
    borderRadius: 16,
    padding: '18px 24px',
    width: '100%',
    maxWidth: 300,
    boxShadow: '0 8px 24px rgba(0, 0, 0, 0.12)',
  },
};
