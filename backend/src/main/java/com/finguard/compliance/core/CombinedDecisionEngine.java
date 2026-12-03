package com.finguard.compliance.core;

/** KYC result + AML result + overall risk  ->  onboarding decision. Order of the rules matters. */
public final class CombinedDecisionEngine {

    public enum KycOutcome { VERIFIED, NEEDS_REVIEW, DOCS_REJECTED, FAILED }
    public enum AmlOutcome { CLEAR, REVIEW, BLOCKED }
    public enum Onboarding { APPROVE, MANUAL_REVIEW, RESUBMIT, REJECT }

    /** caseState / amlStatus use the exact strings the payment module's KycSnapshot expects. */
    public record Decision(Onboarding onboarding, String caseState, String amlStatus, String reason) {}

    private CombinedDecisionEngine() {}

    public static Decision decide(KycOutcome kyc, AmlOutcome aml, RiskScorer.Level risk, RiskScorer.Level maxAutoApprove) {
        String amlStatus = switch (aml) { case CLEAR -> "CLEARED"; case REVIEW -> "REVIEW"; case BLOCKED -> "BLOCKED"; };

        if (aml == AmlOutcome.BLOCKED)
            return new Decision(Onboarding.REJECT, "KYC_REJECTED", amlStatus, "Confirmed sanctions match");
        if (kyc == KycOutcome.FAILED)
            return new Decision(Onboarding.REJECT, "KYC_REJECTED", amlStatus, "Identity verification failed");
        if (aml == AmlOutcome.REVIEW)
            return new Decision(Onboarding.MANUAL_REVIEW, "MANUAL_REVIEW", amlStatus, "Open AML alert(s) require investigation");
        if (kyc == KycOutcome.DOCS_REJECTED)
            return new Decision(Onboarding.RESUBMIT, "PENDING", amlStatus, "Documents rejected - customer must resubmit");
        if (kyc == KycOutcome.NEEDS_REVIEW)
            return new Decision(Onboarding.MANUAL_REVIEW, "MANUAL_REVIEW", amlStatus, "Documents need manual verification");
        if (risk.exceeds(maxAutoApprove))
            return new Decision(Onboarding.MANUAL_REVIEW, "MANUAL_REVIEW", amlStatus, "Customer risk " + risk + " requires approval");
        return new Decision(Onboarding.APPROVE, "KYC_APPROVED", amlStatus, "KYC verified, AML clear, risk " + risk);
    }
}
