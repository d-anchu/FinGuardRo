export const DEFAULT_RECIPIENT = '0xB774B2443eBFDC942C8F7760Bf1f6cd54D47e3fA';
export const INITIAL_ACCOUNT1_INR = 150000;

export interface FxQuote {
  id: string;
  rate: number;
  source: string;
  expiresAt: string;
}

export interface PaymentRecord {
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

export interface TxDetails {
  txHash?: string;
  usdcAmount?: number;
  exchangeRate?: number;
  blockchainStatus?: string;
  blockNumber?: number;
  error?: string;
}
