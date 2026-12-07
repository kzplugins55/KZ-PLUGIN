package dev.kaizen.kztier;

import org.bukkit.Bukkit;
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
    private DiscordBot discordBot;
    private volatile boolean databaseReady;

    @Override
    public void onEnable() {
        saveDefaultConfig();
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
        } catch (IllegalArgumentException exception) {
            getLogger().severe("Invalid points configuration: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        messages = new MessageService(getConfig());
        database = new TierDatabase(getDataFolder(), getLogger(), tiers);
        testManager = new TestManager(this);
        getServer().getPluginManager().registerEvents(testManager, this);
        if (getCommand("kzt") == null) {
            getLogger().severe("The kzt command is missing from plugin.yml.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getCommand("kzt").setExecutor(new KzCommand(this));

        database.initialize().whenComplete((ignored, error) -> runOnMain(() -> {
            if (error != null) {
                reportDatabaseError("initialize SQLite", error);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
            databaseReady = true;
            getLogger().info("Player database is ready.");
        }));
        startDiscordBot();
        getLogger().info("KZTiertest 1.1.1 by KAIZEN enabled.");
    }

    @Override
    public void onDisable() {
        if (testManager != null) {
            testManager.stop(false);
        }
        if (discordBot != null) {
            discordBot.close();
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
                                tester.sendMessage(messages.component("<red>The result could not be saved.</red>"));
                            }
                            return;
                        }
                        if (completion.duplicate()) {
                            getLogger().warning("A duplicate test reward was blocked for test " + session.testId());
                            return;
                        }
                        Player player = Bukkit.getPlayer(session.playerId());
                        Player tester = Bukkit.getPlayer(session.testerId());
                        if (outcome != TestOutcome.STOPPED) {
                            Map<String, String> placeholders = Map.of(
                                    "player", session.playerName(),
                                    "result", outcome.name().toLowerCase(Locale.ROOT),
                                    "gamemode", session.gamemode().displayName(),
                                    "points", signed(completion.pointsDelta()),
                                    "total", Integer.toString(completion.points()));
                            if (player != null) {
                                messages.send(player, "test-completed", placeholders);
                            }
                            if (tester != null) {
                                messages.send(tester, "test-completed", placeholders);
                            }
                        }
                        if (completion.tierChanged()) {
                            showTierChange(player, session, completion);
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

    private void showTierChange(Player player, TestSession session, TestCompletion completion) {
        if (player == null) {
            return;
        }
        boolean promotion = completion.newTier().ordinal() > completion.previousTier().ordinal();
        String section = promotion ? "animations.promotion" : "animations.demotion";
        String colorName = getConfig().getString(section + ".color", promotion ? "#29ffc6" : "#ff4b5c");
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
            particle = Particle.valueOf(getConfig().getString(section + ".particle", "DUST").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            getLogger().warning("Invalid animation particle in " + section + "; using DUST.");
            particle = Particle.DUST;
        }
        if (particle != Particle.DUST && particle.getDataType() != Void.class) {
            getLogger().warning("Animation particle in " + section + " requires additional data; using DUST.");
            particle = Particle.DUST;
        }
        if (particle == Particle.DUST) {
            player.getWorld().spawnParticle(particle, location, 80, 0.6, 0.8, 0.6,
                    new Particle.DustOptions(color, 1.5f));
        } else {
            player.getWorld().spawnParticle(particle, location, 80, 0.6, 0.8, 0.6);
        }
        String soundName = getConfig().getString(section + ".sound",
                promotion ? "minecraft:entity.player.levelup" : "minecraft:entity.villager.no");
        NamespacedKey soundKey = NamespacedKey.fromString(soundName);
        Sound sound = soundKey == null ? null : Registry.SOUNDS.get(soundKey);
        if (sound == null) {
            getLogger().warning("Invalid animation sound in " + section + ": " + soundName);
        } else {
            player.playSound(location, sound, 1.0f, promotion ? 1.2f : 0.8f);
        }
        String title = (promotion ? "<green><bold>PROMOTED!</bold></green>"
                : "<red><bold>DEMOTED</bold></red>") + " <gray>" + completion.previousTier().name()
                + " → " + completion.newTier().name() + "</gray>";
        player.sendMessage(messages.component(title));
        player.sendMessage(messages.component("<gray>" + session.gamemode().displayName()
                + " | Current points: " + completion.points() + "</gray>"));
    }

    private String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }
}
