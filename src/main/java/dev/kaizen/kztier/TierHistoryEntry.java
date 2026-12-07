package dev.kaizen.kztier;

import java.time.Instant;

public record TierHistoryEntry(String gamemode, Tier previousTier, Tier newTier, int points, Instant time) {
}
