import React, { useState } from 'react';
import type { KycStatusResponse } from '../types';
import { TriangulatedKycPortal } from './TriangulatedKycPortal';

interface Props {
  userId: string;
  kycStatus: KycStatusResponse | null;
  onRefresh: () => Promise<void>;
  onGoToSend: () => void;
}

const DOC_TYPES = ['PAN', 'AADHAAR', 'PASSPORT', 'DRIVING_LICENCE', 'VOTER_ID'] as const;

export function KycPortal({ userId, kycStatus, onRefresh, onGoToSend }: Props) {
  const [fullName, setFullName] = useState('Aarav Sharma');
  const [dateOfBirth, setDateOfBirth] = useState('1995-05-15');
  const [nationality, setNationality] = useState('IN');
  const [residenceCountry, setResidenceCountry] = useState('IN');
  const [addressLine, setAddressLine] = useState('12 MG Road');
  const [city, setCity] = useState('Bengaluru');
  const [postalCode, setPostalCode] = useState('560001');
  const [docType, setDocType] = useState<string>('PAN');
  const [docNumber, setDocNumber] = useState('ABCDE1234F');
  const [file, setFile] = useState<File | null>(null);

  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  const status = kycStatus?.status ?? 'NOT_STARTED';
  const isApproved = status === 'APPROVED';
  const isLocked = status === 'IN_PROGRESS' || status === 'UNDER_REVIEW' || isApproved;

  const handleSaveApplication = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setFeedback(null);
    try {
      const res = await fetch('/api/kyc/application', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json', 'X-Demo-User-Id': userId },
        body: JSON.stringify({
          fullName,
          dateOfBirth,
          nationality: nationality.toUpperCase(),
          residenceCountry: residenceCountry.toUpperCase(),
          addressLine,
          city,
          postalCode,
          docType,
          docNumber,
        }),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.message || data.error || `Error ${res.status}`);
      setFeedback({ kind: 'ok', text: 'Application saved. Now upload your ID document below.' });
      await onRefresh();
    } catch (err) {
      setFeedback({ kind: 'err', text: err instanceof Error ? err.message : 'Failed to save application' });
    } finally {
      setBusy(false);
    }
  };

  const handleUploadDoc = async () => {
    if (!file) {
      setFeedback({ kind: 'err', text: 'Choose a PNG, JPG, or PDF file first (min 300px, max 5MB).' });
      return;
    }
    setBusy(true);
    setFeedback(null);
    try {
      const form = new FormData();
      form.append('docType', docType);
      form.append('file', file);
      const res = await fetch('/api/kyc/documents', {
        method: 'POST',
        headers: { 'X-Demo-User-Id': userId },
        body: form,
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.message || data.error || `Upload failed (${res.status})`);
      setFile(null);
      setFeedback({ kind: 'ok', text: `Uploaded ${data.filename}. Click "Submit for Verification" when ready.` });
      await onRefresh();
    } catch (err) {
      setFeedback({ kind: 'err', text: err instanceof Error ? err.message : 'Upload failed' });
    } finally {
      setBusy(false);
    }
  };

  const handleSubmit = async () => {
    setBusy(true);
    setFeedback(null);
    try {
      const res = await fetch('/api/kyc/submit', {
        method: 'POST',
        headers: { 'X-Demo-User-Id': userId },
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.message || data.error || `Submit failed (${res.status})`);
      setFeedback({ kind: 'ok', text: 'Submitted! OCR & AML screening are running.' });
      await onRefresh();
    } catch (err) {
      setFeedback({ kind: 'err', text: err instanceof Error ? err.message : 'Submit failed' });
    } finally {
      setBusy(false);
    }
  };

  const badgeColors: Record<string, { bg: string; fg: string }> = {
    APPROVED: { bg: '#dcfce7', fg: '#166534' },
    UNDER_REVIEW: { bg: '#fef3c7', fg: '#92400e' },
    IN_PROGRESS: { bg: '#dbeafe', fg: '#1e40af' },
    ACTION_REQUIRED: { bg: '#ffedd5', fg: '#9a3412' },
    REJECTED: { bg: '#fee2e2', fg: '#991b1b' },
    DRAFT: { bg: '#f1f5f9', fg: '#334155' },
    NOT_STARTED: { bg: '#f1f5f9', fg: '#475569' },
  };
  const pill = badgeColors[status] || badgeColors.NOT_STARTED;

  return (
    <div style={box.card} className="fg-fade-up">
      <div style={box.header}>
        <div>
          <h2 style={box.title}>Identity Verification (KYC)</h2>
          <p style={box.sub}>Required before sending international INR → USDC payments</p>
        </div>
        <span style={{ ...box.pill, backgroundColor: pill.bg, color: pill.fg }}>{status}</span>
      </div>

      {kycStatus?.message && (
        <div style={isApproved ? box.okBanner : box.infoBanner}>
          <span>{kycStatus.message}</span>
          {isApproved && (
            <button type="button" onClick={onGoToSend} style={box.inlineBtn} className="fg-btn">
              Go to Send →
            </button>
          )}
        </div>
      )}

      {feedback && (
        <div style={feedback.kind === 'ok' ? box.okBanner : box.errBanner}>{feedback.text}</div>
      )}

      <form onSubmit={handleSaveApplication} style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
        <div style={box.grid2}>
          <label style={box.field}>
            <span style={box.label}>Full Name</span>
            <input style={box.input} value={fullName} onChange={(e) => setFullName(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>Date of Birth</span>
            <input type="date" style={box.input} value={dateOfBirth} onChange={(e) => setDateOfBirth(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>Nationality (2-letter)</span>
            <input style={box.input} maxLength={2} value={nationality} onChange={(e) => setNationality(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>Residence Country</span>
            <input style={box.input} maxLength={2} value={residenceCountry} onChange={(e) => setResidenceCountry(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>Address Line</span>
            <input style={box.input} value={addressLine} onChange={(e) => setAddressLine(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>City</span>
            <input style={box.input} value={city} onChange={(e) => setCity(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>Postal Code</span>
            <input style={box.input} value={postalCode} onChange={(e) => setPostalCode(e.target.value)} disabled={isLocked} required />
          </label>
          <label style={box.field}>
            <span style={box.label}>Document Type</span>
            <select style={box.input} value={docType} onChange={(e) => setDocType(e.target.value)} disabled={isLocked}>
              {DOC_TYPES.map((t) => (
                <option key={t} value={t}>{t}</option>
              ))}
            </select>
          </label>
        </div>

        <label style={box.field}>
          <span style={box.label}>Document Number</span>
          <input style={box.input} value={docNumber} onChange={(e) => setDocNumber(e.target.value)} disabled={isLocked} required />
        </label>

        {!isLocked && (
          <button type="submit" disabled={busy} style={box.primaryBtn} className="fg-btn">
            {busy ? 'Saving...' : '1. Save Application'}
          </button>
        )}
      </form>

      {/* Document Upload */}
      {!isLocked && (
        <div style={box.section}>
          <div style={{ fontWeight: 700, fontSize: 14, marginBottom: 8 }}>2. Upload ID Document (PNG / JPG / PDF)</div>
          <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
            <input
              type="file"
              accept="image/png,image/jpeg,application/pdf"
              onChange={(e) => setFile(e.target.files?.[0] || null)}
            />
            <button type="button" onClick={handleUploadDoc} disabled={busy} style={box.secondaryBtn} className="fg-btn">
              Upload Document
            </button>
            <button
              type="button"
              onClick={handleSubmit}
              disabled={busy || !(kycStatus?.documents?.length)}
              style={box.primaryBtn}
              className="fg-btn"
            >
              3. Submit for Verification
            </button>
          </div>
        </div>
      )}

      {/* Uploaded Documents List */}
      {kycStatus && kycStatus.documents.length > 0 && (
        <div style={box.section}>
          <div style={{ fontWeight: 700, fontSize: 13, marginBottom: 8, color: 'var(--text-secondary)' }}>
            Uploaded Documents
          </div>
          {kycStatus.documents.map((d) => (
            <div key={d.id} style={box.docRow}>
              <div>
                <strong>{d.docType}</strong> · {d.filename} ({Math.round(d.sizeBytes / 1024)} KB)
              </div>
              <span style={{ fontSize: 12, fontWeight: 700 }}>{d.status}</span>
            </div>
          ))}
        </div>
      )}

      <div style={{ marginTop: 16, borderTop: '1px solid var(--border)', paddingTop: 16 }}>
        <TriangulatedKycPortal userId={userId} />
      </div>
    </div>
  );
}

const box: Record<string, React.CSSProperties> = {
  card: {
    backgroundColor: '#ffffff',
    borderRadius: 16,
    border: '1px solid var(--border)',
    padding: 24,
    display: 'flex',
    flexDirection: 'column',
    gap: 16,
  },
  header: { display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 12 },
  title: { margin: 0, fontSize: 18, fontWeight: 700 },
  sub: { margin: '4px 0 0', fontSize: 13, color: 'var(--text-secondary)' },
  pill: { padding: '4px 10px', borderRadius: 999, fontSize: 12, fontWeight: 700 },
  infoBanner: {
    padding: '10px 14px',
    borderRadius: 10,
    backgroundColor: '#f8fafc',
    border: '1px solid var(--border)',
    fontSize: 13,
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  okBanner: {
    padding: '10px 14px',
    borderRadius: 10,
    backgroundColor: '#f0fdf4',
    border: '1px solid #bbf7d0',
    color: '#166534',
    fontSize: 13,
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  errBanner: {
    padding: '10px 14px',
    borderRadius: 10,
    backgroundColor: '#fef2f2',
    border: '1px solid #fecaca',
    color: '#991b1b',
    fontSize: 13,
  },
  grid2: { display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 12 },
  field: { display: 'flex', flexDirection: 'column', gap: 4 },
  label: { fontSize: 12, fontWeight: 600, color: 'var(--text-secondary)' },
  input: {
    padding: '9px 11px',
    borderRadius: 8,
    border: '1px solid var(--border)',
    fontSize: 13,
  },
  section: { borderTop: '1px solid var(--border)', paddingTop: 14 },
  docRow: {
    display: 'flex',
    justifyContent: 'space-between',
    padding: '8px 12px',
    borderRadius: 8,
    backgroundColor: '#f8fafc',
    fontSize: 13,
    marginBottom: 6,
  },
  primaryBtn: {
    padding: '10px 16px',
    borderRadius: 10,
    border: 'none',
    backgroundColor: 'var(--primary, #4f46e5)',
    color: '#ffffff',
    fontWeight: 600,
    fontSize: 13,
    cursor: 'pointer',
  },
  secondaryBtn: {
    padding: '9px 14px',
    borderRadius: 10,
    border: '1px solid var(--border)',
    backgroundColor: '#ffffff',
    fontWeight: 600,
    fontSize: 13,
    cursor: 'pointer',
  },
  inlineBtn: {
    padding: '6px 12px',
    borderRadius: 8,
    border: 'none',
    backgroundColor: '#166534',
    color: '#ffffff',
    fontSize: 12,
    fontWeight: 600,
    cursor: 'pointer',
  },
};
