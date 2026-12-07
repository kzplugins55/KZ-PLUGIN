package dev.kaizen.kztier;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageServiceTest {
    @Test
    void rendersTheOfficialLegacyHexPrefix() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("prefix", "&#F1214E&lᴋᴢᴛɪᴇʀᴛᴇѕᴛ ");
        MessageService messages = new MessageService(config);

        assertEquals("ᴋᴢᴛɪᴇʀᴛᴇѕᴛ Notice",
                PlainTextComponentSerializer.plainText().serialize(messages.component(messages.prefix() + "Notice")));
    }

    @Test
    void keepsOfficialPrefixBoldFromNormalMessageText() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("prefix", MessageService.OFFICIAL_PREFIX);
        MessageService messages = new MessageService(config);
        String legacy = LegacyComponentSerializer.legacySection()
                .serialize(messages.component(messages.prefix() + "Notice"));
        int prefixEnd = legacy.lastIndexOf('ᴛ');

        assertTrue(legacy.substring(0, prefixEnd).contains("§l"));
        assertTrue(legacy.substring(prefixEnd + 1).startsWith("§c"));
    }

    @Test
    void formatsTierPlaceholdersUsingTheirConfiguredHexColor() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("tier-colors.LT5", "#12AB34");
        MessageService messages = new MessageService(config);

        assertEquals("#12AB34", messages.tierColor(Tier.LT5));
        assertEquals("§x§1§2§A§B§3§4LT5", messages.legacyTier(Tier.LT5));
    }
}
