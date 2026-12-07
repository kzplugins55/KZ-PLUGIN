package dev.kaizen.kztier;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import net.kyori.adventure.title.Title;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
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
                            if (tester != null) {
                                messages.send(tester, "test-completed", messageParameters);
                            }
                        }
                        if (completion.tierChanged()) {
                            showTierChange(player, session.gamemode(), completion, false);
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
            if ("<gradient:#20e3b2:#29ffc6>[KZTiertest]</gradient> "
                    .equals(getConfig().getString("prefix"))) {
                getConfig().set("prefix", defaults.getString("prefix"));
            }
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
                for (int index = 0; index < changes.size(); index++) {
                    TestCompletion change = changes.get(index);
                    Gamemode changedMode = gamemode == null ? Gamemode.values()[index] : gamemode;
                    if (change.tierChanged()) {
                        showTierChange(Bukkit.getPlayer(playerId), changedMode, change, true);
                        if (discordBot != null) {
                            discordBot.sendTierChange(playerName, playerId.toString(), changedMode, change);
                        }
                    }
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
    }

    private void showTierChange(Player player, Gamemode gamemode, TestCompletion completion, boolean manual) {
        if (player == null) {
            return;
        }
        boolean promotion = completion.newTier().ordinal() > completion.previousTier().ordinal();
        String section = manual ? "animations.manual" : promotion ? "animations.promotion" : "animations.demotion";
        String colorName = getConfig().getString(section + ".color",
                manual ? "#B56BFF" : promotion ? "#00FFB5" : "#FF334F");
        Color color;
        try {
            String hex = colorName.startsWith("#") ? colorName.substring(1) : colorName;
            if (!hex.matches("[0-9a-fA-F]{6}")) {
                throw new IllegalArgumentException("Expected a six-digit RGB color");
            }
            color = Color.fromRGB(Integer.parseInt(hex, 16));
        } catch (IllegalArgumentException exception) {
            getLogger().warning("Invalid animation color " + colorName + "; using the default color.");
            color = promotion ? Color.LIME : Color.RED;
        }
        Location location = player.getLocation().add(0, 1, 0);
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
        String soundName = getConfig().getString(section + ".sound", manual
                ? "minecraft:block.amethyst_block.chime"
                : promotion ? "minecraft:entity.player.levelup" : "minecraft:entity.villager.no");
        if (soundName == null) {
            soundName = "minecraft:entity.player.levelup";
        }
        NamespacedKey soundKey = NamespacedKey.fromString(soundName);
        Sound sound = soundKey == null ? null : Registry.SOUNDS.get(soundKey);
        if (sound == null) {
            getLogger().warning("Invalid animation sound in " + section + ": " + soundName);
        } else {
            player.playSound(location, sound, 1.0f, manual ? 1.0f : promotion ? 1.2f : 0.8f);
        }
        String accent = manual ? "#B56BFF" : promotion ? "#00FFB5" : "#FF334F";
        String heading = manual ? "TIER UPDATED" : promotion ? "PROMOTED!" : "DEMOTED";
        String titleGradient = manual ? "<gradient:#B56BFF:#FF4D6D>" : promotion
                ? "<gradient:#00FFB5:#00BFFF>" : "<gradient:#FF334F:#FFB300>";
        player.showTitle(Title.title(messages.component(titleGradient + "<bold>" + heading + "</bold></gradient>"),
                messages.component("<#FFFFFF>" + completion.previousTier() + " <#505050>→</#505050> "
                        + completion.newTier() + "</#FFFFFF>"),
                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(500))));
        player.sendMessage(messages.component(getConfig().getString("prefix", "")
                + "<#B56BFF>" + gamemode.displayName() + "</#B56BFF> | <#00BFFF>Points: "
                + completion.points() + "</#00BFFF> | <" + accent + ">"
                + (manual ? "No points changed" : signed(completion.pointsDelta()) + " points")
                + "</" + accent + ">"));
        new BukkitRunnable() {
            private int step;

            @Override
            public void run() {
                if (!player.isOnline() || step++ >= 6) {
                    cancel();
                    return;
                }
                Location current = player.getLocation().add(0, 1, 0);
                if (animationParticle == Particle.DUST) {
                    player.getWorld().spawnParticle(animationParticle, current, 18, 0.45, 0.55, 0.45,
                            new Particle.DustOptions(animationColor, 1.4f));
                } else {
                    player.getWorld().spawnParticle(animationParticle, current, 18, 0.45, 0.55, 0.45);
                }
            }
        }.runTaskTimer(this, 0L, 5L);
    }

    private String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }
}
