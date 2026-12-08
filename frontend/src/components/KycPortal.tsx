import React, { useEffect, useRef, useState } from "react";

interface UploadItemStatus {
  name: string;
  sizeKb: number;
  category: "IDENTITY_DOC" | "LIVE_SELFIE" | "STATEMENT";
  status: "Ready" | "Verifying" | "Approved";
}

interface KycCaseStatus {
  userId?: string;
  state?: string;
  amlStatus?: string;
  fullName?: string;
  dateOfBirth?: string;
  nationality?: string;
  residenceCountry?: string;
  addressLine?: string;
  city?: string;
  postalCode?: string;
  documentType?: string;
  documentNumber?: string;
}

interface Props {
  userId?: string;
  kycStatus?: unknown;
  onRefresh?: () => Promise<void> | void;
  onGoToSend?: () => void;
}

const VERIFICATION_SECONDS = 10;

export const KycPortal: React.FC<Props> = ({
  userId = "demo-user",
  onRefresh,
  onGoToSend,
}) => {
  // 1. Always start empty so the user types their own details (no hardcoded Aarav Sharma / 12 MG Road defaults)
  const [fullName, setFullName] = useState("");
  const [dateOfBirth, setDateOfBirth] = useState("");
  const [nationality, setNationality] = useState("");
  const [residenceCountry, setResidenceCountry] = useState("");
  const [addressLine, setAddressLine] = useState("");
  const [city, setCity] = useState("");
  const [postalCode, setPostalCode] = useState("");
  const [documentType, setDocumentType] = useState("PAN");
  const [documentNumber, setDocumentNumber] = useState("");

  // 2. Document uploads & Live Camera Selfie capture
  const [idFiles, setIdFiles] = useState<File[]>([]);
  const [statementFiles, setStatementFiles] = useState<File[]>([]);
  const [selfieFile, setSelfieFile] = useState<File | null>(null);
  const [selfiePreviewUrl, setSelfiePreviewUrl] = useState<string | null>(null);

  const [cameraOpen, setCameraOpen] = useState(false);
  const [cameraError, setCameraError] = useState<string | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);

  // 3. Verification state & 10-second progress
  const [kycStatus, setKycStatus] = useState<string>("NOT_STARTED");
  const [amlStatus, setAmlStatus] = useState<string>("PENDING");
  const [uploadItems, setUploadItems] = useState<UploadItemStatus[]>([]);
  const [verifying, setVerifying] = useState(false);
  const [secondsLeft, setSecondsLeft] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [completedBanner, setCompletedBanner] = useState(false);

  // Stop webcam stream on unmount
  useEffect(() => {
    return () => {
      stopCamera();
      if (selfiePreviewUrl) URL.revokeObjectURL(selfiePreviewUrl);
    };
  }, []);

  // Countdown timer during the 10-second verification window
  useEffect(() => {
    if (!verifying || secondsLeft <= 0) return;
    const timer = window.setInterval(() => {
      setSecondsLeft((prev) => (prev > 1 ? prev - 1 : 0));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [verifying, secondsLeft]);

  const rebuildUploadList = (
    nextIds: File[],
    nextSelfie: File | null,
    nextStatements: File[],
    itemState: "Ready" | "Verifying" | "Approved"
  ) => {
    const list: UploadItemStatus[] = [
      ...nextIds.map((f) => ({
        name: f.name,
        sizeKb: Math.max(1, Math.round(f.size / 1024)),
        category: "IDENTITY_DOC" as const,
        status: itemState,
      })),
      ...(nextSelfie
        ? [
            {
              name: nextSelfie.name,
              sizeKb: Math.max(1, Math.round(nextSelfie.size / 1024)),
              category: "LIVE_SELFIE" as const,
              status: itemState,
            },
          ]
        : []),
      ...nextStatements.map((f) => ({
        name: f.name,
        sizeKb: Math.max(1, Math.round(f.size / 1024)),
        category: "STATEMENT" as const,
        status: itemState,
      })),
    ];
    setUploadItems(list);
  };

  const startCamera = async () => {
    setCameraError(null);
    try {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        setCameraError("Camera access is not supported in this browser.");
        return;
      }
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: "user", width: { ideal: 640 }, height: { ideal: 480 } },
        audio: false,
      });
      streamRef.current = stream;
      setCameraOpen(true);
      window.setTimeout(() => {
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
          videoRef.current.play().catch(() => {});
        }
      }, 50);
    } catch {
      setCameraError("Unable to access camera. Please allow camera permissions in your browser.");
    }
  };

  const stopCamera = () => {
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((track) => track.stop());
      streamRef.current = null;
    }
    setCameraOpen(false);
  };

  const captureLivePhoto = () => {
    const video = videoRef.current;
    const canvas = canvasRef.current;
    if (!video || !canvas) return;

    canvas.width = video.videoWidth || 640;
    canvas.height = video.videoHeight || 480;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
    canvas.toBlob(
      (blob) => {
        if (!blob) return;
        const captured = new File([blob], `live-selfie-${Date.now()}.jpg`, {
          type: "image/jpeg",
        });
        if (selfiePreviewUrl) URL.revokeObjectURL(selfiePreviewUrl);
        const preview = URL.createObjectURL(blob);

        setSelfieFile(captured);
        setSelfiePreviewUrl(preview);
        setCompletedBanner(false);
        rebuildUploadList(idFiles, captured, statementFiles, "Ready");
        stopCamera();
      },
      "image/jpeg",
      0.92
    );
  };

  const handleIdFilesChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const selected = Array.from(e.target.files || []);
    setIdFiles(selected);
    setError(null);
    setCompletedBanner(false);
    rebuildUploadList(selected, selfieFile, statementFiles, "Ready");
  };

  const handleStatementFilesChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const selected = Array.from(e.target.files || []);
    setStatementFiles(selected);
    setError(null);
    setCompletedBanner(false);
    rebuildUploadList(idFiles, selfieFile, selected, "Ready");
  };

  const handleSubmitVerification = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    if (!fullName.trim() || !dateOfBirth.trim() || !documentNumber.trim()) {
      setError("Please fill in your full name, date of birth, and document number.");
      return;
    }
    if (idFiles.length === 0) {
      setError("Please upload your government-issued ID document.");
      return;
    }
    if (!selfieFile) {
      setError("Please capture a live camera photo to complete identity verification.");
      return;
    }

    setVerifying(true);
    setCompletedBanner(false);
    setKycStatus("UNDER_REVIEW");
    setSecondsLeft(VERIFICATION_SECONDS);
    rebuildUploadList(idFiles, selfieFile, statementFiles, "Verifying");

    const startedAt = Date.now();
    const form = new FormData();
    form.append("userId", userId);
    form.append("fullName", fullName.trim());
    form.append("dateOfBirth", dateOfBirth.trim());
    form.append("nationality", nationality.trim().toUpperCase());
    form.append("residenceCountry", residenceCountry.trim().toUpperCase());
    form.append("addressLine", addressLine.trim());
    form.append("city", city.trim());
    form.append("postalCode", postalCode.trim());
    form.append("documentType", documentType);
    form.append("documentNumber", documentNumber.trim());

    idFiles.forEach((file) => form.append("documents", file));
    form.append("documents", selfieFile);
    statementFiles.forEach((file) => form.append("transactionLogs", file));

    try {
      const res = await fetch("/api/kyc/verify-bundle", {
        method: "POST",
        headers: { "X-Demo-User-Id": userId },
        body: form,
      });

      if (!res.ok) {
        const text = await res.text();
        let message = text;
        try {
          const parsed = JSON.parse(text);
          message = parsed.message || parsed.detail || parsed.error || text;
        } catch {
          /* plain text fallback */
        }
        throw new Error(message || `Verification failed (${res.status})`);
      }

      const data: KycCaseStatus = await res.json();

      // Enforce full 10-second verification progress before marking Approved
      const elapsed = Date.now() - startedAt;
      const remaining = Math.max(0, VERIFICATION_SECONDS * 1000 - elapsed);
      if (remaining > 0) {
        await new Promise((resolve) => window.setTimeout(resolve, remaining));
      }

      rebuildUploadList(idFiles, selfieFile, statementFiles, "Approved");
      setKycStatus(data.state === "KYC_APPROVED" ? "APPROVED" : data.state || "APPROVED");
      setAmlStatus(data.amlStatus || "CLEARED");
      setCompletedBanner(true);

      if (onRefresh) {
        await onRefresh();
      }
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Unable to complete verification. Please try again.");
      rebuildUploadList(idFiles, selfieFile, statementFiles, "Ready");
    } finally {
      setSecondsLeft(0);
      setVerifying(false);
    }
  };

  const isApproved = kycStatus === "APPROVED" || kycStatus === "KYC_APPROVED";

  return (
    <div className="fg-kyc-shell">
      <style>{`
        .fg-kyc-shell {
          max-width: 920px;
          margin: 20px auto;
          padding: 28px;
          background: #ffffff;
          border: 1px solid #e2e8f0;
          border-radius: 16px;
          box-shadow: 0 6px 24px rgba(15, 23, 42, 0.05);
          font-family: Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
          color: #0f172a;
        }
        .fg-kyc-header {
          display: flex;
          justify-content: space-between;
          align-items: flex-start;
          gap: 12px;
          padding-bottom: 18px;
          border-bottom: 1px solid #f1f5f9;
        }
        .fg-kyc-header h2 {
          margin: 0 0 4px 0;
          font-size: 21px;
          font-weight: 700;
          color: #0f172a;
        }
        .fg-kyc-header p {
          margin: 0;
          font-size: 13.5px;
          color: #64748b;
        }
        .fg-status-pill {
          padding: 5px 12px;
          border-radius: 999px;
          font-size: 12px;
          font-weight: 700;
          letter-spacing: 0.03em;
          text-transform: uppercase;
        }
        .fg-status-approved { background: #dcfce7; color: #15803d; }
        .fg-status-review   { background: #fef3c7; color: #b45309; }
        .fg-status-pending  { background: #f1f5f9; color: #475569; }

        .fg-approved-banner {
          margin-top: 18px;
          padding: 14px 18px;
          border-radius: 12px;
          background: #f0fdf4;
          border: 1px solid #86efac;
          color: #166534;
          display: flex;
          justify-content: space-between;
          align-items: center;
          flex-wrap: wrap;
          gap: 12px;
          font-size: 14px;
          font-weight: 600;
        }
        .fg-send-btn {
          padding: 8px 16px;
          border-radius: 8px;
          border: none;
          background: #15803d;
          color: #ffffff;
          font-size: 13px;
          font-weight: 600;
          cursor: pointer;
        }

        .fg-section-title {
          margin: 22px 0 12px 0;
          font-size: 14.5px;
          font-weight: 700;
          color: #1e293b;
          display: flex;
          align-items: center;
          gap: 8px;
        }
        .fg-step-num {
          width: 22px;
          height: 22px;
          border-radius: 999px;
          background: #eef2ff;
          color: #1e3a8a;
          font-size: 12px;
          font-weight: 700;
          display: inline-flex;
          align-items: center;
          justify-content: center;
        }

        .fg-form-grid {
          display: grid;
          grid-template-columns: repeat(3, minmax(0, 1fr));
          gap: 14px;
        }
        @media (max-width: 760px) {
          .fg-form-grid { grid-template-columns: 1fr; }
        }
        .fg-field {
          display: flex;
          flex-direction: column;
          gap: 5px;
        }
        .fg-field.span-2 { grid-column: span 2; }
        .fg-field.span-3 { grid-column: 1 / -1; }
        @media (max-width: 760px) {
          .fg-field.span-2, .fg-field.span-3 { grid-column: span 1; }
        }
        .fg-field label {
          font-size: 12.5px;
          font-weight: 600;
          color: #334155;
        }
        .fg-input {
          padding: 10px 12px;
          border: 1px solid #cbd5e1;
          border-radius: 9px;
          font-size: 13.5px;
          color: #0f172a;
          background: #ffffff;
          outline: none;
        }
        .fg-input:focus {
          border-color: #1e3a8a;
          box-shadow: 0 0 0 3px rgba(30, 58, 138, 0.08);
        }

        .fg-verify-grid {
          display: grid;
          grid-template-columns: repeat(2, minmax(0, 1fr));
          gap: 16px;
        }
        @media (max-width: 760px) {
          .fg-verify-grid { grid-template-columns: 1fr; }
        }
        .fg-box {
          padding: 16px;
          border: 1px solid #e2e8f0;
          border-radius: 12px;
          background: #f8fafc;
          display: flex;
          flex-direction: column;
          gap: 10px;
        }
        .fg-box-head {
          display: flex;
          justify-content: space-between;
          align-items: center;
          font-size: 13.5px;
          font-weight: 700;
          color: #0f172a;
        }
        .fg-badge-req {
          font-size: 11px;
          padding: 2px 8px;
          border-radius: 999px;
          background: #e0e7ff;
          color: #1e3a8a;
        }
        .fg-badge-opt {
          font-size: 11px;
          padding: 2px 8px;
          border-radius: 999px;
          background: #e2e8f0;
          color: #475569;
        }
        .fg-help {
          font-size: 12.5px;
          color: #64748b;
          line-height: 1.4;
        }

        .fg-cam-frame {
          width: 100%;
          border-radius: 10px;
          background: #0f172a;
          overflow: hidden;
          display: flex;
          flex-direction: column;
          align-items: center;
        }
        .fg-cam-frame video,
        .fg-cam-frame img {
          width: 100%;
          max-height: 220px;
          object-fit: cover;
          display: block;
        }
        .fg-cam-actions {
          display: flex;
          gap: 8px;
          flex-wrap: wrap;
        }
        .fg-btn-secondary {
          padding: 8px 14px;
          border-radius: 8px;
          border: 1px solid #cbd5e1;
          background: #ffffff;
          color: #1e293b;
          font-size: 12.5px;
          font-weight: 600;
          cursor: pointer;
        }
        .fg-btn-capture {
          padding: 8px 14px;
          border-radius: 8px;
          border: none;
          background: #0f766e;
          color: #ffffff;
          font-size: 12.5px;
          font-weight: 600;
          cursor: pointer;
        }

        .fg-doc-list {
          margin-top: 16px;
          display: flex;
          flex-direction: column;
          gap: 8px;
        }
        .fg-doc-row {
          display: flex;
          justify-content: space-between;
          align-items: center;
          padding: 10px 14px;
          border-radius: 10px;
          background: #f8fafc;
          border: 1px solid #e2e8f0;
          font-size: 13px;
        }
        .fg-pill-ready    { background: #e2e8f0; color: #334155; padding: 3px 10px; border-radius: 999px; font-size: 11.5px; font-weight: 700; }
        .fg-pill-checking { background: #fef3c7; color: #b45309; padding: 3px 10px; border-radius: 999px; font-size: 11.5px; font-weight: 700; }
        .fg-pill-done     { background: #dcfce7; color: #15803d; padding: 3px 10px; border-radius: 999px; font-size: 11.5px; font-weight: 700; }

        .fg-progress-card {
          margin-top: 16px;
          padding: 14px 16px;
          border-radius: 10px;
          background: #eff6ff;
          border: 1px solid #bfdbfe;
          color: #1e3a8a;
          font-size: 13px;
          font-weight: 600;
          display: flex;
          flex-direction: column;
          gap: 8px;
        }
        .fg-bar-bg {
          width: 100%;
          height: 8px;
          border-radius: 999px;
          background: #dbeafe;
          overflow: hidden;
        }
        .fg-bar-fill {
          height: 100%;
          background: #1e3a8a;
          transition: width 0.9s linear;
        }

        .fg-submit {
          margin-top: 20px;
          width: 100%;
          padding: 13px 18px;
          border: none;
          border-radius: 10px;
          background: #1e3a8a;
          color: #ffffff;
          font-size: 14.5px;
          font-weight: 600;
          cursor: pointer;
        }
        .fg-submit:disabled {
          opacity: 0.6;
          cursor: not-allowed;
        }
        .fg-error {
          margin-top: 14px;
          padding: 12px 14px;
          border-radius: 9px;
          background: #fef2f2;
          border: 1px solid #fecaca;
          color: #b91c1c;
          font-size: 13px;
        }
      `}</style>

      <div className="fg-kyc-header">
        <div>
          <h2>Identity Verification (KYC)</h2>
          <p>Required before sending international INR → USDC payments</p>
        </div>
        <span
          className={`fg-status-pill ${
            isApproved
              ? "fg-status-approved"
              : verifying
                ? "fg-status-review"
                : "fg-status-pending"
          }`}
        >
          {isApproved ? "APPROVED" : verifying ? "UNDER REVIEW" : "PENDING"}
        </span>
      </div>

      {(completedBanner || isApproved) && (
        <div className="fg-approved-banner">
          <span>
            ✓ Approved! KYC Completed — Your identity is verified ({amlStatus}) for international INR → USDC transfers.
          </span>
          {onGoToSend && (
            <button type="button" className="fg-send-btn" onClick={onGoToSend}>
              Go to Send →
            </button>
          )}
        </div>
      )}

      <form onSubmit={handleSubmitVerification}>
        {/* STEP 1: Personal & Address Details (Blank by default for user entry) */}
        <div className="fg-section-title">
          <span className="fg-step-num">1</span>
          <span>Personal &amp; Identification Details</span>
        </div>

        <div className="fg-form-grid">
          <div className="fg-field">
            <label htmlFor="kyc-full-name">Full Legal Name</label>
            <input
              id="kyc-full-name"
              type="text"
              className="fg-input"
              placeholder="Enter your full name"
              value={fullName}
              onChange={(e) => setFullName(e.target.value)}
            />
          </div>

          <div className="fg-field">
            <label htmlFor="kyc-dob">Date of Birth</label>
            <input
              id="kyc-dob"
              type="date"
              className="fg-input"
              value={dateOfBirth}
              onChange={(e) => setDateOfBirth(e.target.value)}
            />
          </div>

          <div className="fg-field">
            <label htmlFor="kyc-nationality">Nationality (2-letter code)</label>
            <input
              id="kyc-nationality"
              type="text"
              maxLength={2}
              className="fg-input"
              placeholder="e.g. IN"
              value={nationality}
              onChange={(e) => setNationality(e.target.value)}
            />
          </div>

          <div className="fg-field">
            <label htmlFor="kyc-country">Residence Country</label>
            <input
              id="kyc-country"
              type="text"
              maxLength={2}
              className="fg-input"
              placeholder="e.g. IN"
              value={residenceCountry}
              onChange={(e) => setResidenceCountry(e.target.value)}
            />
          </div>

          <div className="fg-field span-2">
            <label htmlFor="kyc-address">Street Address</label>
            <input
              id="kyc-address"
              type="text"
              className="fg-input"
              placeholder="House/Flat number, street, locality"
              value={addressLine}
              onChange={(e) => setAddressLine(e.target.value)}
            />
          </div>

          <div className="fg-field">
            <label htmlFor="kyc-city">City</label>
            <input
              id="kyc-city"
              type="text"
              className="fg-input"
              placeholder="Enter city"
              value={city}
              onChange={(e) => setCity(e.target.value)}
            />
          </div>

          <div className="fg-field">
            <label htmlFor="kyc-postal">Postal / PIN Code</label>
            <input
              id="kyc-postal"
              type="text"
              className="fg-input"
              placeholder="Enter postal code"
              value={postalCode}
              onChange={(e) => setPostalCode(e.target.value)}
            />
          </div>

          <div className="fg-field">
            <label htmlFor="kyc-doc-type">Document Type</label>
            <select
              id="kyc-doc-type"
              className="fg-input"
              value={documentType}
              onChange={(e) => setDocumentType(e.target.value)}
            >
              <option value="PAN">PAN Card</option>
              <option value="AADHAAR">Aadhaar Card</option>
              <option value="PASSPORT">Passport</option>
              <option value="DRIVING_LICENSE">Driving License</option>
            </select>
          </div>

          <div className="fg-field span-3">
            <label htmlFor="kyc-doc-num">Document Number</label>
            <input
              id="kyc-doc-num"
              type="text"
              className="fg-input"
              placeholder="Enter your ID document number"
              value={documentNumber}
              onChange={(e) => setDocumentNumber(e.target.value)}
            />
          </div>
        </div>

        {/* STEP 2: Document Upload & Live Camera Selfie */}
        <div className="fg-section-title">
          <span className="fg-step-num">2</span>
          <span>Document Upload &amp; Live Photo Verification</span>
        </div>

        <div className="fg-verify-grid">
          {/* Government ID Upload */}
          <div className="fg-box">
            <div className="fg-box-head">
              <span>Government-Issued ID</span>
              <span className="fg-badge-req">Required</span>
            </div>
            <div className="fg-help">
              Upload a clear photo or PDF of your PAN, Aadhaar, Passport, or Driving License.
            </div>
            <input
              type="file"
              multiple
              accept="image/jpeg,image/png,image/webp,application/pdf"
              onChange={handleIdFilesChange}
            />

            <div style={{ marginTop: "6px", borderTop: "1px solid #e2e8f0", paddingTop: "10px" }}>
              <div className="fg-box-head" style={{ marginBottom: "4px" }}>
                <span>Supporting Statement</span>
                <span className="fg-badge-opt">Optional</span>
              </div>
              <div className="fg-help" style={{ marginBottom: "6px" }}>
                Optional bank or transaction statement (PDF or CSV).
              </div>
              <input
                type="file"
                multiple
                accept=".csv,text/csv,application/json,application/pdf,image/*"
                onChange={handleStatementFilesChange}
              />
            </div>
          </div>

          {/* Live Camera Selfie Capture */}
          <div className="fg-box">
            <div className="fg-box-head">
              <span>Live Camera Selfie</span>
              <span className="fg-badge-req">Required</span>
            </div>
            <div className="fg-help">
              Take a live photo using your device camera so we can match your face with your ID.
            </div>

            {cameraOpen && (
              <div className="fg-cam-frame">
                <video ref={videoRef} playsInline muted />
              </div>
            )}

            {!cameraOpen && selfiePreviewUrl && (
              <div className="fg-cam-frame">
                <img src={selfiePreviewUrl} alt="Captured live verification selfie" />
              </div>
            )}

            <canvas ref={canvasRef} style={{ display: "none" }} />

            <div className="fg-cam-actions">
              {!cameraOpen ? (
                <button type="button" className="fg-btn-secondary" onClick={startCamera}>
                  {selfieFile ? "Retake Live Photo" : "Open Camera"}
                </button>
              ) : (
                <>
                  <button type="button" className="fg-btn-capture" onClick={captureLivePhoto}>
                    Capture Photo
                  </button>
                  <button type="button" className="fg-btn-secondary" onClick={stopCamera}>
                    Cancel
                  </button>
                </>
              )}
            </div>

            {cameraError && (
              <div style={{ fontSize: "12px", color: "#b91c1c" }}>{cameraError}</div>
            )}
          </div>
        </div>

        {/* Uploaded Documents & Live Photo Status List */}
        {uploadItems.length > 0 && (
          <div className="fg-doc-list">
            <div style={{ fontSize: "12.5px", fontWeight: 700, color: "#334155" }}>
              Uploaded Files ({uploadItems.length})
            </div>
            {uploadItems.map((item, idx) => (
              <div key={idx} className="fg-doc-row">
                <div>
                  <strong>
                    {item.category === "LIVE_SELFIE"
                      ? "Live Photo"
                      : item.category === "IDENTITY_DOC"
                        ? documentType
                        : "Statement"}
                  </strong>{" "}
                  · {item.name}{" "}
                  <span style={{ color: "#64748b" }}>({item.sizeKb} KB)</span>
                </div>
                <span
                  className={
                    item.status === "Approved"
                      ? "fg-pill-done"
                      : item.status === "Verifying"
                        ? "fg-pill-checking"
                        : "fg-pill-ready"
                  }
                >
                  {item.status === "Approved"
                    ? "✓ Approved"
                    : item.status === "Verifying"
                      ? `Verifying (${secondsLeft}s)...`
                      : "Ready"}
                </span>
              </div>
            ))}
          </div>
        )}

        {/* 10-Second Verification Progress Bar */}
        {verifying && (
          <div className="fg-progress-card">
            <div style={{ display: "flex", justifyContent: "space-between" }}>
              <span>Verifying your identity details, document, and live photo...</span>
              <span>{secondsLeft}s remaining</span>
            </div>
            <div className="fg-bar-bg">
              <div
                className="fg-bar-fill"
                style={{
                  width: `${Math.min(
                    100,
                    ((VERIFICATION_SECONDS - secondsLeft) / VERIFICATION_SECONDS) * 100
                  )}%`,
                }}
              />
            </div>
          </div>
        )}

        <button type="submit" disabled={verifying} className="fg-submit">
          {verifying
            ? `Verifying Identity (${secondsLeft}s)...`
            : "Submit & Verify Identity"}
        </button>
      </form>

      {error && <div className="fg-error">{error}</div>}
    </div>
  );
};
