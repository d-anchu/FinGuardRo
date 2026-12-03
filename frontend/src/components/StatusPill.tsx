// No unused React import needed in React 18+

export function StatusPill({ status }: { status: string }) {
  const map: Record<string, { bg: string; fg: string; dot: string; label: string }> = {
    AWAITING_PAYMENT: { bg: '#fef3c7', fg: '#92400e', dot: '#f59e0b', label: 'Awaiting Scan' },
    PAID: { bg: '#dbeafe', fg: '#1e40af', dot: '#3b82f6', label: 'Authorized' },
    USDC_ALLOCATED: { bg: '#e0e7ff', fg: '#3730a3', dot: '#6366f1', label: 'Converting' },
    CHAIN_SUBMITTED: { bg: '#ede9fe', fg: '#5b21b6', dot: '#7c3aed', label: 'Sending USDC' },
    COMPLETED: { bg: '#d1fae5', fg: '#065f46', dot: '#10b981', label: 'Delivered' },
    CHAIN_FAILED: { bg: '#fee2e2', fg: '#991b1b', dot: '#ef4444', label: 'Delayed' },
    EXPIRED: { bg: '#f1f5f9', fg: '#475569', dot: '#94a3b8', label: 'Expired' },
  };
  const s = map[status] || { bg: '#f1f5f9', fg: '#334155', dot: '#64748b', label: status };
  const isPulsing = ['AWAITING_PAYMENT', 'PAID', 'USDC_ALLOCATED', 'CHAIN_SUBMITTED'].includes(status);

  return (
    <span
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        gap: 6,
        backgroundColor: s.bg,
        color: s.fg,
        padding: '4px 10px',
        borderRadius: 999,
        fontSize: 12,
        fontWeight: 700,
        whiteSpace: 'nowrap',
      }}
    >
      <span
        className={isPulsing ? 'fg-pulse' : undefined}
        style={{
          width: 6,
          height: 6,
          borderRadius: '50%',
          backgroundColor: s.dot,
        }}
      />
      {s.label}
    </span>
  );
}

export function StepRow({
  done,
  active,
  title,
  subtitle,
  isLast = false,
}: {
  done: boolean;
  active: boolean;
  title: string;
  subtitle: string;
  isLast?: boolean;
}) {
  return (
    <div style={{ display: 'flex', gap: 14, position: 'relative' }}>
      <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center' }}>
        <div
          style={{
            width: 28,
            height: 28,
            borderRadius: '50%',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            fontSize: 13,
            fontWeight: 800,
            backgroundColor: done ? '#10b981' : active ? '#5b21b6' : '#f1f5f9',
            color: done || active ? '#ffffff' : '#94a3b8',
            border: done || active ? 'none' : '1.5px solid #cbd5e1',
            boxShadow: active ? '0 0 0 4px rgba(124, 58, 237, 0.16)' : undefined,
            zIndex: 1,
          }}
        >
          {done ? '✓' : active ? '•' : ''}
        </div>
        {!isLast && (
          <div
            style={{
              width: 2,
              flex: 1,
              minHeight: 22,
              backgroundColor: done ? '#10b981' : '#e2e8f0',
              margin: '4px 0',
            }}
          />
        )}
      </div>
      <div style={{ paddingBottom: isLast ? 0 : 16, paddingTop: 2 }}>
        <div
          style={{
            fontWeight: 600,
            fontSize: 14,
            color: done || active ? '#0f172a' : '#64748b',
          }}
        >
          {title}
        </div>
        <div style={{ fontSize: 12.5, color: '#64748b', marginTop: 2 }}>{subtitle}</div>
      </div>
    </div>
  );
}
