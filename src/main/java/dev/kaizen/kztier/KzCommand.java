package dev.kaizen.kztier;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class KzCommand implements CommandExecutor {
    private final KZTiertestPlugin plugin;

    public KzCommand(KZTiertestPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            usage(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "request" -> request(sender, args);
            case "queue" -> queue(sender);
            case "approve" -> approve(sender, args);
            case "result" -> result(sender, args);
            case "profile" -> profile(sender, args);
            case "leaderboard" -> leaderboard(sender, args);
            case "status" -> status(sender);
            case "start" -> start(sender, args);
            case "stop" -> stop(sender);
            default -> usage(sender);
        }
        return true;
    }

    private void request(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || args.length != 2) {
            usage(sender);
            return;
        }
        Gamemode mode = resolveGamemode(sender, args[1]);
        if (mode != null) {
            plugin.testManager().request(player, mode);
        }
    }

    private void queue(CommandSender sender) {
        String queue = plugin.testManager().queueDescription();
        if (queue == null) {
            plugin.messages().send(sender, "queue-empty");
            return;
        }
        for (String line : queue.split("\n")) {
            sender.sendMessage(plugin.messages().component("<yellow>" + line + "</yellow>"));
        }
    }

    private void approve(CommandSender sender, String[] args) {
        if (!(sender instanceof Player tester) || args.length != 2) {
            usage(sender);
            return;
        }
        Player requester = Bukkit.getPlayerExact(args[1]);
        if (requester == null) {
            sender.sendMessage(plugin.messages().component("<red>That player is not online.</red>"));
            return;
        }
        plugin.testManager().approve(tester, requester);
    }

    private void result(CommandSender sender, String[] args) {
        if (!(sender instanceof Player tester) || args.length != 3) {
            usage(sender);
            return;
        }
        Player player = Bukkit.getPlayerExact(args[1]);
        if (player == null) {
            sender.sendMessage(plugin.messages().component("<red>That player is not online.</red>"));
            return;
        }
        TestOutcome outcome;
        try {
            outcome = TestOutcome.valueOf(args[2].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            sender.sendMessage(plugin.messages().component("<red>Result must be win, loss, or stopped.</red>"));
            return;
        }
        plugin.testManager().complete(tester, player, outcome);
    }

    private void profile(CommandSender sender, String[] args) {
        if (args.length > 2) {
            usage(sender);
            return;
        }
        if (!plugin.isDatabaseReady()) {
            plugin.messages().send(sender, "database-loading");
            return;
        }
        var future = args.length == 1 && sender instanceof Player player
                ? plugin.database().profile(player.getUniqueId())
                : args.length == 2 ? plugin.database().profile(args[1]) : null;
        if (future == null) {
            sender.sendMessage(plugin.messages().component("<red>Console must specify a player name.</red>"));
            return;
        }
        future.whenComplete((profile, error) -> plugin.runOnMain(() -> {
            if (error != null) {
                plugin.reportDatabaseError("load player profile", error);
                sender.sendMessage(plugin.messages().component("<red>Could not load player profile.</red>"));
            } else if (profile == null) {
                plugin.messages().send(sender, "no-data");
            } else {
                showProfile(sender, profile);
            }
        }));
    }

    private void leaderboard(CommandSender sender, String[] args) {
        if (args.length > 2) {
            usage(sender);
            return;
        }
        if (!plugin.isDatabaseReady()) {
            plugin.messages().send(sender, "database-loading");
            return;
        }
        if (args.length == 1) {
            plugin.database().overallLeaderboard().whenComplete((entries, error) -> plugin.runOnMain(() ->
                    showLeaderboard(sender, "Overall", entries, error)));
            return;
        }
        Gamemode mode = resolveGamemode(sender, args[1]);
        if (mode != null) {
            plugin.database().leaderboard(mode).whenComplete((entries, error) -> plugin.runOnMain(() ->
                    showLeaderboard(sender, mode.displayName(), entries, error)));
        }
    }

    private void status(CommandSender sender) {
        if (plugin.testManager().isOpen()) {
            sender.sendMessage(plugin.messages().component("<green>Testing is open. Remaining: "
                    + plugin.testManager().formatRemaining() + ". Queue: "
                    + plugin.testManager().queuedCount() + "</green>"));
        } else {
            sender.sendMessage(plugin.messages().component("<red>Testing is closed.</red>"));
        }
    }

    private void start(CommandSender sender, String[] args) {
        if (!sender.hasPermission("kztier.admin")) {
            sender.sendMessage(plugin.messages().component("<red>You do not have permission to control testing.</red>"));
            return;
        }
        if (args.length != 2) {
            usage(sender);
            return;
        }
        try {
            Duration duration = DurationParser.parse(args[1]);
            plugin.testManager().start(duration);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            sender.sendMessage(plugin.messages().component("<red>Invalid duration. Examples: 2h, 30m, 1d2h.</red>"));
        }
    }

    private void stop(CommandSender sender) {
        if (!sender.hasPermission("kztier.admin")) {
            sender.sendMessage(plugin.messages().component("<red>You do not have permission to control testing.</red>"));
            return;
        }
        plugin.testManager().stop(true);
    }

    private Gamemode resolveGamemode(CommandSender sender, String name) {
        Gamemode mode = Gamemode.fromName(name).orElse(null);
        if (mode == null || !plugin.config().getBoolean("gamemodes." + mode.displayName() + ".enabled", true)) {
            plugin.messages().send(sender, "invalid-gamemode",
                    Map.of("modes", plugin.enabledGamemodes()));
            return null;
        }
        return mode;
    }

    private void showLeaderboard(CommandSender sender, String label, List<LeaderboardEntry> entries, Throwable error) {
        if (error != null) {
            plugin.reportDatabaseError("load leaderboard", error);
            sender.sendMessage(plugin.messages().component("<red>Could not load leaderboard.</red>"));
            return;
        }
        sender.sendMessage(plugin.messages().component("<gold><bold>KZTIERTEST LEADERBOARD</bold></gold>"));
        sender.sendMessage(plugin.messages().component("<yellow>Gamemode: " + label + "</yellow>"));
        if (entries.isEmpty()) {
            plugin.messages().send(sender, "no-data");
            return;
        }
        for (int index = 0; index < entries.size(); index++) {
            LeaderboardEntry entry = entries.get(index);
            sender.sendMessage(plugin.messages().component("<gray>#" + (index + 1) + " "
                    + entry.username() + " - " + entry.tier().name() + " - " + entry.points() + " points</gray>"));
        }
    }

    private void showProfile(CommandSender sender, PlayerProfile profile) {
        sender.sendMessage(plugin.messages().component("<gold><bold>Profile: " + profile.username() + "</bold></gold>"));
        sender.sendMessage(plugin.messages().component("<yellow>Overall tier: " + profile.highestCurrentTier()
                + " | Highest tier: " + profile.gamemodes().values().stream()
                .map(PlayerStats::highestTier).max(Enum::compareTo).orElse(Tier.UNRANKED)
                + " | Total points: " + profile.totalPoints() + " | Rank: #" + profile.rank() + "</yellow>"));
        for (Gamemode mode : Gamemode.values()) {
            PlayerStats stats = profile.gamemodes().get(mode);
            sender.sendMessage(plugin.messages().component("<gray>" + mode.displayName() + ": "
                    + stats.tier() + " (" + stats.points() + " points; best " + stats.highestTier() + ")</gray>"));
        }
        sender.sendMessage(plugin.messages().component("<gold>Recent tier changes:</gold>"));
        if (profile.tierHistory().isEmpty()) {
            sender.sendMessage(plugin.messages().component("<gray>None</gray>"));
        } else {
            DateTimeFormatter timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                    .withZone(ZoneId.systemDefault());
            profile.tierHistory().forEach(entry -> sender.sendMessage(plugin.messages().component("<gray>"
                    + entry.gamemode() + ": " + entry.previousTier() + " → " + entry.newTier()
                    + " (" + entry.points() + " points) at " + timestamp.format(entry.time()) + "</gray>")));
        }
        sender.sendMessage(plugin.messages().component("<gold>Recent tests:</gold>"));
        if (profile.history().isEmpty()) {
            sender.sendMessage(plugin.messages().component("<gray>None</gray>"));
            return;
        }
        DateTimeFormatter timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(ZoneId.systemDefault());
        profile.history().forEach(entry -> sender.sendMessage(plugin.messages().component("<gray>"
                + entry.gamemode() + " - " + entry.outcome().name().toLowerCase(Locale.ROOT)
                + " (" + signed(entry.pointsDelta()) + ") by " + entry.tester()
                + " at " + timestamp.format(entry.time()) + "</gray>")));
    }

    private String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }

    private void usage(CommandSender sender) {
        plugin.messages().send(sender, "usage");
    }
}
