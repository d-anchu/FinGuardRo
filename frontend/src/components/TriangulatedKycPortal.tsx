import React, { useEffect, useRef, useState } from "react";

export interface KycBundleResult {
  decision: "AUTO_APPROVED" | "MANUAL_REVIEW" | "REJECTED";
  riskScore: number;
  nameConsistent: boolean;
  minNameSimilarity: number;
  dobConsistent: boolean;
  normalizedDob: string | null;
  addressConsistent: boolean;
  addressSimilarity: number;
  pinCodeMatch: boolean;
  aadhaarChecksumValid: boolean;
  panFormatValid: boolean;
  dlFormatValid: boolean;
  faceSimilarityByDoc: Record<string, number>;
  allFacesMatched: boolean;
  extractedByDoc: Record<string, Record<string, string>>;
  reasonCodes: string[];
}

export const TriangulatedKycPortal: React.FC<{ userId: string }> = ({ userId }) => {
  const [aadhaar, setAadhaar] = useState<File | null>(null);
  const [pan, setPan] = useState<File | null>(null);
  const [drivingLicense, setDrivingLicense] = useState<File | null>(null);

  const [selfieBlob, setSelfieBlob] = useState<Blob | null>(null);
  const [selfiePreview, setSelfiePreview] = useState<string | null>(null);
  const [cameraActive, setCameraActive] = useState(false);

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<KycBundleResult | null>(null);

  const videoRef = useRef<HTMLVideoElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const streamRef = useRef<MediaStream | null>(null);

  useEffect(() => {
    return () => {
      streamRef.current?.getTracks().forEach((t) => t.stop());
      if (selfiePreview) URL.revokeObjectURL(selfiePreview);
    };
  }, [selfiePreview]);

  const startCamera = async () => {
    setError(null);
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "user" } });
      streamRef.current = stream;
      setCameraActive(true);
      requestAnimationFrame(() => {
        if (videoRef.current) videoRef.current.srcObject = stream;
      });
    } catch {
      setError("Camera access denied or unavailable. Please allow webcam permissions.");
    }
  };

  const captureSelfie = () => {
    const video = videoRef.current;
    const canvas = canvasRef.current;
    if (!video || !canvas) return;
    canvas.width = video.videoWidth || 640;
    canvas.height = video.videoHeight || 480;
    canvas.getContext("2d")?.drawImage(video, 0, 0);
    canvas.toBlob(
      (blob) => {
        if (blob) {
          setSelfieBlob(blob);
          setSelfiePreview(URL.createObjectURL(blob));
        }
        streamRef.current?.getTracks().forEach((t) => t.stop());
        setCameraActive(false);
      },
      "image/jpeg",
      0.92
    );
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!aadhaar && !pan && !drivingLicense) {
      setError("Please upload at least one document (Aadhaar, PAN or Driving License).");
      return;
    }
    if (!selfieBlob) {
      setError("Please capture your live selfie.");
      return;
    }

    setLoading(true);
    setError(null);
    const form = new FormData();
    form.append("userId", userId);
    if (aadhaar) form.append("aadhaar", aadhaar);
    if (pan) form.append("pan", pan);
    if (drivingLicense) form.append("drivingLicense", drivingLicense);
    form.append("selfie", selfieBlob, "selfie.jpg");

    try {
      const res = await fetch("/api/kyc/verify-bundle", { method: "POST", body: form });
      if (!res.ok) {
        const text = await res.text();
        let message = text;
        try {
          const parsed = JSON.parse(text);
          message = parsed.message || parsed.detail || parsed.error || text;
        } catch {
          /* plain-text error, keep as is */
        }
        throw new Error(`(${res.status}) ${message}`);
      }
      setResult(await res.json());
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Verification failed");
    } finally {
      setLoading(false);
    }
  };

  const fieldVal = (doc: Record<string, string> | undefined, ...keys: string[]) => {
    for (const k of keys) {
      if (doc?.[k]) return doc[k];
    }
    return "—";
  };

  const aadhaarPresent =
    fieldVal(result?.extractedByDoc.Aadhaar, "Aadhaar", "Aadhaar_Number") !== "—";

  const addressCompared =
    fieldVal(result?.extractedByDoc.Aadhaar, "Address", "Aadhaar_Address") !== "—" &&
    fieldVal(result?.extractedByDoc.Driving_License, "Address") !== "—";

  const pickImage = (file: File | null, set: (f: File | null) => void) => {
    if (file && !/^(image\/(jpeg|png|webp)|application\/pdf)$/.test(file.type)) {
      setError(`"${file.name}" is not supported. Please upload a JPG, PNG or PDF.`);
      set(null);
      return;
    }
    setError(null);
    set(file);
  };

  const docCount = result ? Object.keys(result.extractedByDoc).length : 0;

  const decisionClass =
    result?.decision === "AUTO_APPROVED"
      ? "fg-badge-approve"
      : result?.decision === "REJECTED"
        ? "fg-badge-reject"
        : "fg-badge-review";

  return (
    <div className="fg-kyc-wrapper">
      <style>{`
        .fg-kyc-wrapper {
          max-width: 920px;
          margin: 24px auto;
          padding: 28px;
          background: #ffffff;
          border: 1px solid #e2e8f0;
          border-radius: 14px;
          box-shadow: 0 4px 20px rgba(15, 23, 42, 0.06);
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
          color: #0f172a;
        }
        .fg-kyc-header {
          margin-bottom: 22px;
          border-bottom: 1px solid #f1f5f9;
          padding-bottom: 14px;
        }
        .fg-kyc-header h2 {
          margin: 0 0 6px 0;
          font-size: 22px;
          font-weight: 700;
          color: #0f172a;
        }
        .fg-kyc-header p {
          margin: 0;
          font-size: 13.5px;
          color: #64748b;
        }
        .fg-kyc-grid {
          display: grid;
          grid-template-columns: repeat(2, minmax(0, 1fr));
          gap: 16px;
        }
        @media (max-width: 720px) {
          .fg-kyc-grid {
            grid-template-columns: 1fr;
          }
        }
        .fg-upload-card {
          display: flex;
          flex-direction: column;
          justify-content: space-between;
          gap: 10px;
          padding: 16px;
          background: #f8fafc;
          border: 1.5px dashed #cbd5e1;
          border-radius: 10px;
          transition: border-color 0.2s, background 0.2s;
        }
        .fg-upload-card.has-file {
          border-style: solid;
          border-color: #10b981;
          background: #f0fdf4;
        }
        .fg-card-title {
          font-size: 14px;
          font-weight: 600;
          color: #1e293b;
          display: flex;
          justify-content: space-between;
          align-items: center;
        }
        .fg-req {
          color: #ef4444;
          margin-left: 3px;
        }
        .fg-opt {
          font-size: 11px;
          font-weight: 500;
          color: #64748b;
          background: #e2e8f0;
          padding: 2px 7px;
          border-radius: 999px;
        }
        .fg-hint {
          font-size: 12px;
          color: #64748b;
          margin-top: -4px;
        }
        .fg-opt {
          font-size: 12px;
          font-weight: 400;
          color: #64748b;
        }
        .fg-file-input {
          font-size: 13px;
          color: #334155;
        }
        .fg-file-name {
          font-size: 12px;
          color: #047857;
          font-weight: 500;
          word-break: break-all;
        }
        .fg-btn {
          padding: 9px 14px;
          border: none;
          border-radius: 8px;
          font-size: 13.5px;
          font-weight: 600;
          cursor: pointer;
          transition: opacity 0.15s;
        }
        .fg-btn:disabled {
          opacity: 0.55;
          cursor: not-allowed;
        }
        .fg-btn-dark {
          background: #1e293b;
          color: #ffffff;
        }
        .fg-btn-green {
          background: #059669;
          color: #ffffff;
        }
        .fg-btn-primary {
          grid-column: 1 / -1;
          padding: 13px 18px;
          background: #4f46e5;
          color: #ffffff;
          font-size: 15px;
          margin-top: 6px;
        }
        .fg-video {
          width: 100%;
          max-height: 190px;
          object-fit: cover;
          border-radius: 8px;
          background: #000;
        }
        .fg-selfie-row {
          display: flex;
          align-items: center;
          gap: 12px;
        }
        .fg-selfie-thumb {
          width: 54px;
          height: 54px;
          border-radius: 50%;
          object-fit: cover;
          border: 2px solid #10b981;
        }
        .fg-link-btn {
          background: none;
          border: none;
          color: #4f46e5;
          text-decoration: underline;
          font-size: 12.5px;
          cursor: pointer;
          padding: 0;
        }
        .fg-error {
          margin-top: 16px;
          padding: 12px 14px;
          background: #fef2f2;
          border: 1px solid #fecaca;
          color: #b91c1c;
          border-radius: 8px;
          font-size: 13.5px;
        }
        .fg-result-box {
          margin-top: 24px;
          padding: 20px;
          background: #f8fafc;
          border: 1px solid #cbd5e1;
          border-radius: 12px;
        }
        .fg-result-header {
          display: flex;
          justify-content: space-between;
          align-items: center;
          margin-bottom: 16px;
        }
        .fg-badge {
          padding: 5px 12px;
          border-radius: 999px;
          font-size: 13px;
          font-weight: 700;
        }
        .fg-badge-approve { background: #dcfce7; color: #166534; }
        .fg-badge-review  { background: #fef9c3; color: #854d0e; }
        .fg-badge-reject  { background: #fee2e2; color: #991b1b; }
        .fg-metrics {
          display: grid;
          grid-template-columns: repeat(4, minmax(0, 1fr));
          gap: 10px;
          margin-bottom: 16px;
        }
        @media (max-width: 720px) {
          .fg-metrics { grid-template-columns: repeat(2, 1fr); }
        }
        .fg-metric-card {
          background: #ffffff;
          border: 1px solid #e2e8f0;
          border-radius: 8px;
          padding: 10px 12px;
        }
        .fg-metric-label {
          font-size: 11.5px;
          color: #64748b;
          margin-bottom: 4px;
        }
        .fg-metric-val {
          font-size: 13.5px;
          font-weight: 700;
          color: #0f172a;
        }
        .fg-table {
          width: 100%;
          border-collapse: collapse;
          background: #ffffff;
          border-radius: 8px;
          overflow: hidden;
          font-size: 13px;
        }
        .fg-table th, .fg-table td {
          padding: 10px 12px;
          border-bottom: 1px solid #e2e8f0;
          text-align: left;
        }
        .fg-table th {
          background: #f1f5f9;
          font-weight: 600;
          color: #334155;
        }
        .fg-footer-meta {
          margin-top: 12px;
          font-size: 12.5px;
          color: #475569;
        }
      `}</style>

      <div className="fg-kyc-header">
        <h2>Triangulated Identity &amp; Biometric KYC</h2>
        <p>Upload any of Aadhaar, PAN or Driving License (image or PDF; one is enough) and take a live selfie.</p>
      </div>

      <form onSubmit={handleSubmit} className="fg-kyc-grid">
        <div className={`fg-upload-card ${aadhaar ? "has-file" : ""}`}>
          <div className="fg-card-title">
            <span>1. Aadhaar Card<span className="fg-opt"> (optional)</span></span>
          </div>
          <input
            className="fg-file-input"
            type="file"
            accept="image/jpeg,image/png,image/webp,application/pdf"
            onChange={(e) => pickImage(e.target.files?.[0] || null, setAadhaar)}
          />
          {aadhaar && <div className="fg-file-name">Selected: {aadhaar.name}</div>}
        </div>

        <div className={`fg-upload-card ${pan ? "has-file" : ""}`}>
          <div className="fg-card-title">
            <span>2. PAN Card<span className="fg-opt"> (optional)</span></span>
          </div>
          <input
            className="fg-file-input"
            type="file"
            accept="image/jpeg,image/png,image/webp,application/pdf"
            onChange={(e) => pickImage(e.target.files?.[0] || null, setPan)}
          />
          {pan && <div className="fg-file-name">Selected: {pan.name}</div>}
        </div>

        <div className={`fg-upload-card ${drivingLicense ? "has-file" : ""}`}>
          <div className="fg-card-title">
            <span>3. Driving License<span className="fg-opt"> (optional)</span></span>
          </div>
          <input
            className="fg-file-input"
            type="file"
            accept="image/jpeg,image/png,image/webp,application/pdf"
            onChange={(e) => pickImage(e.target.files?.[0] || null, setDrivingLicense)}
          />
          {drivingLicense && <div className="fg-file-name">Selected: {drivingLicense.name}</div>}
        </div>

        <div className={`fg-upload-card ${selfieBlob ? "has-file" : ""}`}>
          <div className="fg-card-title">
            <span>4. Live Selfie Verification<span className="fg-opt"> (optional)</span></span>
          </div>

          {!cameraActive && !selfieBlob && (
            <button type="button" onClick={startCamera} className="fg-btn fg-btn-dark">
              Open Camera
            </button>
          )}

          {cameraActive && (
            <div style={{ display: "flex", flexDirection: "column", gap: "8px" }}>
              <video ref={videoRef} autoPlay playsInline muted className="fg-video" />
              <button type="button" onClick={captureSelfie} className="fg-btn fg-btn-green">
                Capture Selfie
              </button>
            </div>
          )}

          {selfieBlob && (
            <div className="fg-selfie-row">
              {selfiePreview && <img src={selfiePreview} alt="Selfie preview" className="fg-selfie-thumb" />}
              <div>
                <div className="fg-file-name">Live selfie captured</div>
                <button
                  type="button"
                  className="fg-link-btn"
                  onClick={() => {
                    setSelfieBlob(null);
                    setSelfiePreview(null);
                    startCamera();
                  }}
                >
                  Retake selfie
                </button>
              </div>
            </div>
          )}
          <canvas ref={canvasRef} style={{ display: "none" }} />
        </div>

        <button type="submit" disabled={loading} className="fg-btn fg-btn-primary">
          {loading ? "Running YOLO11 + PaddleOCR + Face Biometrics..." : "Run KYC Verification"}
        </button>
      </form>

      {error && <div className="fg-error">{error}</div>}

      {result && (
        <div className="fg-result-box">
          <div className="fg-result-header">
            <span className={`fg-badge ${decisionClass}`}>Decision: {result.decision}</span>
            <span style={{ fontSize: "13.5px", fontWeight: 600 }}>Risk Score: {result.riskScore}/100</span>
          </div>

          <div className="fg-metrics">
            <div className="fg-metric-card">
              <div className="fg-metric-label">Name Match</div>
              <div className="fg-metric-val">
                {docCount < 2 ? "N/A (needs 2+ documents)" : `${result.nameConsistent ? "PASS" : "MISMATCH"} (${Math.round(result.minNameSimilarity * 100)}%)`}
              </div>
            </div>
            <div className="fg-metric-card">
              <div className="fg-metric-label">DOB Match</div>
              <div className="fg-metric-val">
                {docCount < 2 ? "N/A (needs 2+ documents)" : result.dobConsistent ? `PASS (${result.normalizedDob})` : "MISMATCH"}
              </div>
            </div>
            <div className="fg-metric-card">
              <div className="fg-metric-label">Address / PIN</div>
              <div className="fg-metric-val">
                {!addressCompared
                  ? "SKIPPED (address not on both IDs)"
                  : `${result.addressConsistent ? "PASS" : "REVIEW"} (PIN: ${result.pinCodeMatch ? "Match" : "Diff"})`}
              </div>
            </div>
            <div className="fg-metric-card">
              <div className="fg-metric-label">Face Biometrics</div>
              <div className="fg-metric-val">{result.allFacesMatched ? "MATCHED" : "FAILED"}</div>
            </div>
          </div>

          <table className="fg-table">
            <thead>
              <tr>
                <th>Field</th>
                <th>Aadhaar</th>
                <th>PAN</th>
                <th>Driving License</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td><strong>Name</strong></td>
                <td>{fieldVal(result.extractedByDoc.Aadhaar, "Name", "Aadhaar_Name")}</td>
                <td>{fieldVal(result.extractedByDoc.Pan_Card, "Name")}</td>
                <td>{fieldVal(result.extractedByDoc.Driving_License, "Name")}</td>
              </tr>
              <tr>
                <td><strong>DOB</strong></td>
                <td>{fieldVal(result.extractedByDoc.Aadhaar, "DOB", "Aadhaar_DOB")}</td>
                <td>{fieldVal(result.extractedByDoc.Pan_Card, "DOB")}</td>
                <td>{fieldVal(result.extractedByDoc.Driving_License, "DOB")}</td>
              </tr>
              <tr>
                <td><strong>ID Number</strong></td>
                <td>
                  {aadhaarPresent
                    ? result.aadhaarChecksumValid
                      ? "[Verified - Redacted]"
                      : "[Invalid Checksum - Redacted]"
                    : "—"}
                </td>
                <td>{fieldVal(result.extractedByDoc.Pan_Card, "PAN")}</td>
                <td>{fieldVal(result.extractedByDoc.Driving_License, "DL No")}</td>
              </tr>
              <tr>
                <td><strong>Address</strong></td>
                <td>{fieldVal(result.extractedByDoc.Aadhaar, "Address", "Aadhaar_Address")}</td>
                <td>N/A</td>
                <td>{fieldVal(result.extractedByDoc.Driving_License, "Address")}</td>
              </tr>
            </tbody>
          </table>

          <div className="fg-footer-meta">
            <strong>Face Similarities:</strong>{" "}
            {Object.entries(result.faceSimilarityByDoc)
              .map(([k, v]) => `${k}: ${(v * 100).toFixed(1)}%`)
              .join(" | ") || "None"}
          </div>
        </div>
      )}
    </div>
  );
};
