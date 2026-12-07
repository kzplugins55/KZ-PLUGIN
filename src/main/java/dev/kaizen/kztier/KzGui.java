package dev.kaizen.kztier;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class KzGui implements Listener {
    private final KZTiertestPlugin plugin;

    public KzGui(KZTiertestPlugin plugin) {
        this.plugin = plugin;
    }

    public void open(Player player) {
        if (!plugin.config().getBoolean("gui.enabled", true)) {
            plugin.messages().sendPrefixed(player, "<#FF334F>The GUI is disabled.");
            return;
        }
        if (!plugin.isDatabaseReady()) {
            plugin.messages().send(player, "database-loading");
            return;
        }
        plugin.database().profile(player.getUniqueId()).whenComplete((profile, error) -> plugin.runOnMain(() -> {
            if (error != null) {
                plugin.reportDatabaseError("load GUI profile", error);
                plugin.messages().send(player, "profile-error");
            } else if (profile == null) {
                plugin.messages().send(player, "no-data");
                openHome(player, null);
            } else {
                openHome(player, profile);
            }
        }));
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof MenuHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() == null
                || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        ClickAction click = holder.actions.get(event.getRawSlot());
        if (click == null) {
            return;
        }
        plugin.playConfiguredSound(player, "gui.click-sound");
        switch (click.action()) {
            case PROFILE -> player.performCommand("kzt profile");
            case LEADERBOARD -> player.performCommand("kzt leaderboard");
            case GAMEMODES -> openGamemodes(player, holder.profile);
            case TESTING -> plugin.messages().sendPrefixed(player, "<#00BFFF>Testing: <#B56BFF>"
                    + (plugin.testManager().isOpen()
                    ? "OPEN (" + plugin.testManager().formatRemaining() + ")"
                    : "CLOSED") + "</#B56BFF>");
            case CLOSE -> player.closeInventory();
            case MODE_SELECT -> {
                Gamemode mode = click.gamemode();
                if (enabled(mode)) {
                    openMode(player, mode, holder.profile);
                } else {
                    sendDisabledMode(player);
                }
            }
            case MODE_REQUEST -> {
                if (enabled(click.gamemode())) {
                    plugin.testManager().request(player, click.gamemode());
                } else {
                    sendDisabledMode(player);
                }
                player.closeInventory();
            }
            case MODE_LEADERBOARD -> player.performCommand(
                    "kzt leaderboard " + click.gamemode().displayName());
            case BACK_TO_MAIN -> openHome(player, holder.profile);
            case BACK_TO_GAMEMODES -> openGamemodes(player, holder.profile);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    private void openHome(Player player, PlayerProfile profile) {
        MenuHolder holder = new MenuHolder(profile);
        Inventory inventory = createInventory(holder, "gui.main", Map.of());
        Map<String, String> values = playerValues(player, profile);
        addButton(inventory, holder, "gui.main.profile", values, Action.PROFILE, null, player);
        addButton(inventory, holder, "gui.main.leaderboard", values, Action.LEADERBOARD, null, player);
        addButton(inventory, holder, "gui.main.gamemodes", values, Action.GAMEMODES, null, player);
        addButton(inventory, holder, "gui.main.testing", values, Action.TESTING, null, player);
        addButton(inventory, holder, "gui.main.close", values, Action.CLOSE, null, player);
        player.openInventory(inventory);
    }

    private void openGamemodes(Player player, PlayerProfile profile) {
        MenuHolder holder = new MenuHolder(profile);
        Inventory inventory = createInventory(holder, "gui.gamemodes", Map.of());
        for (Gamemode mode : Gamemode.values()) {
            Map<String, String> values = modeValues(player, profile, mode);
            String path = "gui.gamemodes.items." + mode.displayName();
            if (!plugin.config().getBoolean(path + ".enabled", true)) {
                continue;
            }
            ItemStack item = configuredItem(path, values, player);
            if (!enabled(mode)) {
                item.setType(Material.GRAY_DYE);
            }
            inventory.setItem(plugin.config().getInt(path + ".slot"), item);
            holder.actions.put(plugin.config().getInt(path + ".slot"),
                    new ClickAction(Action.MODE_SELECT, mode));
        }
        addButton(inventory, holder, "gui.gamemodes.back", playerValues(player, profile),
                Action.BACK_TO_MAIN, null, player);
        player.openInventory(inventory);
    }

    private void openMode(Player player, Gamemode mode, PlayerProfile profile) {
        Map<String, String> values = modeValues(player, profile, mode);
        MenuHolder holder = new MenuHolder(profile);
        Inventory inventory = createInventory(holder, "gui.mode", values);
        String iconPath = "gui.mode.icon";
        ItemStack icon = configuredItem(iconPath, values, player);
        inventory.setItem(plugin.config().getInt(iconPath + ".slot"), icon);
        addButton(inventory, holder, "gui.mode.request", values, Action.MODE_REQUEST, mode, player);
        addButton(inventory, holder, "gui.mode.leaderboard", values, Action.MODE_LEADERBOARD, mode, player);
        addButton(inventory, holder, "gui.mode.back", values, Action.BACK_TO_GAMEMODES, null, player);
        player.openInventory(inventory);
    }

    private Inventory createInventory(MenuHolder holder, String path, Map<String, String> values) {
        int size = plugin.config().getInt(path + ".size");
        String title = replace(plugin.config().getString(path + ".title", ""), values);
        Inventory inventory = Bukkit.createInventory(holder, size, plugin.messages().component(title));
        holder.inventory = inventory;
        return inventory;
    }

    private void addButton(Inventory inventory, MenuHolder holder, String path, Map<String, String> values,
                           Action action, Gamemode mode, Player player) {
        ConfigurationSection section = plugin.config().getConfigurationSection(path);
        if (section == null || !section.getBoolean("enabled", true)) {
            return;
        }
        int slot = section.getInt("slot");
        inventory.setItem(slot, configuredItem(path, values, player));
        holder.actions.put(slot, new ClickAction(action, mode));
    }

    private ItemStack configuredItem(String path, Map<String, String> values, Player player) {
        String materialName = plugin.config().getString(path + ".material", "STONE");
        Material material = Material.matchMaterial(materialName);
        if (material == null) {
            throw new IllegalStateException("Invalid GUI material at " + path + ".material: " + materialName);
        }
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        String name = replace(plugin.config().getString(path + ".name", ""), values);
        meta.displayName(plugin.messages().component(name));
        List<String> lore = plugin.config().getStringList(path + ".lore");
        if (!lore.isEmpty()) {
            List<Component> lines = new ArrayList<>(lore.size());
            for (String line : lore) {
                lines.add(plugin.messages().component(replace(line, values)));
            }
            meta.lore(lines);
        }
        if (meta instanceof SkullMeta skullMeta && material == Material.PLAYER_HEAD) {
            skullMeta.setOwningPlayer(player);
        }
        item.setItemMeta(meta);
        return item;
    }

    private Map<String, String> playerValues(Player player, PlayerProfile profile) {
        int wins = profile == null ? 0
                : profile.gamemodes().values().stream().mapToInt(PlayerStats::wins).sum();
        int losses = profile == null ? 0
                : profile.gamemodes().values().stream().mapToInt(PlayerStats::losses).sum();
        int tests = profile == null ? 0
                : profile.gamemodes().values().stream().mapToInt(PlayerStats::tests).sum();
        return Map.of(
                "player", profile == null ? player.getName() : profile.username(),
                "points", Integer.toString(profile == null ? 0 : profile.totalPoints()),
                "tier", plugin.messages().tier(profile == null
                        ? Tier.UNRANKED : profile.highestCurrentTier()),
                "rank", Integer.toString(profile == null ? 0 : profile.rank()),
                "wins", Integer.toString(wins),
                "losses", Integer.toString(losses),
                "tests", Integer.toString(tests)
        );
    }

    private Map<String, String> modeValues(Player player, PlayerProfile profile, Gamemode mode) {
        PlayerStats stats = profile == null ? new PlayerStats(0, Tier.UNRANKED, Tier.UNRANKED, 0, 0, 0)
                : profile.gamemodes().get(mode);
        Map<String, String> values = new HashMap<>(playerValues(player, profile));
        values.put("gamemode", mode.displayName());
        values.put("points", Integer.toString(stats.points()));
        values.put("tier", plugin.messages().tier(stats.tier()));
        return values;
    }

    private String replace(String text, Map<String, String> values) {
        String result = text;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            result = result.replace("%" + entry.getKey() + "%", entry.getValue());
        }
        return result;
    }

    private boolean enabled(Gamemode mode) {
        return plugin.config().getBoolean("gamemodes." + mode.displayName() + ".enabled", true);
    }

    private void sendDisabledMode(Player player) {
        plugin.messages().send(player, "invalid-gamemode",
                Map.of("modes", plugin.enabledGamemodes()));
    }

    private enum Action {
        PROFILE,
        LEADERBOARD,
        GAMEMODES,
        TESTING,
        CLOSE,
        MODE_SELECT,
        MODE_REQUEST,
        MODE_LEADERBOARD,
        BACK_TO_MAIN,
        BACK_TO_GAMEMODES
    }

    private record ClickAction(Action action, Gamemode gamemode) {
    }

    private static final class MenuHolder implements InventoryHolder {
        private final PlayerProfile profile;
        private final Map<Integer, ClickAction> actions = new HashMap<>();
        private Inventory inventory;

        private MenuHolder(PlayerProfile profile) {
            this.profile = profile;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
