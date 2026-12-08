import React, { useEffect, useState } from 'react';
import { DEMO_ADMIN_USER_ID } from '../types';
import type { AdminAmlAlert, AdminKycCase } from '../types';

interface Props {
  onCaseUpdated: () => Promise<void>;
}

const ADMIN_HEADERS = {
  'X-Demo-User-Id': DEMO_ADMIN_USER_ID,
  'X-Demo-Role': 'ADMIN',
};

export function ComplianceAdmin({ onCaseUpdated }: Props) {
  const [subTab, setSubTab] = useState<'cases' | 'aml'>('cases');
  const [cases, setCases] = useState<AdminKycCase[]>([]);
  const [selectedCase, setSelectedCase] = useState<any | null>(null);
  const [alerts, setAlerts] = useState<AdminAmlAlert[]>([]);
  const [msg, setMsg] = useState<string>('');

  // Quick watchlist form
  const [wlName, setWlName] = useState('');
  const [wlType, setWlType] = useState<'SANCTIONS' | 'PEP' | 'ADVERSE_MEDIA'>('SANCTIONS');

  const loadCases = async () => {
    const res = await fetch('/api/admin/kyc/cases', { headers: ADMIN_HEADERS });
    if (res.ok) setCases(await res.json());
  };

  const loadAlerts = async () => {
    const res = await fetch('/api/admin/aml/alerts', { headers: ADMIN_HEADERS });
    if (res.ok) setAlerts(await res.json());
  };

  const openCase = async (id: string) => {
    const res = await fetch(`/api/admin/kyc/cases/${id}`, { headers: ADMIN_HEADERS });
    if (res.ok) setSelectedCase(await res.json());
  };

  useEffect(() => {
    loadCases();
    loadAlerts();
  }, []);

  const verifyDoc = async (docId: string, action: 'verify' | 'reject') => {
    setMsg('');
    const body = action === 'reject' ? JSON.stringify({ reason: 'Rejected by compliance officer' }) : undefined;
    const res = await fetch(`/api/admin/kyc/documents/${docId}/${action}`, {
      method: 'POST',
      headers: { ...ADMIN_HEADERS, ...(body ? { 'Content-Type': 'application/json' } : {}) },
      body,
    });
    if (res.ok) {
      setMsg(`Document ${action === 'verify' ? 'verified' : 'rejected'}.`);
      if (selectedCase?.case?.id) await openCase(selectedCase.case.id);
      await loadCases();
      await onCaseUpdated();
    }
  };

  const decideCase = async (caseId: string, decision: 'APPROVE' | 'REJECT' | 'REQUEST_RESUBMISSION') => {
    setMsg('');
    const res = await fetch(`/api/admin/kyc/cases/${caseId}/decision`, {
      method: 'POST',
      headers: { ...ADMIN_HEADERS, 'Content-Type': 'application/json' },
      body: JSON.stringify({ decision, note: `Reviewed in FinGuard console (${decision})` }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      setMsg(data.message || `Decision failed (${res.status})`);
      return;
    }
    setMsg(`Case updated: ${decision}`);
    await openCase(caseId);
    await loadCases();
    await onCaseUpdated();
  };

  const actAlert = async (alertId: string, action: 'start' | 'escalate' | 'resolve', resolution?: string) => {
    const body = resolution ? JSON.stringify({ resolution, note: 'Resolved in console' }) : undefined;
    const res = await fetch(`/api/admin/aml/alerts/${alertId}/${action}`, {
      method: 'POST',
      headers: { ...ADMIN_HEADERS, ...(body ? { 'Content-Type': 'application/json' } : {}) },
      body,
    });
    if (res.ok) {
      setMsg(`Alert ${action}ed.`);
      await loadAlerts();
      await loadCases();
      await onCaseUpdated();
    }
  };

  const addWatchlistAndRescreen = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!wlName.trim()) return;
    await fetch('/api/admin/aml/watchlist', {
      method: 'POST',
      headers: { ...ADMIN_HEADERS, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        listType: wlType,
        name: wlName.trim(),
        aliases: [],
        country: 'IN',
        source: 'MANUAL-CONSOLE',
        category: 'COMPLIANCE',
        detail: 'Added via FinGuard Compliance Console',
      }),
    });
    const res = await fetch('/api/admin/aml/rescreen', { method: 'POST', headers: ADMIN_HEADERS });
    const data = await res.json().catch(() => ({}));
    setWlName('');
    setMsg(`Watchlist updated & rescreened (newly flagged: ${data.customersNewlyFlagged ?? 0}).`);
    await loadAlerts();
    await loadCases();
    await onCaseUpdated();
  };

  return (
    <div style={st.card} className="fg-fade-up">
      <div style={st.header}>
        <div>
          <h2 style={st.title}>Compliance Back-Office (KYC & AML)</h2>
          <p style={st.sub}>Review documents, approve/reject KYC cases, and manage AML alerts & watchlists</p>
        </div>
        <div style={{ display: 'flex', gap: 6 }}>
          <button
            type="button"
            onClick={() => { setSubTab('cases'); loadCases(); }}
            style={subTab === 'cases' ? st.tabActive : st.tab}
            className="fg-btn"
          >
            KYC Cases ({cases.length})
          </button>
          <button
            type="button"
            onClick={() => { setSubTab('aml'); loadAlerts(); }}
            style={subTab === 'aml' ? st.tabActive : st.tab}
            className="fg-btn"
          >
            AML & Watchlist ({alerts.length})
          </button>
        </div>
      </div>

      {msg && <div style={st.banner}>{msg}</div>}

      {subTab === 'cases' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          {cases.length === 0 && <div style={st.empty}>No KYC cases submitted yet.</div>}
          {cases.map((c) => (
            <div key={c.id} style={st.row} onClick={() => openCase(c.id)}>
              <div>
                <strong>{c.full_name || c.user_id}</strong>
                <div style={{ fontSize: 12, color: 'var(--text-secondary)' }}>
                  {c.declared_doc_type || '—'} {c.declared_doc_number_masked || ''} · Risk: {c.risk_level} ({c.overall_risk_score})
                </div>
              </div>
              <div style={{ textAlign: 'right', fontSize: 12 }}>
                <div><strong>{c.state}</strong></div>
                <div style={{ color: 'var(--text-secondary)' }}>AML: {c.aml_status}</div>
              </div>
            </div>
          ))}

          {selectedCase && (
            <div style={st.detailBox}>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 }}>
                <strong>Case: {selectedCase.case?.full_name} ({selectedCase.case?.state})</strong>
                <div style={{ display: 'flex', gap: 6 }}>
                  <button type="button" onClick={() => decideCase(selectedCase.case.id, 'APPROVE')} style={st.btnOk} className="fg-btn">Approve</button>
                  <button type="button" onClick={() => decideCase(selectedCase.case.id, 'REQUEST_RESUBMISSION')} style={st.btnWarn} className="fg-btn">Resubmit</button>
                  <button type="button" onClick={() => decideCase(selectedCase.case.id, 'REJECT')} style={st.btnErr} className="fg-btn">Reject</button>
                </div>
              </div>
              {(selectedCase.documents || []).map((d: any) => (
                <div key={d.id} style={st.docRow}>
                  <div>
                    <strong>{d.doc_type}</strong> · {d.original_filename} — <span>{d.status}</span>
                  </div>
                  {d.status !== 'VERIFIED' && (
                    <div style={{ display: 'flex', gap: 6 }}>
                      <button type="button" onClick={() => verifyDoc(d.id, 'verify')} style={st.btnOk} className="fg-btn">Verify Doc</button>
                      <button type="button" onClick={() => verifyDoc(d.id, 'reject')} style={st.btnErr} className="fg-btn">Reject Doc</button>
                    </div>
                  )}
                </div>
              ))}
              {selectedCase.case?.decision_reason && (() => {
                try {
                  const bundle = JSON.parse(selectedCase.case.decision_reason);
                  return (
                    <div style={{ marginTop: 10, padding: 10, backgroundColor: '#ffffff', borderRadius: 8, border: '1px solid var(--border)', fontSize: 12 }}>
                      <div style={{ fontWeight: 700, marginBottom: 4 }}>Triangulated KYC & Biometric Summary</div>
                      <div>
                        Name: <strong>{bundle.nameConsistent ? 'PASS' : 'MISMATCH'}</strong> ·
                        DOB: <strong>{bundle.dobConsistent ? 'PASS' : 'MISMATCH'}</strong> ·
                        Address: <strong>{bundle.addressConsistent ? 'PASS' : 'REVIEW'}</strong> ·
                        Faces: <strong>{bundle.allFacesMatched ? 'MATCHED' : 'FAILED'}</strong>
                      </div>
                      {bundle.faceSimilarityByDoc && (
                        <div style={{ marginTop: 4 }}>
                          Face Similarities: {Object.entries(bundle.faceSimilarityByDoc).map(([k, v]: any) => `${k}: ${(Number(v) * 100).toFixed(1)}%`).join(' | ')}
                        </div>
                      )}
                      {Array.isArray(bundle.reasonCodes) && bundle.reasonCodes.length > 0 && (
                        <div style={{ marginTop: 4, color: '#991b1b' }}>
                          Reason Codes: {bundle.reasonCodes.join(', ')}
                        </div>
                      )}
                    </div>
                  );
                } catch {
                  return <div style={{ marginTop: 8, fontSize: 12 }}>Reason: {selectedCase.case.decision_reason}</div>;
                }
              })()}
            </div>
          )}
        </div>
      )}

      {subTab === 'aml' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <form onSubmit={addWatchlistAndRescreen} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <select style={st.input} value={wlType} onChange={(e) => setWlType(e.target.value as any)}>
              <option value="SANCTIONS">SANCTIONS</option>
              <option value="PEP">PEP</option>
              <option value="ADVERSE_MEDIA">ADVERSE_MEDIA</option>
            </select>
            <input
              style={{ ...st.input, flex: 1, minWidth: 180 }}
              placeholder="Add watchlist name & rescreen..."
              value={wlName}
              onChange={(e) => setWlName(e.target.value)}
            />
            <button type="submit" style={st.tabActive} className="fg-btn">Add & Rescreen</button>
          </form>

          {alerts.length === 0 && <div style={st.empty}>No AML alerts.</div>}
          {alerts.map((a) => (
            <div key={a.id} style={st.row}>
              <div>
                <strong>{a.alert_type}</strong> ({a.severity}) · {a.status}
                <div style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{a.summary}</div>
              </div>
              <div style={{ display: 'flex', gap: 6 }}>
                <button type="button" onClick={() => actAlert(a.id, 'start')} style={st.tab} className="fg-btn">Investigate</button>
                <button type="button" onClick={() => actAlert(a.id, 'resolve', 'FALSE_POSITIVE')} style={st.btnOk} className="fg-btn">False Positive</button>
                <button type="button" onClick={() => actAlert(a.id, 'resolve', 'TRUE_MATCH')} style={st.btnErr} className="fg-btn">Confirm Match</button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

const st: Record<string, React.CSSProperties> = {
  card: {
    backgroundColor: '#ffffff',
    borderRadius: 16,
    border: '1px solid var(--border)',
    padding: 24,
    display: 'flex',
    flexDirection: 'column',
    gap: 16,
  },
  header: { display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', flexWrap: 'wrap', gap: 12 },
  title: { margin: 0, fontSize: 18, fontWeight: 700 },
  sub: { margin: '4px 0 0', fontSize: 13, color: 'var(--text-secondary)' },
  tab: { padding: '7px 12px', borderRadius: 8, border: '1px solid var(--border)', background: '#fff', fontSize: 12, fontWeight: 600, cursor: 'pointer' },
  tabActive: { padding: '7px 12px', borderRadius: 8, border: 'none', background: 'var(--primary, #4f46e5)', color: '#fff', fontSize: 12, fontWeight: 600, cursor: 'pointer' },
  banner: { padding: '9px 12px', borderRadius: 8, background: '#f0fdf4', border: '1px solid #bbf7d0', color: '#166534', fontSize: 13 },
  empty: { padding: 20, textAlign: 'center', color: 'var(--text-secondary)', fontSize: 13 },
  row: { display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '10px 14px', borderRadius: 10, border: '1px solid var(--border)', cursor: 'pointer' },
  detailBox: { padding: 14, borderRadius: 10, background: '#f8fafc', border: '1px solid var(--border)' },
  docRow: { display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '8px 10px', background: '#fff', borderRadius: 8, marginTop: 6, fontSize: 13 },
  input: { padding: '8px 10px', borderRadius: 8, border: '1px solid var(--border)', fontSize: 13 },
  btnOk: { padding: '6px 10px', borderRadius: 7, border: 'none', background: '#16a34a', color: '#fff', fontSize: 12, fontWeight: 600, cursor: 'pointer' },
  btnWarn: { padding: '6px 10px', borderRadius: 7, border: 'none', background: '#d97706', color: '#fff', fontSize: 12, fontWeight: 600, cursor: 'pointer' },
  btnErr: { padding: '6px 10px', borderRadius: 7, border: 'none', background: '#dc2626', color: '#fff', fontSize: 12, fontWeight: 600, cursor: 'pointer' },
};
