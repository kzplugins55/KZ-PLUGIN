package dev.kaizen.kztier;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.ExceptionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import org.bukkit.Bukkit;

import java.awt.Color;
import java.time.Duration;
import java.util.List;

public final class DiscordBot extends ListenerAdapter implements AutoCloseable {
    private final KZTiertestPlugin plugin;
    private final String guildId;
    private final String channelId;
    private final String activity;
    private JDA jda;

    private DiscordBot(KZTiertestPlugin plugin, String token, String guildId, String channelId, String activity) {
        this.plugin = plugin;
        this.guildId = guildId;
        this.channelId = channelId;
        this.activity = activity;
        jda = JDABuilder.createDefault(token)
                .setActivity(Activity.playing(activity))
                .addEventListeners(this)
                .build();
    }

    public static DiscordBot start(KZTiertestPlugin plugin, String token, String guildId, String channelId,
                                   String activity) {
        return new DiscordBot(plugin, token, guildId, channelId, activity);
    }

    @Override
    public void onReady(ReadyEvent event) {
        Guild guild = event.getJDA().getGuildById(guildId);
        if (guild == null) {
            plugin.getLogger().severe("The bot is not a member of configured Discord server " + guildId + ".");
            return;
        }
        if (guild.getTextChannelById(channelId) == null) {
            plugin.getLogger().severe("Configured Discord notification channel is unavailable in server "
                    + guildId + ": " + channelId);
        }
        registerCommands(guild);
    }

    @Override
    public void onException(ExceptionEvent event) {
        plugin.getLogger().severe("Discord connection error: " + event.getCause().getMessage());
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        switch (event.getName()) {
            case "kztiertest", "kztierstest" -> handleTestingCommand(event);
            case "leaderboard" -> handleLeaderboard(event);
            default -> {
            }
        }
    }

    public void sendTierChange(String username, String uuid, Gamemode gamemode, TestCompletion completion) {
        JDA activeJda = jda;
        if (activeJda == null) {
            plugin.getLogger().warning("Skipped Discord tier notification because the bot is disconnected.");
            return;
        }
        TextChannel channel = activeJda.getTextChannelById(channelId);
        if (channel == null) {
            plugin.getLogger().severe("Configured Discord notification channel is unavailable: " + channelId);
            return;
        }
        boolean promotion = completion.newTier().ordinal() > completion.previousTier().ordinal();
        EmbedBuilder embed = new EmbedBuilder()
                .setTitle(promotion ? "Player promoted" : "Player demoted")
                .setColor(Color.decode(plugin.messages().tierColor(completion.newTier())))
                .setThumbnail("https://mc-heads.net/avatar/" + uuid + "/128")
                .addField("Player", username, true)
                .addField("Previous tier", completion.previousTier().name(), true)
                .addField("New tier", completion.newTier().name(), true)
                .addField("Current points", Integer.toString(completion.points()), true)
                .addField("Gamemode", gamemode.displayName(), true)
                .addField("Status", promotion ? "Promotion" : "Demotion", true);
        channel.sendMessageEmbeds(embed.build()).queue(
                ignored -> plugin.getLogger().fine("Discord tier notification sent for " + username + "."),
                error -> plugin.getLogger().severe("Could not send Discord tier notification: " + error.getMessage()));
    }

    @Override
    public void close() {
        if (jda != null) {
            jda.shutdownNow();
            jda = null;
        }
    }

    private void registerCommands(Guild guild) {
        guild.updateCommands().addCommands(
                Commands.slash("kztiertest", "Manage the KZTiertest testing session")
                        .addSubcommands(
                                new SubcommandData("start", "Open testing for a duration")
                                        .addOption(OptionType.STRING, "time", "Duration such as 2h or 30m", true),
                                new SubcommandData("stop", "Close testing and cancel active tests")),
                Commands.slash("kztierstest", "Manage the KZTiertest testing session")
                        .addSubcommands(
                                new SubcommandData("start", "Open testing for a duration")
                                        .addOption(OptionType.STRING, "time", "Duration such as 2h or 30m", true),
                                new SubcommandData("stop", "Close testing and cancel active tests")),
                Commands.slash("leaderboard", "Show the top 10 players in a gamemode")
                        .addOption(OptionType.STRING, "gamemode", "Sword, Axe, Crystal, UHC, SMP, Pot, NethOP, Mace",
                                true)
        ).queue(
                ignored -> plugin.getLogger().info("Discord slash commands registered in server " + guild.getName()),
                error -> plugin.getLogger().severe("Could not register Discord slash commands: " + error.getMessage()));
    }

