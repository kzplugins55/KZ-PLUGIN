package dev.kaizen.kztier;

import java.time.Instant;

public record TestHistoryEntry(String gamemode, TestOutcome outcome, int pointsDelta, String tester, Instant time) {
}
