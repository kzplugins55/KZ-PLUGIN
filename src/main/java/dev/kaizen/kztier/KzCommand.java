package dev.kaizen.kztier;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class KzCommand implements CommandExecutor, TabCompleter {
    private final KZTiertestPlugin plugin;

    public KzCommand(KZTiertestPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "help" -> help(sender);
            case "reload" -> reload(sender);
            case "request" -> request(sender, args);
            case "queue" -> queue(sender);
            case "approve" -> approve(sender, args);
            case "result" -> result(sender, args);
            case "profile" -> profile(sender, args);
            case "points" -> points(sender, args);
            case "leaderboard" -> leaderboard(sender, args);
            case "test" -> test(sender, args);
            case "set" -> set(sender, args);
            case "status" -> status(sender);
            case "start" -> start(sender, args);
            case "stop" -> stop(sender);
            case "gui" -> gui(sender);
            default -> usage(sender);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return matching(List.of("help", "reload", "profile", "leaderboard", "test", "set",
                    "start", "stop", "gui", "points", "request", "queue", "approve", "result", "status"),
                    args[0]);
        }
        if (args.length == 2) {
            return switch (args[0].toLowerCase(Locale.ROOT)) {
                case "profile", "points", "approve", "result", "test", "set" -> matching(
                        Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
                case "leaderboard", "request" -> matching(
                        enabledGamemodes(), args[1]);
                case "start" -> matching(List.of("2h", "30m", "1d"), args[1]);
                default -> List.of();
            };
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("set")) {
            return matching(java.util.Arrays.stream(Tier.values()).filter(tier -> tier != Tier.UNRANKED)
                    .map(Tier::name).toList(), args[2]);
        }
        if (args.length == 3 && (args[0].equalsIgnoreCase("test")
                || args[0].equalsIgnoreCase("leaderboard"))) {
            return matching(enabledGamemodes(), args[2]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("result")) {
            return matching(List.of("win", "loss", "stopped"), args[2]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("set")) {
            return matching(enabledGamemodes(), args[3]);
        }
        return List.of();
    }

    private List<String> matching(List<String> values, String prefix) {
        return values.stream().filter(value -> value.regionMatches(true, 0, prefix, 0, prefix.length())).toList();
    }

    private List<String> enabledGamemodes() {
        return java.util.Arrays.stream(Gamemode.values())
                .filter(mode -> plugin.config().getBoolean("gamemodes." + mode.displayName() + ".enabled", true))
                .map(Gamemode::displayName)
                .toList();
    }

    private void help(CommandSender sender) {
        String header = "<gradient:#FF1744:#FF4D6D><bold>KZTIERTEST COMMANDS</bold></gradient>";
        String root = "/KzTiertest";
        String body = "\n<#00BFFF><bold>PLAYER</bold></#00BFFF>\n"
                + " <#B56BFF>" + root + " profile [player]</#B56BFF> <#FFFFFF>View a player profile.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " leaderboard [gamemode]</#B56BFF> <#FFFFFF>View top 10.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " gui</#B56BFF> <#FFFFFF>Open the premium menu.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " request <gamemode></#B56BFF> <#FFFFFF>Request a test.</#FFFFFF>\n"
                + " <#FFB300><bold>ADMIN</bold></#FFB300>\n"
                + " <#B56BFF>" + root + " set <player> <tier> [gamemode]</#B56BFF> <#FFFFFF>Set tier; points stay unchanged.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " points <player></#B56BFF> <#FFFFFF>View points by mode.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " reload</#B56BFF> <#FFFFFF>Reload config.yml.</#FFFFFF>\n"
                + " <#FF334F><bold>TESTING</bold></#FF334F>\n"
                + " <#B56BFF>" + root + " test <player> [gamemode]</#B56BFF> <#FFFFFF>Queue a player's test.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " start [duration]</#B56BFF> <#FFFFFF>Open testing.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " stop</#B56BFF> <#FFFFFF>Stop testing safely.</#FFFFFF>\n"
                + " <#B56BFF>" + root + " approve|result|queue|status</#B56BFF> <#FFFFFF>Manage test requests.</#FFFFFF>";
        plugin.messages().sendPrefixed(sender, header + body);
    }

    private void reload(CommandSender sender) {
        if (!requireAdmin(sender)) {
            return;
        }
        if (plugin.reloadSettings()) {
            plugin.messages().sendPrefixed(sender, "<#00FFB5>Configuration reloaded.");
        } else {
            plugin.messages().sendPrefixed(sender, "<#FF334F>Configuration is invalid; see server log.");
        }
    }

    private void gui(CommandSender sender) {
        if (sender instanceof Player player) {
            plugin.gui().open(player);
        } else {
            plugin.messages().sendPrefixed(sender, "<#FF334F>This command can only be used in-game.");
        }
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
            plugin.messages().sendPrefixed(sender, "<#B56BFF>" + line + "</#B56BFF>");
        }
    }

    private void approve(CommandSender sender, String[] args) {
        if (!(sender instanceof Player tester) || args.length != 2) {
            usage(sender);
            return;
        }
        Player requester = Bukkit.getPlayerExact(args[1]);
        if (requester == null) {
            plugin.messages().sendPrefixed(sender, "<#FF334F>That player is not online.");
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
            plugin.messages().sendPrefixed(sender, "<#FF334F>That player is not online.");
            return;
        }
        TestOutcome outcome;
        try {
            outcome = TestOutcome.valueOf(args[2].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            plugin.messages().sendPrefixed(sender, "<#FF334F>Result must be win, loss, or stopped.");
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
            plugin.messages().sendPrefixed(sender, "<#FF334F>Console must specify a player name.");
            return;
        }
        future.whenComplete((profile, error) -> plugin.runOnMain(() -> {
            if (error != null) {
                plugin.reportDatabaseError("load player profile", error);
                plugin.messages().sendPrefixed(sender, "<#FF334F>Could not load player profile.");
            } else if (profile == null) {
                plugin.messages().send(sender, "no-data");
            } else {
                showProfile(sender, profile);
            }
        }));
    }

    private void points(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) {
            return;
        }
        if (args.length != 2) {
            usage(sender);
            return;
        }
        if (!plugin.isDatabaseReady()) {
            plugin.messages().send(sender, "database-loading");
            return;
        }
        plugin.database().profile(args[1]).whenComplete((profile, error) -> plugin.runOnMain(() -> {
            if (error != null) {
                plugin.reportDatabaseError("load player points", error);
                plugin.messages().sendPrefixed(sender, "<#FF334F>Could not load player points.");
            } else if (profile == null) {
                plugin.messages().send(sender, "no-data");
            } else {
                plugin.messages().sendPrefixed(sender, "<#FF4D6D><bold>" + profile.username()
                        + " POINTS</bold></#FF4D6D>");
                for (Gamemode mode : Gamemode.values()) {
                    PlayerStats stats = profile.gamemodes().get(mode);
                    plugin.messages().sendPrefixed(sender, "<#B56BFF>" + mode.displayName()
                            + "</#B56BFF>: <#00BFFF>" + stats.points()
                            + "</#00BFFF> | tier " + plugin.messages().tier(stats.tier()));
                }
                plugin.messages().sendPrefixed(sender, "<#00BFFF>Total: <#B56BFF>"
                        + profile.totalPoints() + "</#B56BFF> | Rank: <#FFB300>#"
                        + profile.rank() + "</#FFB300>");
            }
        }));
    }

    private void test(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) {
            return;
        }
        if (args.length < 2 || args.length > 3) {
            usage(sender);
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            plugin.messages().sendPrefixed(sender, "<#FF334F>That player must be online to queue a test.");
            return;
        }
        Gamemode mode = args.length == 3 ? resolveGamemode(sender, args[2])
                : resolveGamemode(sender, plugin.config().getString("testing.default-gamemode", "Sword"));
        if (mode != null) {
            plugin.testManager().request(target, mode);
        }
    }

    private void set(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) {
            return;
        }
        if (args.length < 3 || args.length > 4) {
            usage(sender);
            return;
        }
        Tier tier;
        try {
            tier = Tier.valueOf(args[2].toUpperCase(Locale.ROOT));
            if (tier == Tier.UNRANKED) {
                throw new IllegalArgumentException("UNRANKED cannot be manually assigned");
            }
        } catch (IllegalArgumentException exception) {
            plugin.messages().sendPrefixed(sender, "<#FF334F>Unknown tier. Use LT5 through HT1.");
            return;
        }
        Gamemode mode = args.length == 4 ? Gamemode.fromName(args[3]).orElse(null) : null;
        if (args.length == 4 && mode == null) {
            plugin.messages().send(sender, "invalid-gamemode", Map.of("modes", plugin.enabledGamemodes()));
            return;
        }
        Player online = Bukkit.getPlayerExact(args[1]);
        if (online != null) {
            plugin.setTier(online.getUniqueId(), online.getName(), sender, tier, mode);
            return;
        }
        if (!plugin.isDatabaseReady()) {
            plugin.messages().send(sender, "database-loading");
            return;
        }
        plugin.database().profile(args[1]).whenComplete((profile, error) -> plugin.runOnMain(() -> {
            if (error != null) {
                plugin.reportDatabaseError("find player for manual tier change", error);
                plugin.messages().sendPrefixed(sender, "<#FF334F>Could not find that player.");
            } else if (profile == null) {
                plugin.messages().send(sender, "no-data");
            } else {
                plugin.setTier(profile.playerId(), profile.username(), sender, tier, mode);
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
            plugin.messages().sendPrefixed(sender, "<#00FFB5>Testing is open. Remaining: <#B56BFF>"
                    + plugin.testManager().formatRemaining() + "</#B56BFF>. Queue: <#00BFFF>"
                    + plugin.testManager().queuedCount() + "</#00BFFF>");
        } else {
            plugin.messages().sendPrefixed(sender, "<#FF334F>Testing is closed.");
        }
    }

    private void start(CommandSender sender, String[] args) {
        if (!requireAdmin(sender)) {
            return;
        }
        if (args.length > 2) {
            usage(sender);
            return;
        }
        try {
            String durationValue = args.length == 2 ? args[1]
                    : plugin.config().getString("testing.default-duration", "2h");
            Duration duration = DurationParser.parse(durationValue);
            plugin.testManager().start(duration);
        } catch (IllegalArgumentException | ArithmeticException exception) {
            plugin.messages().sendPrefixed(sender,
                    "<#FF334F>Invalid duration. Examples: 2h, 30m, 1d2h.</#FF334F>");
        }
    }

    private void stop(CommandSender sender) {
        if (!requireAdmin(sender)) {
            return;
        }
        plugin.testManager().stop(true);
    }

    private boolean requireAdmin(CommandSender sender) {
        if (sender.hasPermission("kztier.admin")) {
            return true;
        }
        plugin.messages().sendPrefixed(sender, "<#FF334F>You do not have permission to do that.");
        return false;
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
            plugin.messages().sendPrefixed(sender, "<#FF334F>Could not load leaderboard.");
            return;
        }
        plugin.messages().sendPrefixed(sender, "<#FF4D6D><bold>KZTIERTEST LEADERBOARD</bold></#FF4D6D>");
        plugin.messages().sendPrefixed(sender, "<#00BFFF>Gamemode: <#B56BFF>" + label + "</#B56BFF>");
        if (entries.isEmpty()) {
            plugin.messages().send(sender, "no-data");
            return;
        }
        for (int index = 0; index < entries.size(); index++) {
            LeaderboardEntry entry = entries.get(index);
            plugin.messages().sendPrefixed(sender, "<#FFB300>#" + (index + 1) + "</#FFB300> "
                    + "<#B56BFF>" + entry.username() + "</#B56BFF> - " + plugin.messages().tier(entry.tier())
                    + " - <#00BFFF>" + entry.points() + " points</#00BFFF>");
        }
    }

    private void showProfile(CommandSender sender, PlayerProfile profile) {
        plugin.messages().sendPrefixed(sender, "<#FF4D6D><bold>Profile: " + profile.username() + "</bold></#FF4D6D>");
        plugin.messages().sendPrefixed(sender, "<#00BFFF>Overall tier: "
                + plugin.messages().tier(profile.highestCurrentTier())
                + " | Highest tier: " + plugin.messages().tier(profile.gamemodes().values().stream()
                .map(PlayerStats::highestTier).max(Enum::compareTo).orElse(Tier.UNRANKED))
                + " | Total points: " + profile.totalPoints() + " | Rank: #" + profile.rank());
        for (Gamemode mode : Gamemode.values()) {
            PlayerStats stats = profile.gamemodes().get(mode);
            plugin.messages().sendPrefixed(sender, "<#B56BFF>" + mode.displayName()
                    + "</#B56BFF>: " + plugin.messages().tier(stats.tier()) + " (<#00BFFF>" + stats.points()
                    + " points</#00BFFF>; best " + plugin.messages().tier(stats.highestTier()) + ")");
        }
        plugin.messages().sendPrefixed(sender, "<#FF4D6D>Recent tier changes:</#FF4D6D>");
        if (profile.tierHistory().isEmpty()) {
            plugin.messages().sendPrefixed(sender, "<#B56BFF>None");
        } else {
            DateTimeFormatter timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                    .withZone(ZoneId.systemDefault());
            profile.tierHistory().forEach(entry -> plugin.messages().sendPrefixed(sender, "<#B56BFF>"
                    + entry.gamemode() + ": " + plugin.messages().tier(entry.previousTier()) + " → "
                    + plugin.messages().tier(entry.newTier())
                    + " (" + entry.points() + " points) at " + timestamp.format(entry.time()) + "</#B56BFF>"));
        }
        plugin.messages().sendPrefixed(sender, "<#FF4D6D>Recent tests:</#FF4D6D>");
        if (profile.history().isEmpty()) {
            plugin.messages().sendPrefixed(sender, "<#B56BFF>None");
            return;
        }
        DateTimeFormatter timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(ZoneId.systemDefault());
        profile.history().forEach(entry -> plugin.messages().sendPrefixed(sender, "<#B56BFF>"
                + entry.gamemode() + " - " + entry.outcome().name().toLowerCase(Locale.ROOT)
                + " (" + signed(entry.pointsDelta()) + ") by " + entry.tester()
                + " at " + timestamp.format(entry.time()) + "</#B56BFF>"));
    }

    private String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }

    private void usage(CommandSender sender) {
        plugin.messages().send(sender, "usage");
    }
}