    private void handleTestingCommand(SlashCommandInteractionEvent event) {
        if (event.getSubcommandName() == null) {
            event.reply("Choose start or stop.").setEphemeral(true).queue();
            return;
        }
        if (event.getMember() == null || !event.getMember().hasPermission(Permission.ADMINISTRATOR)) {
            event.reply("Only Discord server administrators can control testing.")
                    .setEphemeral(true).queue();
            return;
        }

        if (event.getSubcommandName().equals("start")) {
            String value = event.getOption("time").getAsString();
            Duration duration;
            try {
                duration = DurationParser.parse(value);
            } catch (IllegalArgumentException | ArithmeticException exception) {
                event.reply("Invalid duration. Examples: `2h`, `30m`, `1d2h`.")
                        .setEphemeral(true).queue();
                return;
            }
            event.deferReply(true).queue();
            Bukkit.getScheduler().runTask(plugin, () -> {
                plugin.testManager().start(duration);
                event.getHook().sendMessage("Testing started. Time remaining: "
                        + plugin.testManager().formatRemaining() + ".").queue();
            });
        } else if (event.getSubcommandName().equals("stop")) {
            event.deferReply(true).queue();
            Bukkit.getScheduler().runTask(plugin, () -> {
                plugin.testManager().stop(true);
                event.getHook().sendMessage("Testing stopped; active tests were safely cancelled.").queue();
            });
        } else {
            event.reply("Unknown testing action.").setEphemeral(true).queue();
        }
    }

    private void handleLeaderboard(SlashCommandInteractionEvent event) {
        Gamemode mode = Gamemode.fromName(event.getOption("gamemode").getAsString()).orElse(null);
        if (mode == null || !plugin.config().getBoolean("gamemodes." + mode.displayName() + ".enabled", true)) {
            event.reply("Unknown or disabled gamemode.").setEphemeral(true).queue();
            return;
        }
        if (!plugin.isDatabaseReady()) {
            event.reply("Player data is still loading. Please try again shortly.")
                    .setEphemeral(true).queue();
            return;
        }
        event.deferReply().queue();
        plugin.database().leaderboard(mode).whenComplete((entries, error) -> {
            if (error != null) {
                plugin.reportDatabaseError("load Discord leaderboard", error);
                event.getHook().sendMessage("Could not load the leaderboard.").queue(
                        ignored -> { },
                        sendError -> plugin.getLogger().severe(
                                "Could not reply to Discord leaderboard command: " + sendError.getMessage()));
                return;
            }
            event.getHook().sendMessageEmbeds(leaderboardEmbeds(mode, entries)).queue(
                    ignored -> { },
                    sendError -> plugin.getLogger().severe(
                            "Could not reply to Discord leaderboard command: " + sendError.getMessage()));
        });
    }

    private List<MessageEmbed> leaderboardEmbeds(Gamemode mode, List<LeaderboardEntry> entries) {
        if (entries.isEmpty()) {
            return List.of(new EmbedBuilder()
                    .setTitle("🏆 KZTIERTEST LEADERBOARD")
                    .setDescription("Gamemode: **" + mode.displayName() + "**\nNo saved player results yet.")
                    .setColor(new Color(32, 227, 178))
                    .build());
        }
        List<MessageEmbed> embeds = new java.util.ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            LeaderboardEntry entry = entries.get(index);
            String place = switch (index) {
                case 0 -> "🥇";
                case 1 -> "🥈";
                case 2 -> "🥉";
                default -> "#" + (index + 1);
            };
            embeds.add(new EmbedBuilder()
                    .setTitle(place + " #" + (index + 1) + " " + entry.username())
                    .setDescription("Gamemode: **" + mode.displayName() + "**\n"
                            + "Tier: **" + entry.tier().name() + "**\n"
                            + "Points: **" + entry.points() + "**")
                    .setThumbnail("https://mc-heads.net/avatar/" + entry.playerId() + "/128")
                    .setColor(Color.decode(plugin.messages().tierColor(entry.tier())))
                    .build());
        }
        return List.copyOf(embeds);
    }
}
