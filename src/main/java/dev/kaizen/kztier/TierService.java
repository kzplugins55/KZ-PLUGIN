package dev.kaizen.kztier;

import org.bukkit.configuration.ConfigurationSection;

import java.util.EnumMap;
import java.util.Map;

public final class TierService {
    private final Map<Tier, Integer> requirements = new EnumMap<>(Tier.class);

    public TierService(ConfigurationSection section) {
        int previous = -1;
        for (Tier tier : Tier.values()) {
            if (tier == Tier.UNRANKED) {
                continue;
            }
            int requirement = section.getInt(tier.name(), -1);
            if (requirement < 0 || requirement <= previous) {
                throw new IllegalArgumentException("Invalid or non-increasing tier requirement: " + tier);
            }
            requirements.put(tier, requirement);
            previous = requirement;
        }
    }

    public int requirement(Tier tier) {
        if (tier == Tier.UNRANKED) {
            return 0;
        }
        Integer requirement = requirements.get(tier);
        if (requirement == null) {
            throw new IllegalArgumentException("Missing requirement for tier " + tier);
        }
        return requirement;
    }

    public Tier higher(Tier first, Tier second) {
        return first.ordinal() >= second.ordinal() ? first : second;
    }
}
