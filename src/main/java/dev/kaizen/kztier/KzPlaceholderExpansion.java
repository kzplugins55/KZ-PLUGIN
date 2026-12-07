package dev.kaizen.kztier;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class KzPlaceholderExpansion extends PlaceholderExpansion {
    private static final int MAX_CACHED_PROFILES = 512;
    private final KZTiertestPlugin plugin;
    private final ConcurrentHashMap<UUID, CachedProfile> profiles = new ConcurrentHashMap<>();

    public KzPlaceholderExpansion(KZTiertestPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "kztier";
    }

    @Override
    public String getAuthor() {
        return "KAIZEN";
    }

    @Override
    public String getVersion() {
        return "1.1.2";
    }

    @Override
    public boolean persist() {
        return true;
    }

    public void invalidate(UUID playerId) {
        profiles.remove(playerId);
    }

    public void clearCache() {
        profiles.clear();
    }

    @Override
    public String onRequest(OfflinePlayer player, String parameters) {
        if (player == null || player.getUniqueId() == null || !plugin.isDatabaseReady()) {
            return "";
        }
        String normalized = parameters.toLowerCase(Locale.ROOT);
        String key = normalized;
        Gamemode mode = null;
        boolean modeSpecified = false;
        for (String base : new String[] {"highest_tier", "tier", "points", "gamemode", "rank",
                "wins", "losses", "tests"}) {
            if (normalized.equals(base) || normalized.startsWith(base + "_")) {
                key = base;
                if (normalized.length() > base.length()) {
                    modeSpecified = true;
                    mode = Gamemode.fromName(normalized.substring(base.length() + 1)).orElse(null);
                }
                break;
            }
        }
        if (mode == null && !normalized.equals(key)) {
            return "";
        }
        if (mode == null) {
            mode = Gamemode.fromName(plugin.config().getString("placeholders.default-gamemode", "Sword"))
                    .orElse(Gamemode.SWORD);
        }
        try {
            PlayerProfile profile = profile(player.getUniqueId());
            if (profile == null) {
                return "";
            }
            PlayerStats stats = profile.gamemodes().get(mode);
            return switch (key) {
                case "tier" -> plugin.messages().legacyTier(stats.tier());
                case "points" -> Integer.toString(stats.points());
                case "gamemode" -> mode.displayName();
                case "highest_tier" -> !modeSpecified
                        ? plugin.messages().legacyTier(profile.gamemodes().values().stream()
                                .map(PlayerStats::highestTier).max(Enum::compareTo).orElse(Tier.UNRANKED))
                        : plugin.messages().legacyTier(stats.highestTier());
                case "rank" -> Integer.toString(profile.rank());
                case "wins" -> Integer.toString(count(profile, mode, modeSpecified, PlayerStats::wins));
                case "losses" -> Integer.toString(count(profile, mode, modeSpecified, PlayerStats::losses));
                case "tests" -> Integer.toString(count(profile, mode, modeSpecified, PlayerStats::tests));
                default -> "";
            };
        } catch (RuntimeException exception) {
            plugin.reportDatabaseError("resolve PlaceholderAPI value", exception);
            return "";
        }
    }

    private int count(PlayerProfile profile, Gamemode mode, boolean modeSpecified,
                      java.util.function.ToIntFunction<PlayerStats> counter) {
        return modeSpecified ? counter.applyAsInt(profile.gamemodes().get(mode))
                : profile.gamemodes().values().stream().mapToInt(counter).sum();
    }

    private PlayerProfile profile(UUID playerId) {
        long now = System.nanoTime();
        CachedProfile cached = profiles.get(playerId);
        if (cached != null && now - cached.loadedAt < TimeUnit.SECONDS.toNanos(1)) {
            return cached.profile;
        }
        PlayerProfile loaded = plugin.database().profile(playerId).join();
        if (loaded == null) {
            profiles.remove(playerId);
            return null;
        }
        if (profiles.size() >= MAX_CACHED_PROFILES) {
            long cutoff = now - TimeUnit.SECONDS.toNanos(1);
            profiles.entrySet().removeIf(entry -> entry.getValue().loadedAt < cutoff);
            if (profiles.size() >= MAX_CACHED_PROFILES) {
                profiles.keySet().stream().findFirst().ifPresent(profiles::remove);
            }
        }
        profiles.put(playerId, new CachedProfile(loaded, System.nanoTime()));
        return loaded;
    }

    private record CachedProfile(PlayerProfile profile, long loadedAt) {
    }
}
