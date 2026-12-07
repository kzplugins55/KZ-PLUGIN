package dev.kaizen.kztier;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginConfigTest {
    @Test
    void includesAnimationSoundAndGuiCustomizationDefaults() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/config.yml")),
                StandardCharsets.UTF_8)) {
            FileConfiguration config = YamlConfiguration.loadConfiguration(reader);

            assertTrue(config.getBoolean("animations.promotion.enabled"));
            assertEquals("SPIN", config.getString("animations.promotion.type"));
            assertEquals("UI_TOAST_CHALLENGE_COMPLETE",
                    config.getString("animations.promotion.sound.type"));
            assertEquals("ENTITY_VILLAGER_NO", config.getString("animations.demotion.sound.type"));
            assertTrue(config.getBoolean("animations.manual-set.enabled"));

            assertEquals(54, config.getInt("gui.main.size"));
            assertEquals(13, config.getInt("gui.main.profile.slot"));
            assertEquals("PLAYER_HEAD", config.getString("gui.main.profile.material"));
            assertTrue(config.getBoolean("gui.click-sound.enabled"));
        }
    }
}
