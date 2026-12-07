package dev.kaizen.kztier;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import net.kyori.adventure.title.Title;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletionException;

public final class KZTiertestPlugin extends JavaPlugin {
    private FileConfiguration discordConfig;
    private TierService tiers;
    private TierDatabase database;
    private MessageService messages;
    private TestManager testManager;
    private KzGui gui;
    private KzPlaceholderExpansion placeholders;
    private DiscordBot discordBot;
    private volatile boolean databaseReady;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateConfigDefaults();
        saveResource("discord.yml", false);
        discordConfig = YamlConfiguration.loadConfiguration(getDataFolder().toPath().resolve("discord.yml").toFile());

        try {
            tiers = new TierService(getConfig().getConfigurationSection("tiers"));
        } catch (RuntimeException exception) {
            getLogger().severe("Invalid tier configuration: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            validatePointConfiguration();
        } catch (RuntimeException exception) {
            getLogger().severe("Invalid points configuration: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        messages = new MessageService(getConfig());
        database = new TierDatabase(getDataFolder(), getLogger(), tiers);
        testManager = new TestManager(this);
        getServer().getPluginManager().registerEvents(testManager, this);
        gui = new KzGui(this);
        getServer().getPluginManager().registerEvents(gui, this);
        if (getCommand("kzt") == null) {
            getLogger().severe("The kzt command is missing from plugin.yml.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        KzCommand command = new KzCommand(this);
        getCommand("kzt").setExecutor(command);
        getCommand("kzt").setTabCompleter(command);

        database.initialize().whenComplete((ignored, error) -> runOnMain(() -> {
            if (error != null) {
                reportDatabaseError("initialize SQLite", error);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            databaseReady = true;
            getLogger().info("Player database is ready.");
        }));
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            placeholders = new KzPlaceholderExpansion(this);
            placeholders.register();
            getLogger().info("PlaceholderAPI expansion registered.");
        }
        startDiscordBot();
        getLogger().info("KZTiertest 1.1.2 by KAIZEN enabled.");
    }

    @Override
    public void onDisable() {
        if (testManager != null) {
            testManager.stop(false);
        }
        if (discordBot != null) {
            discordBot.close();
        }
        if (placeholders != null) {
            placeholders.unregister();
            placeholders.clearCache();
        }
        if (database != null) {
            database.close();
        }
    }

    public FileConfiguration config() {
        return getConfig();
    }

    public MessageService messages() {
        return messages;
    }

    public TierDatabase database() {
        return database;
    }

    public TestManager testManager() {
        return testManager;
    }

    public KzGui gui() {
        return gui;
    }

    public boolean isDatabaseReady() {
        return databaseReady;
    }

    public String enabledGamemodes() {
        return Arrays.stream(Gamemode.values())
                .filter(mode -> getConfig().getBoolean("gamemodes." + mode.displayName() + ".enabled", true))
                .map(Gamemode::displayName)
                .reduce((first, second) -> first + ", " + second)
                .orElse("none");
    }

    public void recordTest(TestSession session, TestOutcome outcome) {
        if (!databaseReady) {
            getLogger().severe("Could not record a test because the database is not ready.");
            return;
        }
        int winPoints = getConfig().getInt("gamemodes." + session.gamemode().displayName() + ".win-points",
                getConfig().getInt("points.win", 25));
        database.recordTest(session.testId(), session.playerId(), session.playerName(), session.testerId(),
                session.testerName(), session.gamemode(), outcome, winPoints)
                .whenComplete((completion, error) -> {
                    if (!isEnabled()) {
                        return;
                    }
                    runOnMain(() -> {
                        if (error != null) {
                            reportDatabaseError("record test result", error);
                            Player tester = Bukkit.getPlayer(session.testerId());
                            if (tester != null) {
                                messages.sendPrefixed(tester, "<#FF334F>The result could not be saved.");
                            }
                            return;
                        }
                        if (completion.duplicate()) {
                            getLogger().warning("A duplicate test reward was blocked for test " + session.testId());
                            return;
                        }
                        if (placeholders != null) {
                            placeholders.invalidate(session.playerId());
                        }
                        Player player = Bukkit.getPlayer(session.playerId());
                        Player tester = Bukkit.getPlayer(session.testerId());
                        if (outcome != TestOutcome.STOPPED) {
                            Map<String, String> messageParameters = Map.of(
                                    "player", session.playerName(),
                                    "result", outcome.name().toLowerCase(Locale.ROOT),
                                    "gamemode", session.gamemode().displayName(),
                                    "points", signed(completion.pointsDelta()),
                                    "total", Integer.toString(completion.points()));
                            if (player != null) {
                                messages.send(player, "test-completed", messageParameters);
                            }
                            if (tester != null && !session.testerId().equals(session.playerId())) {
                                messages.send(tester, "test-completed", messageParameters);
                            }
                        }
                        if (completion.tierChanged()) {
                            showTierChange(player, session.gamemode().displayName(), completion, false);
                            if (discordBot != null) {
                                discordBot.sendTierChange(session.playerName(), session.playerId().toString(),
                                        session.gamemode(), completion);
                            }
                        }
                    });
                });
    }

    public void runOnMain(Runnable task) {
        if (!isEnabled()) {
            return;
        }
        Bukkit.getScheduler().runTask(this, task);
    }

    public void reportDatabaseError(String action, Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        getLogger().severe("Failed to " + action + ": " + cause.getMessage());
    }

    public boolean reloadSettings() {
        reloadConfig();
        try {
            migrateConfigDefaults();
            enforceOfficialPrefix();
            TierService refreshedTiers = new TierService(getConfig().getConfigurationSection("tiers"));
            validatePointConfiguration();
            tiers = refreshedTiers;
            if (database != null) {
                database.updateTiers(refreshedTiers);
            }
            messages = new MessageService(getConfig());
            return true;
        } catch (RuntimeException exception) {
            getLogger().severe("Could not reload configuration: " + exception.getMessage());
            return false;
        }
    }

    private void migrateConfigDefaults() {
        try (InputStream input = getResource("config.yml");
             InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            FileConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
            migrateLegacyConfig();
            enforceOfficialPrefix();
            if ("#29ffc6".equalsIgnoreCase(getConfig().getString("animations.promotion.color", ""))) {
                getConfig().set("animations.promotion.color", defaults.getString("animations.promotion.color"));
            }
            if ("#ff4b5c".equalsIgnoreCase(getConfig().getString("animations.demotion.color", ""))) {
                getConfig().set("animations.demotion.color", defaults.getString("animations.demotion.color"));
            }
            getConfig().addDefaults(defaults);
            getConfig().options().copyDefaults(true);
            saveConfig();
        } catch (IOException exception) {
            getLogger().severe("Could not load built-in configuration defaults: " + exception.getMessage());
        }
    }

    private void migrateLegacyConfig() {
        if (!getConfig().contains("prefix") && getConfig().contains("dprefix")) {
            getConfig().set("prefix", getConfig().getString("dprefix"));
            getConfig().set("dprefix", null);
        }
        ConfigurationSection oldManual = getConfig().getConfigurationSection("animations.manual");
        if (oldManual != null) {
            if (!getConfig().contains("animations.manual-set")) {
                for (String key : oldManual.getKeys(false)) {
                    getConfig().set("animations.manual-set." + key, oldManual.get(key));
                }
            }
            getConfig().set("animations.manual", null);
        }
        for (String section : java.util.List.of("promotion", "demotion", "manual-set")) {
            String path = "animations." + section;
            Object legacySound = getConfig().get(path + ".sound");
            if (legacySound instanceof String soundName) {
                getConfig().set(path + ".sound", null);
                getConfig().set(path + ".sound.enabled", true);
                getConfig().set(path + ".sound.type", soundName);
            }
            for (String property : java.util.List.of("volume", "pitch")) {
                String oldPath = path + "." + property;
                String newPath = path + ".sound." + property;
                if (getConfig().contains(oldPath) && !getConfig().contains(newPath)) {
                    getConfig().set(newPath, getConfig().get(oldPath));
                }
                getConfig().set(oldPath, null);
            }
        }
    }

    private void enforceOfficialPrefix() {
        if (!MessageService.OFFICIAL_PREFIX.equals(getConfig().getString("prefix"))) {
            getConfig().set("prefix", MessageService.OFFICIAL_PREFIX);
            saveConfig();
        }
    }

    public void setTier(java.util.UUID playerId, String playerName, CommandSender sender,
                        Tier tier, Gamemode gamemode) {
        if (!databaseReady) {
            messages.send(sender, "database-loading");
            return;
        }
        database.setTier(playerId, playerName, tier, gamemode).whenComplete((changes, error) -> {
            if (!isEnabled()) {
                return;
            }
            runOnMain(() -> {
                if (error != null) {
                    reportDatabaseError("set a manual tier", error);
                    messages.sendPrefixed(sender, "<#FF334F>The tier change could not be saved.");
                    return;
                }
                if (placeholders != null) {
                    placeholders.invalidate(playerId);
                }
                TestCompletion animation = null;
                for (int index = 0; index < changes.size(); index++) {
                    TestCompletion change = changes.get(index);
                    Gamemode changedMode = gamemode == null ? Gamemode.values()[index] : gamemode;
                    if (change.tierChanged()) {
                        if (animation == null || change.previousTier().ordinal() > animation.previousTier().ordinal()) {
                            animation = change;
                        }
                        if (discordBot != null) {
                            discordBot.sendTierChange(playerName, playerId.toString(), changedMode, change);
                        }
                    }
                }
                if (animation != null) {
                    showTierChange(Bukkit.getPlayer(playerId),
                            gamemode == null ? "All modes" : gamemode.displayName(), animation, true);
                }
                messages.sendPrefixed(sender, "<#00FFB5>Tier profile saved for <#B56BFF>"
                        + playerName + "</#B56BFF>. Points were not changed.");
            });
        });
    }

    private void startDiscordBot() {
        String token = discordConfig.getString("bot-token", "").trim();
        String serverId = discordConfig.getString("server-id", "").trim();
        String channelId = discordConfig.getString("notification-channel-id", "").trim();
        if (token.isEmpty() || serverId.isEmpty() || channelId.isEmpty()) {
            getLogger().warning("Discord is not connected. Set bot-token, server-id, and "
                    + "notification-channel-id in discord.yml.");
            return;
        }
        try {
            discordBot = DiscordBot.start(this, token, serverId, channelId,
                    discordConfig.getString("settings.activity", "Tier testing"));
        } catch (RuntimeException exception) {
            getLogger().severe("Could not start the Discord bot: " + exception.getMessage());
        }
    }

    private void validatePointConfiguration() {
        if (getConfig().getInt("points.win", 25) < 0) {
            throw new IllegalArgumentException("points.win cannot be negative");
        }
        if (getConfig().getInt("testing.maximum-queue-size", 100) < 1) {
            throw new IllegalArgumentException("testing.maximum-queue-size must be at least 1");
        }
        for (Gamemode mode : Gamemode.values()) {
            int points = getConfig().getInt("gamemodes." + mode.displayName() + ".win-points",
                    getConfig().getInt("points.win", 25));
            if (points < 0) {
                throw new IllegalArgumentException("Win points cannot be negative for " + mode.displayName());
            }
        }
        MessageService configuredMessages = new MessageService(getConfig());
        for (Tier tier : Tier.values()) {
            configuredMessages.tierColor(tier);
        }
        for (String section : java.util.List.of("promotion", "demotion", "manual-set")) {
            String path = "animations." + section;
            if (getConfig().getInt(path + ".duration", 60) < 1
                    || getConfig().getInt(path + ".duration", 60) > 1_200) {
                throw new IllegalArgumentException(path + ".duration must be between 1 and 1200 ticks");
            }
            if (getConfig().getInt(path + ".frame-speed", 3) < 1
                    || getConfig().getInt(path + ".frame-speed", 3) > 20) {
                throw new IllegalArgumentException(path + ".frame-speed must be between 1 and 20 ticks");
            }
            String animationType = getConfig().getString(path + ".type", "SPIN");
            if (!"SPIN".equalsIgnoreCase(animationType)) {
                getLogger().warning("Unsupported animation type in " + path + ": " + animationType
                        + "; using SPIN.");
            }
            double volume = getConfig().getDouble(path + ".sound.volume", 1.0);
            double pitch = getConfig().getDouble(path + ".sound.pitch", 1.0);
            if (!Double.isFinite(volume) || volume < 0 || volume > 2
                    || !Double.isFinite(pitch) || pitch < 0 || pitch > 2) {
                throw new IllegalArgumentException(path + ".sound volume and pitch must be between 0 and 2");
            }
            validateSoundIdentifier(path + ".sound");
        }
        double clickVolume = getConfig().getDouble("gui.click-sound.volume", 0.6);
        double clickPitch = getConfig().getDouble("gui.click-sound.pitch", 1.2);
        if (!Double.isFinite(clickVolume) || clickVolume < 0 || clickVolume > 2
                || !Double.isFinite(clickPitch) || clickPitch < 0 || clickPitch > 2) {
            throw new IllegalArgumentException("gui.click-sound volume and pitch must be between 0 and 2");
        }
        validateSoundIdentifier("gui.click-sound");
        validateGuiConfiguration();
    }

    private void validateGuiConfiguration() {
        int mainSize = validateGuiSize("gui.main");
        validateGuiButtons("gui.main", mainSize,
                java.util.List.of("profile", "leaderboard", "gamemodes", "testing", "close"));

        int gamemodesSize = validateGuiSize("gui.gamemodes");
        java.util.Set<Integer> gamemodeSlots = new java.util.HashSet<>();
        for (Gamemode mode : Gamemode.values()) {
            validateGuiItem("gui.gamemodes.items." + mode.displayName(), gamemodesSize,
                    gamemodeSlots, true);
        }
        validateGuiItem("gui.gamemodes.back", gamemodesSize, gamemodeSlots, true);

        int modeSize = validateGuiSize("gui.mode");
        java.util.Set<Integer> modeSlots = new java.util.HashSet<>();
        validateGuiItem("gui.mode.icon", modeSize, modeSlots, false);
        validateGuiItem("gui.mode.request", modeSize, modeSlots, true);
        validateGuiItem("gui.mode.leaderboard", modeSize, modeSlots, true);
        validateGuiItem("gui.mode.back", modeSize, modeSlots, true);
    }

    private int validateGuiSize(String path) {
        int size = getConfig().getInt(path + ".size", -1);
        if (size < 9 || size > 54 || size % 9 != 0) {
            throw new IllegalArgumentException(path + ".size must be a multiple of 9 between 9 and 54");
        }
        return size;
    }

    private void validateGuiButtons(String menuPath, int size, java.util.List<String> buttonNames) {
        java.util.Set<Integer> slots = new java.util.HashSet<>();
        for (String buttonName : buttonNames) {
            validateGuiItem(menuPath + "." + buttonName, size, slots, true);
        }
    }

    private void validateGuiItem(String path, int size, java.util.Set<Integer> occupiedSlots, boolean clickable) {
        ConfigurationSection section = getConfig().getConfigurationSection(path);
        if (section == null) {
            throw new IllegalArgumentException("Missing GUI item configuration: " + path);
        }
        String materialName = section.getString("material", "");
        if (org.bukkit.Material.matchMaterial(materialName) == null) {
            throw new IllegalArgumentException("Invalid GUI material at " + path + ".material: " + materialName);
        }
        int slot = section.getInt("slot", -1);
        if (slot < 0 || slot >= size) {
            throw new IllegalArgumentException(path + ".slot must be between 0 and " + (size - 1));
        }
        if ((clickable && section.getBoolean("enabled", true) || !clickable)
                && !occupiedSlots.add(slot)) {
            throw new IllegalArgumentException("GUI items share slot " + slot + " in " + path);
        }
        if (section.getString("name") == null) {
            throw new IllegalArgumentException("Missing GUI item name: " + path + ".name");
        }
    }

    private void validateSoundIdentifier(String path) {
        if (!getConfig().getBoolean(path + ".enabled", true)) {
            return;
        }
        String identifier = getConfig().getString(path + ".type", "");
        if (resolveSound(identifier) == null) {
            getLogger().warning("Invalid Minecraft sound identifier at " + path + ".type: " + identifier
                    + ". Use a Sound constant such as UI_TOAST_CHALLENGE_COMPLETE or a namespaced sound key.");
        }
    }

    private Sound resolveSound(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return null;
        }
        try {
            Field field = Sound.class.getField(identifier.toUpperCase(Locale.ROOT));
            Object value = field.get(null);
            if (value instanceof Sound sound) {
                return sound;
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {
            // Fall through to the namespaced key lookup.
        }
        try {
            NamespacedKey key = NamespacedKey.fromString(identifier.toLowerCase(Locale.ROOT));
            return key == null ? null : Registry.SOUNDS.get(key);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public void playConfiguredSound(Player player, String path) {
        if (!Bukkit.isPrimaryThread()) {
            runOnMain(() -> playConfiguredSound(player, path));
            return;
        }
        if (player == null || !player.isOnline() || !getConfig().getBoolean(path + ".enabled", true)) {
            return;
        }
        String identifier = getConfig().getString(path + ".type", "");
        Sound sound = resolveSound(identifier);
        if (sound == null) {
            getLogger().warning("Cannot play invalid Minecraft sound at " + path + ".type: " + identifier);
            return;
        }
        float volume = (float) getConfig().getDouble(path + ".volume", 1.0);
        float pitch = (float) getConfig().getDouble(path + ".pitch", 1.0);
        try {
            player.playSound(player.getLocation(), sound, volume, pitch);
        } catch (RuntimeException exception) {
            getLogger().warning("Could not play sound " + identifier + " for " + player.getName()
                    + " at " + path + ": " + exception.getMessage());
        }
    }

    private void showTierChange(Player player, String gamemode, TestCompletion completion, boolean manual) {
        if (!Bukkit.isPrimaryThread()) {
            runOnMain(() -> showTierChange(player, gamemode, completion, manual));
            return;
        }
        if (player == null || !player.isOnline()) {
            return;
        }
        boolean promotion = completion.newTier().ordinal() > completion.previousTier().ordinal();
        String section = manual ? "animations.manual-set"
                : promotion ? "animations.promotion" : "animations.demotion";
        if (!getConfig().getBoolean(section + ".enabled", true)) {
            return;
        }
        String colorName = getConfig().getString(section + ".color",
                manual ? "#B56BFF" : promotion ? "#00FFB5" : "#FF334F");
        Color color;
        try {
            String hex = colorName != null && colorName.startsWith("#")
                    ? colorName.substring(1) : colorName;
            if (hex == null) {
                throw new IllegalArgumentException("Expected a six-digit RGB color");
            }
            if (!hex.matches("[0-9a-fA-F]{6}")) {
                throw new IllegalArgumentException("Expected a six-digit RGB color");
            }
            color = Color.fromRGB(Integer.parseInt(hex, 16));
        } catch (IllegalArgumentException exception) {
            getLogger().warning("Invalid animation color " + colorName + "; using the default color.");
            color = manual ? Color.PURPLE : promotion ? Color.LIME : Color.RED;
        }
        Particle particle;
        try {
            String particleName = getConfig().getString(section + ".particle", "DUST");
            particle = Particle.valueOf((particleName == null ? "DUST" : particleName).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            getLogger().warning("Invalid animation particle in " + section + "; using DUST.");
            particle = Particle.DUST;
        }
        if (particle != Particle.DUST && particle.getDataType() != Void.class) {
            getLogger().warning("Animation particle in " + section + " requires additional data; using DUST.");
            particle = Particle.DUST;
        }
        Particle animationParticle = particle;
        Color animationColor = color;
        playConfiguredSound(player, section + ".sound");
        String titleGradient = manual ? "<gradient:#B56BFF:#FF4D6D>" : promotion
                ? "<gradient:#00FFB5:#00BFFF>" : "<gradient:#FF334F:#FFB300>";
        String previousTier = messages.tier(completion.previousTier());
        String newTier = messages.tier(completion.newTier());
        String heading = manual ? "✦ TIER UPDATED ✦"
                : promotion ? "✦ TIER PROMOTION ✦" : "✦ TIER DEMOTION ✦";
        int durationTicks = getConfig().getInt(section + ".duration", 60);
        int frameSpeed = getConfig().getInt(section + ".frame-speed", 3);
        boolean showParticles = getConfig().getBoolean(section + ".particles", true);
        java.util.List<Tier> tierNames = Arrays.stream(Tier.values())
                .filter(tier -> tier != Tier.UNRANKED)
                .toList();

        new BukkitRunnable() {
            private int frame;

            @Override
            public void run() {
                if (!player.isOnline() || frame * frameSpeed >= durationTicks) {
                    cancel();
                    return;
                }
                Tier spinningTier = tierNames.get(frame++ % tierNames.size());
                Title.Times frameTimes = Title.Times.times(Duration.ofMillis(70),
                        Duration.ofMillis(Math.max(100, frameSpeed * 50L)), Duration.ofMillis(70));
                player.showTitle(Title.title(
                        messages.component(titleGradient + "<bold>" + heading + "</bold></gradient>"),
                        messages.component(spinningTier == completion.newTier()
                                ? "<#FFFFFF>Tier: </#FFFFFF>" + messages.tier(spinningTier)
                                : "<#FFFFFF>Rolling: </#FFFFFF>" + messages.tier(spinningTier)),
                        frameTimes));
                if (showParticles) {
                    spawnAnimationParticles(player, animationParticle, animationColor, 18);
                }
            }
        }.runTaskTimer(this, 0L, frameSpeed);

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                String resultHeading = manual ? "TIER SET: " + newTier
                        : promotion ? "NEW TIER: " + newTier : "DEMOTED TO: " + newTier;
                String detail = previousTier + " <#FFFFFF>→</#FFFFFF> " + newTier
                        + " <#FFFFFF>|</#FFFFFF> <#B56BFF>" + gamemode
                        + "</#B56BFF> <#FFFFFF>|</#FFFFFF> <#00BFFF>"
                        + (manual ? "Points unchanged" : signed(completion.pointsDelta()) + " points")
                        + "</#00BFFF>";
                Title.Times resultTimes = Title.Times.times(Duration.ofMillis(300),
                        Duration.ofMillis(2_000), Duration.ofMillis(500));
                player.showTitle(Title.title(
                        messages.component(titleGradient + "<bold>" + resultHeading + "</bold></gradient>"),
                        messages.component(detail), resultTimes));
                if (showParticles) {
                    spawnAnimationParticles(player, animationParticle, animationColor, 80);
                }
            }
        }.runTaskLater(this, durationTicks);
    }

    private void spawnAnimationParticles(Player player, Particle particle, Color color, int count) {
        Location current = player.getLocation().add(0, 1, 0);
        if (particle == Particle.DUST) {
            player.getWorld().spawnParticle(particle, current, count, 0.45, 0.55, 0.45,
                    new Particle.DustOptions(color, count > 18 ? 2.0f : 1.4f));
        } else {
            player.getWorld().spawnParticle(particle, current, count, 0.45, 0.55, 0.45);
        }
    }

    private String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }
}
