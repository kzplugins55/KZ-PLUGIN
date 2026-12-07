# KAIZEN STUDIO
### Free Minecraft Plugin Development

Welcome to KAIZEN STUDIO!

KAIZEN STUDIO is a Minecraft plugin development project focused on providing free, reliable, optimized, and useful plugins for Minecraft server owners and communities.

Our goal is to make quality Minecraft server tools accessible to everyone without requiring payment or subscriptions.

---

## About Us

KAIZEN STUDIO develops Minecraft plugins designed to improve server performance, security, administration, gameplay, and overall server management.

We focus on creating plugins that are easy to use, configurable, efficient, and compatible with modern Minecraft server versions.

All plugins published under KAIZEN STUDIO are intended to be free to download and use.

---

## Our Mission

Our mission is to provide free Minecraft plugins with useful features, clean designs, reliable functionality, and optimized performance.

We believe every server owner should have access to useful tools regardless of their budget.

We aim to continuously improve our projects through updates, bug fixes, feature improvements, and community feedback.

---

## Our Development Goals

- Create free Minecraft plugins.
- Improve server performance and stability.
- Develop reliable security features.
- Provide useful server management tools.
- Create customizable configurations.
- Maintain clean and organized source code.
- Fix reported bugs and compatibility issues.
- Improve plugin functionality through updates.
- Support modern Minecraft server versions.
- Make plugin installation simple and convenient.

---

## Supported Platforms

Our development primarily focuses on:

- Paper
- Minecraft Java Edition
- Minecraft 1.21.x
- Java 21

Compatibility may vary depending on the individual plugin.

Please check each project's documentation before installation.

---

## Technologies

We use modern development technologies and tools:

- Java
- Maven
- Paper API
- GitHub
- GitHub Actions
- YAML Configuration

---

## Plugin Development Standards

We aim to maintain the following standards across our projects:

### Performance
Plugins should avoid unnecessary resource consumption, excessive background tasks, and inefficient server operations.

### Security
Plugins should implement appropriate validation, permission checks, and secure handling of player data.

### Configuration
Configurations should be organized, understandable, and customizable.

### Compatibility
We aim to support modern Minecraft versions and maintain compatibility with supported server platforms.

### Reliability
We continuously work to identify bugs, improve stability, and provide reliable functionality.

### User Experience
Commands, messages, permissions, and configuration files should be understandable and easy to manage.

---

## Free Plugin Policy

All plugins officially published as free projects by KAIZEN STUDIO are available without a purchase requirement.

- No payment required.
- No subscription required.
- No mandatory paid license.
- Free downloads.
- Free updates when released.
- Free access to publicly available source code.

Individual project licenses and terms must still be respected.

---

## Installation

1. Download the plugin `.jar` file.
2. Stop your Minecraft server.
3. Place the downloaded file inside your server's `plugins` folder.
4. Start your server.
5. Open the generated configuration files.
6. Customize the settings according to your needs.
7. Restart or reload the plugin when required.

Always create a backup before updating plugins or changing server configurations.

---

## Building From Source

Our projects use Maven for building.

Requirements:

- Java Development Kit 21
- Apache Maven
- Git

Build command:

```bash
mvn clean package
```

The shaded plugin is created at `target/KZTiertest.jar`.

## KZTiertest 1.1.2

KZTiertest is a Paper 1.21.11 plugin built for Java 21. It tracks independent points, current tiers, and peak tiers for Sword, Axe, Crystal, UHC, SMP, Pot, NethOP, and Mace. Results, player profiles, tier transitions, and top-10 leaderboards are stored in SQLite.

The optimized jar bundles SQLite natives for Linux x86_64/ARM64, Linux musl x86_64, Windows x86_64, and macOS x86_64/ARM64.

### Installation and Discord setup

