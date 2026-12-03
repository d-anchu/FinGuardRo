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

export const DEFAULT_DEMO_USER_ID = '11111111-1111-1111-1111-111111111111';
export const DEMO_ADMIN_USER_ID = '22222222-2222-2222-2222-222222222222';

export interface KycDocumentSummary {
  id: string;
  docType: string;
  filename: string;
  contentType: string;
  sizeBytes: number;
  status: string;
  message: string | null;
}

export interface KycStatusResponse {
  status: string;
  message: string;
  fullName: string | null;
  documentType: string | null;
  documentNumberMasked: string | null;
  documents: KycDocumentSummary[];
}

export interface AdminKycCase {
  id: string;
  user_id: string;
  state: string;
  aml_status: string;
  risk_level: string;
  full_name: string | null;
  declared_doc_type: string | null;
  declared_doc_number_masked: string | null;
  overall_risk_score: number;
  submitted_at: string | null;
  created_at: string;
}

export interface AdminAmlAlert {
  id: string;
  case_id: string;
  alert_type: string;
  severity: string;
  status: string;
  summary: string;
  assigned_to: string | null;
  resolution: string | null;
  created_at: string;
  resolved_at: string | null;
}
