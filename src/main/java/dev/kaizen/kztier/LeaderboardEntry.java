package dev.kaizen.kztier;

import java.util.UUID;

public record LeaderboardEntry(UUID playerId, String username, Tier tier, int points) {
}