1. Build the project with `mvn clean package` and install `target/KZTiertest.jar` in the Paper server's `plugins` directory.
2. Start the server once to create `plugins/KZTiertest/config.yml` and `plugins/KZTiertest/discord.yml`.
3. Give trusted in-game testers the `kztier.tester` permission.
4. To enable Discord, create a bot, invite it with the `bot` and `applications.commands` scopes, and configure its token, server ID, and one notification channel ID in `discord.yml`. The bot needs permission to view/send messages and embed links in that channel. Keep the token private.
5. Restart the server. Discord command names are lowercase as required by Discord: use `/kztiertest start time` (or the legacy `/kztierstest start time`), `/kztiertest stop`, and `/leaderboard gamemode`. Only members with Discord's built-in Administrator permission can start or stop testing.

In-game tester assignment is controlled by the `testing.tester-permission` setting in `config.yml`. Discord start and stop access uses Discord's built-in Administrator permission; leaderboard access is public. Promotion and demotion notifications use the configured notification channel.

### In-game commands

- `/kzt help` — show the formatted command guide.
- `/kzt request <gamemode>` — add a request while testing is open. An available tester is assigned automatically and must approve it.
- `/kzt approve <player>` — assigned tester approves a queued request.
- `/kzt result <player> <win|loss|stopped>` — assigned tester records the result. A loss subtracts exactly 10 points (the balance can become negative); stopping gives no points.
- `/kzt queue` — display queued requests.
- `/kzt profile [player]` — show overall and per-gamemode stats, recent tier changes, and test history.
- `/kzt leaderboard [gamemode]` — show a top 10 leaderboard; omit gamemode for the overall board.
- `/kzt status` — show testing state and remaining time.
- `/kzt start <duration>` and `/kzt stop` — in-game controls for `kztier.admin` (default: operators).
- `/kzt start [duration]` — duration is optional and defaults to `testing.default-duration` (`2h`).
- `/kzt test <player> [gamemode]` — queue an online player's test as an administrator.
- `/kzt set <player> <tier> [gamemode]` — manually set a saved tier without changing points. Omitting gamemode applies the tier across all modes; subsequent test results return the tier to the points-derived value.
- `/kzt points <player>` — show points by gamemode (admin).
- `/kzt gui` — open the interactive profile and gamemode menu.
- `/kzt reload` — reload and validate `config.yml` (admin).

`/kzt` is also available as `/kztiertest` and `/kztierstest`. Duration accepts combinations such as `2h`, `30m`, or `1d2h`. Stopping or expiring a session cancels active tests as stopped and awards no points.

Tier changes display a spinning title animation with configurable frame speed, duration, particles, and sound. Promotion, demotion, and manual tier changes have separate settings in `config.yml`; duration and frame speed are measured in server ticks (20 ticks per second). Sounds are played directly to the online affected player after the database confirms a tier change. The profile, gamemode, and mode-action menus are customizable under `gui` in `config.yml`, including titles, sizes, item positions, materials, names, lore, and click sound. Use `/kzt reload` to validate and reload these settings. The official `&#F1214E&lᴋᴢᴛɪᴇʀᴛᴇѕᴛ` prefix is enforced on startup and configuration reload, and its bold formatting does not carry into normal messages. Tier HEX colors are also used in GUI items, chat output, PlaceholderAPI tier values, and Discord embed accents. In-game animation, sound, and click behavior still require verification on a live Paper 1.21.11 server.

### PlaceholderAPI

PlaceholderAPI is optional. When installed, KZTiertest registers `%kztier_tier%`, `%kztier_points%`, `%kztier_gamemode%`, `%kztier_highest_tier%`, `%kztier_rank%`, `%kztier_wins%`, `%kztier_losses%`, and `%kztier_tests%`. Set `placeholders.default-gamemode` in `config.yml` to choose the mode for the tier/points/mode values; append a mode (for example `%kztier_points_crystal%`) for per-mode values. Win/loss/test placeholders total all modes unless a mode suffix is supplied.
