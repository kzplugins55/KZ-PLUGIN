package dev.kaizen.kztier;

import org.junit.jupiter.api.Test;
import org.bukkit.configuration.file.YamlConfiguration;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DurationParserTest {
    @Test
    void parsesCompositeDuration() {
        assertEquals(Duration.ofHours(2), DurationParser.parse("2h"));
        assertEquals(Duration.ofSeconds(93_600), DurationParser.parse("1d2h"));
    }

    @Test
    void rejectsMalformedOrZeroDuration() {
        assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("0m"));
        assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("2 hours"));
        assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("1hxyz"));
    }

    @Test
    void assignsConfiguredTierAtExactPointThresholds() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("tiers.LT5", 100);
        config.set("tiers.LT4", 300);
        config.set("tiers.LT3", 500);
        config.set("tiers.LT2", 700);
        config.set("tiers.LT1", 821);
        config.set("tiers.HT5", 1921);
        config.set("tiers.HT4", 2192);
        config.set("tiers.HT3", 2319);
        config.set("tiers.HT2", 2991);
        config.set("tiers.HT1", 3592);
        TierService tiers = new TierService(config.getConfigurationSection("tiers"));

        assertEquals(Tier.UNRANKED, Tier.fromPoints(99, tiers));
        assertEquals(Tier.LT5, Tier.fromPoints(100, tiers));
        assertEquals(Tier.LT1, Tier.fromPoints(821, tiers));
        assertEquals(Tier.HT1, Tier.fromPoints(3592, tiers));
    }
}
