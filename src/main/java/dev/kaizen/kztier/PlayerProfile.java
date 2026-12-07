package dev.kaizen.kztier;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record PlayerProfile(
        UUID playerId,
        String username,
        int totalPoints,
        Tier highestCurrentTier,
        int rank,
        Map<Gamemode, PlayerStats> gamemodes,
        List<TestHistoryEntry> history,
        List<TierHistoryEntry> tierHistory
) {
}
