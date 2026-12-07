package dev.kaizen.kztier;

import java.util.UUID;

final class TestRequest {
    final UUID playerId;
    final String playerName;
    final Gamemode gamemode;
    UUID assignedTester;

    TestRequest(UUID playerId, String playerName, Gamemode gamemode) {
        this.playerId = playerId;
        this.playerName = playerName;
        this.gamemode = gamemode;
    }
}
