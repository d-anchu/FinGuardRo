package com.finguard.compliance.core;

import static org.junit.jupiter.api.Assertions.*;
import com.finguard.compliance.core.CombinedDecisionEngine.*;
import com.finguard.compliance.core.RiskScorer.*;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScreeningAndDecisionTest {

    static WatchlistMatcher.Entry entry(ListType t, String name, List<String> aliases, LocalDate dob) {
        return new WatchlistMatcher.Entry(UUID.randomUUID(), t, name, aliases, dob, "RU", "SAMPLE", null, null);
    }

    @Test void nameMatching() {
        assertEquals(1.0, NameMatcher.similarity("Rahul Sharma", "SHARMA, Rahul", false), 0.001);
        assertTrue(NameMatcher.similarity("Mohammad Al-Rashid", "Muhammad Al Rashid", false) > 0.88);
        assertTrue(NameMatcher.similarity("Priya Nair", "Ivan Volkov", false) < 0.6);
        assertTrue(NameMatcher.similarity("Smith", "John Smith", false) <= 0.6);          // lone word is never strong
        assertTrue(NameMatcher.similarity("R Sharma", "Rahul Sharma", true) > 0.85);
        assertTrue(NameMatcher.similarity("R Sharma", "Rahul Sharma", true) > NameMatcher.similarity("R Sharma", "Rahul Sharma", false));
        assertTrue(NameMatcher.similarity("R Sharma", "Rahul Sharma", false) < 0.93);   // alert-worthy, never a "strong" hit
        assertTrue(NameMatcher.similarity("Dr. José Núñez", "Jose Nunez", false) > 0.99);  // accents / titles ignored
    }

    @Test void watchlistScreening() {
        var sanc = entry(ListType.SANCTIONS, "Ivan Petrovich Volkov", List.of("Ivan Volkoff"), LocalDate.of(1970, 5, 5));
        var pep = entry(ListType.PEP, "Rajesh Kumar Verma", List.of(), null);
        var entries = List.of(sanc, pep);

        var hits = WatchlistMatcher.screen(new WatchlistMatcher.Subject("Ivan Volkov", LocalDate.of(1970, 5, 5)), entries, 0.85, 0.93);
        assertEquals(1, hits.size());
        assertTrue(hits.get(0).strong());
        assertEquals("MATCH", hits.get(0).dobRelation());

        // Same name, clearly different birth year -> pushed below the alert threshold (false-positive reduction)
        var conflict = WatchlistMatcher.screen(new WatchlistMatcher.Subject("Ivan Petrovich Volkov", LocalDate.of(1995, 1, 1)), entries, 0.85, 0.93);
        assertTrue(conflict.isEmpty() || !conflict.get(0).strong());

        assertTrue(WatchlistMatcher.screen(new WatchlistMatcher.Subject("Priya Nair", LocalDate.of(1991, 11, 2)), entries, 0.85, 0.93).isEmpty());
        assertEquals(1, WatchlistMatcher.screen(new WatchlistMatcher.Subject("Rajesh Verma Kumar", null), entries, 0.85, 0.93).size());
    }

    @Test void riskScoring() {
        assertEquals(0, RiskScorer.assess(KycSignals.none(), List.of(), Jurisdiction.NORMAL).overallScore());
        var sanc = new AmlSignal(ListType.SANCTIONS, 0.95, Disposition.OPEN);
        assertEquals(Level.HIGH, RiskScorer.assess(KycSignals.none(), List.of(sanc), Jurisdiction.NORMAL).level());
        var cleared = new AmlSignal(ListType.SANCTIONS, 0.95, Disposition.FALSE_POSITIVE);
        assertEquals(Level.LOW, RiskScorer.assess(KycSignals.none(), List.of(cleared), Jurisdiction.NORMAL).level());
        assertEquals(Level.MEDIUM, RiskScorer.assess(KycSignals.none(), List.of(new AmlSignal(ListType.ADVERSE_MEDIA, 0.9, Disposition.OPEN)), Jurisdiction.NORMAL).level());
        assertEquals(Level.HIGH, RiskScorer.assess(new KycSignals(true, true, true, false, false), List.of(), Jurisdiction.NORMAL).level());
        assertEquals(100, RiskScorer.amlScore(List.of(new AmlSignal(ListType.SANCTIONS, 0.9, Disposition.TRUE_MATCH)), Jurisdiction.HIGH));
    }

    @Test void decisionMatrix() {
        var low = Level.LOW; var med = Level.MEDIUM; var high = Level.HIGH;
        assertEquals(Onboarding.APPROVE, CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.CLEAR, low, low).onboarding());
        assertEquals("CLEARED", CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.CLEAR, low, low).amlStatus());
        assertEquals("KYC_APPROVED", CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.CLEAR, low, low).caseState());
        assertEquals(Onboarding.MANUAL_REVIEW, CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.CLEAR, med, low).onboarding());
        assertEquals(Onboarding.APPROVE, CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.CLEAR, med, med).onboarding());
        assertEquals(Onboarding.MANUAL_REVIEW, CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.REVIEW, low, low).onboarding());
        assertEquals("REVIEW", CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.REVIEW, low, low).amlStatus());
        assertEquals(Onboarding.MANUAL_REVIEW, CombinedDecisionEngine.decide(KycOutcome.NEEDS_REVIEW, AmlOutcome.CLEAR, low, low).onboarding());
        assertEquals(Onboarding.RESUBMIT, CombinedDecisionEngine.decide(KycOutcome.DOCS_REJECTED, AmlOutcome.CLEAR, low, low).onboarding());
        assertEquals("PENDING", CombinedDecisionEngine.decide(KycOutcome.DOCS_REJECTED, AmlOutcome.CLEAR, low, low).caseState());
        assertEquals(Onboarding.REJECT, CombinedDecisionEngine.decide(KycOutcome.VERIFIED, AmlOutcome.BLOCKED, low, low).onboarding());
        assertEquals(Onboarding.REJECT, CombinedDecisionEngine.decide(KycOutcome.FAILED, AmlOutcome.CLEAR, high, low).onboarding());
        // an unresolved AML alert beats rejected documents: analyst handles it first
        assertEquals(Onboarding.MANUAL_REVIEW, CombinedDecisionEngine.decide(KycOutcome.DOCS_REJECTED, AmlOutcome.REVIEW, low, low).onboarding());
    }
}
