import React from "react";
import { KycPortal } from "./KycPortal";

interface Props {
  userId?: string;
  onApproved?: () => Promise<void> | void;
}

export const TriangulatedKycPortal: React.FC<Props> = ({ userId, onApproved }) => {
  return <KycPortal userId={userId} onRefresh={onApproved} />;
};
