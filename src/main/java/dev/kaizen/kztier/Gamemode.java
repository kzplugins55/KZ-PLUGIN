package dev.kaizen.kztier;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum Gamemode {
    SWORD("Sword"),
    AXE("Axe"),
    CRYSTAL("Crystal"),
    UHC("UHC"),
    SMP("SMP"),
    POT("Pot"),
    NETHOP("NethOP"),
    MACE("Mace");

    private final String displayName;

    Gamemode(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public static Optional<Gamemode> fromName(String value) {
        return Arrays.stream(values())
                .filter(mode -> mode.displayName.equalsIgnoreCase(value)
                        || mode.name().equals(value.toUpperCase(Locale.ROOT)))
                .findFirst();
    }
}
