package dev.kaizen.kztier;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MessageService {
    public static final String OFFICIAL_PREFIX = "&#F1214E&lᴋᴢᴛɪᴇʀᴛᴇѕᴛ ";
    private static final String PREFIX_MARKER = "\u0000KZT_PREFIX\u0000";
    private static final Pattern HEX_COLOR = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static final Pattern LEGACY_FORMAT = Pattern.compile("&([0-9a-fk-or])", Pattern.CASE_INSENSITIVE);
    private static final Map<Tier, String> DEFAULT_TIER_COLORS = Map.of(
            Tier.LT5, "#00FFB5",
            Tier.LT4, "#00E5A8",
            Tier.LT3, "#00C9FF",
            Tier.LT2, "#009DFF",
            Tier.LT1, "#0077FF",
            Tier.HT5, "#B56BFF",
            Tier.HT4, "#A855F7",
            Tier.HT3, "#FF55CC",
            Tier.HT2, "#FF3388",
            Tier.HT1, "#FFD700"
    );
    private final FileConfiguration config;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    public MessageService(FileConfiguration config) {
        this.config = config;
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        String prefix = config.getString("prefix", "");
        String message = config.getString("messages." + key);
        if (message == null) {
            throw new IllegalArgumentException("Missing configured message: " + key);
        }
        String rendered = prefix + message;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            rendered = rendered.replace("<" + entry.getKey() + ">", entry.getValue());
        }
        sender.sendMessage(component(rendered));
    }

    public void sendPrefixed(CommandSender sender, String message) {
        sender.sendMessage(component(prefix() + message));
    }

    public Component component(String text) {
        return miniMessage.deserialize(miniMessageFormat(text));
    }

    public String prefix() {
        return config.getString("prefix", "");
    }

    public String tierColor(Tier tier) {
        String color = config.getString("tier-colors." + tier.name(),
                DEFAULT_TIER_COLORS.getOrDefault(tier, "#AAAAAA"));
        if (!color.matches("#[A-Fa-f0-9]{6}")) {
            throw new IllegalArgumentException("Invalid HEX color for tier " + tier + ": " + color);
        }
        return color;
    }

    public String tier(Tier tier) {
        String color = tierColor(tier);
        return "<" + color + ">" + tier.name() + "</" + color + ">";
    }

    public String legacyTier(Tier tier) {
        String color = tierColor(tier).substring(1);
        StringBuilder formatted = new StringBuilder("§x");
        for (char digit : color.toCharArray()) {
            formatted.append('§').append(digit);
        }
        return formatted.append(tier.name()).toString();
    }

    private String miniMessageFormat(String text) {
        String prefixSafeText = text.replace(OFFICIAL_PREFIX, PREFIX_MARKER);
        Matcher hexMatcher = HEX_COLOR.matcher(prefixSafeText);
        String formatted = hexMatcher.replaceAll("<#$1>");
        Matcher legacyMatcher = LEGACY_FORMAT.matcher(formatted);
        StringBuffer result = new StringBuffer();
        while (legacyMatcher.find()) {
            String tag = switch (legacyMatcher.group(1).toLowerCase(java.util.Locale.ROOT)) {
                case "0" -> "<black>";
                case "1" -> "<dark_blue>";
                case "2" -> "<dark_green>";
                case "3" -> "<dark_aqua>";
                case "4" -> "<dark_red>";
                case "5" -> "<dark_purple>";
                case "6" -> "<gold>";
                case "7" -> "<gray>";
                case "8" -> "<dark_gray>";
                case "9" -> "<blue>";
                case "a" -> "<green>";
                case "b" -> "<aqua>";
                case "c" -> "<red>";
                case "d" -> "<light_purple>";
                case "e" -> "<yellow>";
                case "f" -> "<white>";
                case "k" -> "<obfuscated>";
                case "l" -> "<bold>";
                case "m" -> "<strikethrough>";
                case "n" -> "<underlined>";
                case "o" -> "<italic>";
                case "r" -> "<reset>";
                default -> throw new IllegalStateException("Unsupported legacy formatting code");
            };
            legacyMatcher.appendReplacement(result, Matcher.quoteReplacement(tag));
        }
        legacyMatcher.appendTail(result);
        return result.toString().replace(PREFIX_MARKER,
                "<#F1214E><bold>ᴋᴢᴛɪᴇʀᴛᴇѕᴛ</bold> ");
    }
}
