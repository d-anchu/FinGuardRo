import React, { useState } from 'react';
import { BankIcon, CopyIcon, EyeIcon, RefreshIcon, WalletIcon } from './Icons';
import type { FxQuote } from '../types';

interface AccountBalancesProps {
  account1Inr: number;
  onTopUpAccount1: () => void;
  account2Usdc: string;
  recipientAddress: string;
  loadingBalance: boolean;
  onRefreshAccount2: () => void;
  quote: FxQuote | null;
}

export function AccountBalances({
  account1Inr,
  onTopUpAccount1,
  account2Usdc,
  recipientAddress,
  loadingBalance,
  onRefreshAccount2,
  quote,
}: AccountBalancesProps) {
  const [hideBalances, setHideBalances] = useState(false);
  const [copiedAddr, setCopiedAddr] = useState(false);

  const handleCopyAddress = () => {
    if (!recipientAddress) return;
    navigator.clipboard?.writeText(recipientAddress).catch(() => {});
    setCopiedAddr(true);
    setTimeout(() => setCopiedAddr(false), 1800);
  };

  const formattedInr = account1Inr.toLocaleString('en-IN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });

  const account2InrValue =
    quote && Number(account2Usdc) > 0
      ? (Number(account2Usdc) * quote.rate).toLocaleString('en-IN', {
          minimumFractionDigits: 0,
          maximumFractionDigits: 0,
        })
      : null;

  return (
    <section style={s.wrapper}>
      <div style={s.headerRow}>
        <div style={s.sectionTitle}>Accounts Overview</div>
        <button
          type="button"
          onClick={() => setHideBalances((prev) => !prev)}
          style={s.eyeBtn}
          className="fg-btn"
          title={hideBalances ? 'Show balances' : 'Hide balances'}
        >
          <EyeIcon off={hideBalances} size={15} />
          <span>{hideBalances ? 'Show' : 'Hide'} Balances</span>
        </button>
      </div>

      <div className="fg-accounts-grid">
        {/* ACCOUNT 1 BALANCE CARD */}
        <div style={s.account1Card}>
          <div style={s.cardGlow1} />
          <div style={s.cardTop}>
            <div style={s.accIdentity}>
              <div style={s.iconBadgeLight}>
                <BankIcon size={17} />
              </div>
              <div>
                <div style={s.accLabel}>Account 1 Balance</div>
                <div style={s.accSub}>State Bank of India •••• 4821</div>
              </div>
            </div>
            <span style={s.pillPrimary}>SENDER • INR</span>
          </div>

          <div style={s.balanceRow}>
            <div style={s.balanceMain} className="tabular-nums font-display">
              {hideBalances ? '₹ ••••••' : `₹${formattedInr}`}
            </div>
            <div style={s.currencyTag}>INR</div>
          </div>

          <div style={s.cardBottom}>
            <div style={s.metaText}>
              <span style={s.liveDotGreen} /> UPI Autopay Active
            </div>
            <button
              type="button"
              onClick={onTopUpAccount1}
              style={s.cardActionBtn}
              className="fg-btn"
              title="Add ₹25,000 demo funds to Account 1"
            >
              + Add ₹25k
            </button>
          </div>
        </div>

        {/* ACCOUNT 2 BALANCE CARD */}
        <div style={s.account2Card}>
          <div style={s.cardGlow2} />
          <div style={s.cardTop}>
            <div style={s.accIdentity}>
              <div style={s.iconBadgeTeal}>
                <WalletIcon size={17} />
              </div>
              <div>
                <div style={s.accLabel}>Account 2 Balance</div>
                <div style={s.accSub} className="font-mono">
                  {recipientAddress.slice(0, 6)}...{recipientAddress.slice(-4)}
                </div>
              </div>
            </div>
            <span style={s.pillTeal}>RECIPIENT • USDC</span>
          </div>

          <div style={s.balanceRow}>
            <div style={s.balanceMain} className="tabular-nums font-display">
              {hideBalances ? '$ ••••••' : `$${account2Usdc}`}
            </div>
            <div style={s.currencyTag}>USDC</div>
          </div>

          <div style={s.cardBottom}>
            <div style={s.metaText}>
              {account2InrValue && !hideBalances ? `≈ ₹${account2InrValue} INR` : 'Polygon Amoy Testnet'}
            </div>
            <div style={{ display: 'flex', gap: 6 }}>
              <button
                type="button"
                onClick={handleCopyAddress}
                style={s.cardActionBtn}
                className="fg-btn"
                title="Copy Account 2 wallet address"
              >
                <CopyIcon copied={copiedAddr} size={13} />
                <span>{copiedAddr ? 'Copied' : 'Copy'}</span>
              </button>
              <button
                type="button"
                onClick={onRefreshAccount2}
                disabled={loadingBalance}
                style={s.cardActionBtn}
                className="fg-btn"
                title="Refresh on-chain balance"
              >
                <RefreshIcon size={13} spinning={loadingBalance} />
                <span>{loadingBalance ? 'Syncing' : 'Refresh'}</span>
              </button>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
}

const s: Record<string, React.CSSProperties> = {
  wrapper: {
    display: 'flex',
    flexDirection: 'column',
    gap: 10,
  },
  headerRow: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  sectionTitle: {
    fontSize: 13,
    fontWeight: 700,
    textTransform: 'uppercase',
    letterSpacing: '0.06em',
    color: 'var(--text-muted)',
  },
  eyeBtn: {
    display: 'inline-flex',
    alignItems: 'center',
    gap: 6,
    border: '1px solid var(--border)',
    backgroundColor: 'var(--surface)',
    color: 'var(--text-secondary)',
    borderRadius: 999,
    padding: '5px 12px',
    fontSize: 12,
    fontWeight: 600,
    cursor: 'pointer',
  },
  account1Card: {
    position: 'relative',
    overflow: 'hidden',
    background: 'linear-gradient(135deg, #4c1d95 0%, #5b21b6 55%, #311068 100%)',
    borderRadius: 18,
    padding: '20px 22px',
    color: '#ffffff',
    boxShadow: '0 10px 26px rgba(91, 33, 182, 0.22)',
    display: 'flex',
    flexDirection: 'column',
    gap: 16,
  },
  account2Card: {
    position: 'relative',
    overflow: 'hidden',
    background: 'linear-gradient(135deg, #0f766e 0%, #0d5c56 55%, #064e3b 100%)',
    borderRadius: 18,
    padding: '20px 22px',
    color: '#ffffff',
    boxShadow: '0 10px 26px rgba(15, 118, 110, 0.2)',
    display: 'flex',
    flexDirection: 'column',
    gap: 16,
  },
  cardGlow1: {
    position: 'absolute',
    top: -40,
    right: -30,
    width: 140,
    height: 140,
    borderRadius: '50%',
    background: 'radial-gradient(circle, rgba(196,181,253,0.22) 0%, rgba(196,181,253,0) 70%)',
    pointerEvents: 'none',
  },
  cardGlow2: {
    position: 'absolute',
    top: -40,
    right: -30,
    width: 140,
    height: 140,
    borderRadius: '50%',
    background: 'radial-gradient(circle, rgba(153,246,228,0.2) 0%, rgba(153,246,228,0) 70%)',
    pointerEvents: 'none',
  },
  cardTop: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    gap: 8,
    position: 'relative',
  },
  accIdentity: {
    display: 'flex',
    alignItems: 'center',
    gap: 11,
  },
  iconBadgeLight: {
    width: 36,
    height: 36,
    borderRadius: 10,
    backgroundColor: 'rgba(255, 255, 255, 0.16)',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    color: '#ffffff',
  },
  iconBadgeTeal: {
    width: 36,
    height: 36,
    borderRadius: 10,
    backgroundColor: 'rgba(255, 255, 255, 0.16)',
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    color: '#ffffff',
  },
  accLabel: {
    fontSize: 13,
    fontWeight: 600,
    color: 'rgba(255, 255, 255, 0.92)',
  },
  accSub: {
    fontSize: 12,
    color: 'rgba(255, 255, 255, 0.72)',
    marginTop: 2,
  },
  pillPrimary: {
    fontSize: 10,
    fontWeight: 700,
    letterSpacing: '0.05em',
    padding: '4px 8px',
    borderRadius: 999,
    backgroundColor: 'rgba(255, 255, 255, 0.15)',
    color: '#ede9fe',
    whiteSpace: 'nowrap',
  },
  pillTeal: {
    fontSize: 10,
    fontWeight: 700,
    letterSpacing: '0.05em',
    padding: '4px 8px',
    borderRadius: 999,
    backgroundColor: 'rgba(255, 255, 255, 0.15)',
    color: '#ccfbf1',
    whiteSpace: 'nowrap',
  },
  balanceRow: {
    display: 'flex',
    alignItems: 'baseline',
    gap: 8,
    position: 'relative',
  },
  balanceMain: {
    fontSize: 30,
    fontWeight: 800,
    letterSpacing: '-0.02em',
    lineHeight: 1.1,
  },
  currencyTag: {
    fontSize: 13,
    fontWeight: 700,
    opacity: 0.85,
  },
  cardBottom: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 8,
    paddingTop: 10,
    borderTop: '1px solid rgba(255, 255, 255, 0.14)',
    position: 'relative',
  },
  metaText: {
    display: 'flex',
    alignItems: 'center',
    gap: 6,
    fontSize: 12,
    color: 'rgba(255, 255, 255, 0.8)',
    fontWeight: 500,
  },
  liveDotGreen: {
    width: 7,
    height: 7,
    borderRadius: '50%',
    backgroundColor: '#34d399',
    display: 'inline-block',
  },
  cardActionBtn: {
    display: 'inline-flex',
    alignItems: 'center',
    gap: 5,
    backgroundColor: 'rgba(255, 255, 255, 0.16)',
    color: '#ffffff',
    border: '1px solid rgba(255, 255, 255, 0.18)',
    borderRadius: 8,
    padding: '5px 10px',
    fontSize: 12,
    fontWeight: 600,
    cursor: 'pointer',
  },
};
