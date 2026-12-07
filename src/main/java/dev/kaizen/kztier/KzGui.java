package dev.kaizen.kztier;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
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
import java.util.List;
import java.util.Map;

public final class KzGui implements Listener {
    private final KZTiertestPlugin plugin;

    public KzGui(KZTiertestPlugin plugin) {
        this.plugin = plugin;
    }

    public void open(Player player) {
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
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
        int slot = event.getRawSlot();
        if (holder.mode == null) {
            if (slot == 4) {
                player.performCommand("kzt profile");
            } else if (slot >= 19 && slot <= 26) {
                Gamemode mode = Gamemode.values()[slot - 19];
                if (enabled(mode)) {
                    openMode(player, mode);
                } else {
                    plugin.messages().send(player, "invalid-gamemode",
                            Map.of("modes", plugin.enabledGamemodes()));
                }
            } else if (slot == 45) {
                player.performCommand("kzt leaderboard");
            } else if (slot == 49) {
                plugin.messages().sendPrefixed(player, "<#00BFFF>Testing: <#B56BFF>"
                        + (plugin.testManager().isOpen()
                        ? "OPEN (" + plugin.testManager().formatRemaining() + ")"
                        : "CLOSED") + "</#B56BFF>");
            } else if (slot == 53) {
                player.closeInventory();
            }
        } else if (slot == 11) {
            if (enabled(holder.mode)) {
                plugin.testManager().request(player, holder.mode);
            } else {
                plugin.messages().send(player, "invalid-gamemode",
                        Map.of("modes", plugin.enabledGamemodes()));
            }
            player.closeInventory();
        } else if (slot == 15) {
            player.performCommand("kzt leaderboard " + holder.mode.displayName());
        } else if (slot == 22) {
            open(player);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    private void openHome(Player player, PlayerProfile profile) {
        MenuHolder holder = new MenuHolder(null);
        Inventory inventory = Bukkit.createInventory(holder, 54,
                plugin.messages().component(plugin.messages().prefix() + "<bold>Profile</bold>"));
        holder.inventory = inventory;
        if (profile != null) {
            int wins = profile.gamemodes().values().stream().mapToInt(PlayerStats::wins).sum();
            int losses = profile.gamemodes().values().stream().mapToInt(PlayerStats::losses).sum();
            int tests = profile.gamemodes().values().stream().mapToInt(PlayerStats::tests).sum();
            inventory.setItem(4, playerHead(player, "<#FF4D6D><bold>" + profile.username() + "</bold>",
                    List.of("<#00BFFF>Current tier: " + plugin.messages().tier(profile.highestCurrentTier()),
                            "<#00BFFF>Highest tier: " + plugin.messages().tier(profile.gamemodes().values().stream()
                                    .map(PlayerStats::highestTier).max(Enum::compareTo).orElse(Tier.UNRANKED)),
                            "<#00BFFF>Total points: <#B56BFF>" + profile.totalPoints(),
                            "<#00BFFF>Overall rank: <#B56BFF>#" + profile.rank(),
                            "<#00BFFF>Wins / losses / tests: <#B56BFF>" + wins + " / " + losses + " / " + tests)));
        } else {
            inventory.setItem(4, playerHead(player, "<#FF4D6D><bold>Player Profile</bold>",
                    List.of("<#FFB300>Your saved profile will appear after your first test.")));
        }
        for (Gamemode mode : Gamemode.values()) {
            PlayerStats stats = profile == null ? new PlayerStats(0, Tier.UNRANKED, Tier.UNRANKED, 0, 0, 0)
                    : profile.gamemodes().get(mode);
            boolean enabled = enabled(mode);
            inventory.setItem(19 + mode.ordinal(), item(enabled ? material(mode) : Material.GRAY_DYE,
                    "<#B56BFF><bold>" + mode.displayName() + "</bold>",
                    List.of("<#00BFFF>Tier: " + plugin.messages().tier(stats.tier()),
                            "<#00BFFF>Points: <#FF4D6D>" + stats.points(),
                            "<#00BFFF>Tests: <#FF4D6D>" + stats.tests(),
                            enabled ? "<#FFB300>Click for mode details" : "<#FF334F>Mode disabled")));
        }
        inventory.setItem(45, item(Material.GOLD_INGOT, "<#FFB300><bold>Leaderboard</bold>",
                List.of("<#00BFFF>View the overall top 10.")));
        inventory.setItem(49, item(Material.CLOCK, "<#00BFFF><bold>Testing Status</bold>",
                List.of("<#00BFFF>Click to see current testing status.")));
        inventory.setItem(53, item(Material.BARRIER, "<#FF334F><bold>Close</bold>",
                List.of("<#FFB300>Close this menu.")));
        player.openInventory(inventory);
    }

    private void openMode(Player player, Gamemode mode) {
        MenuHolder holder = new MenuHolder(mode);
        Inventory inventory = Bukkit.createInventory(holder, 27,
                plugin.messages().component(plugin.messages().prefix()
                        + "<bold>" + mode.displayName() + "</bold>"));
        holder.inventory = inventory;
        inventory.setItem(13, item(material(mode), "<#B56BFF><bold>" + mode.displayName() + "</bold>",
                List.of("<#00BFFF>Tier and points are tracked independently.",
                        "<#FFB300>Choose an action below.")));
        inventory.setItem(11, item(Material.IRON_SWORD, "<#00FFB5><bold>Request Test</bold>",
                List.of("<#00BFFF>Join the tester queue for " + mode.displayName() + ".")));
        inventory.setItem(15, item(Material.GOLD_INGOT, "<#FFB300><bold>Leaderboard</bold>",
                List.of("<#00BFFF>View the top 10 for this mode.")));
        inventory.setItem(22, item(Material.ARROW, "<#00BFFF><bold>Back</bold>",
                List.of("<#FFB300>Return to your profile.")));
        player.openInventory(inventory);
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(plugin.messages().component(name));
        List<Component> lines = new ArrayList<>(lore.size());
        for (String line : lore) {
            lines.add(plugin.messages().component(line));
        }
        meta.lore(lines);
        stack.setItemMeta(meta);
        return stack;
    }

    private ItemStack playerHead(Player player, String name, List<String> lore) {
        ItemStack head = item(Material.PLAYER_HEAD, name, lore);
        ItemMeta meta = head.getItemMeta();
        if (meta instanceof SkullMeta skullMeta) {
            skullMeta.setOwningPlayer(player);
            head.setItemMeta(skullMeta);
        }
        return head;
    }

    private Material material(Gamemode mode) {
        return switch (mode) {
            case SWORD -> Material.IRON_SWORD;
            case AXE -> Material.IRON_AXE;
            case CRYSTAL -> Material.END_CRYSTAL;
            case UHC -> Material.GOLDEN_APPLE;
            case SMP -> Material.GRASS_BLOCK;
            case POT -> Material.SPLASH_POTION;
            case NETHOP -> Material.NETHERITE_INGOT;
            case MACE -> Material.MACE;
        };
    }

    private boolean enabled(Gamemode mode) {
        return plugin.config().getBoolean("gamemodes." + mode.displayName() + ".enabled", true);
    }

    private static final class MenuHolder implements InventoryHolder {
        private final Gamemode mode;
        private Inventory inventory;

        private MenuHolder(Gamemode mode) {
            this.mode = mode;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
