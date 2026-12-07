package dev.kaizen.kztier;

public record TestCompletion(
        int points,
        int pointsDelta,
        Tier previousTier,
        Tier newTier,
        Tier highestTier,
        boolean tierChanged,
        boolean duplicate
) {
}
