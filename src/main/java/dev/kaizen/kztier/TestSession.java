package dev.kaizen.kztier;

import java.util.UUID;

public record TestSession(
        UUID testId,
        UUID playerId,
        String playerName,
        UUID testerId,
        String testerName,
        Gamemode gamemode
) {
}
