package me.ffa;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class FFAPlugin extends JavaPlugin implements Listener {

    private static final int MENU_SIZE = 27;
    private static final int GRASS_SLOT = 13; // middle of the 3x9 GUI

    /** Players currently fighting in the arena. */
    private final Set<UUID> inFFA = new HashSet<>();
    /** Where each player last died in the arena (for /back). */
    private final Map<UUID, Location> deathLocations = new HashMap<>();
    /** Player's real inventory, saved when they join FFA. */
    private final Map<UUID, ItemStack[][]> savedInventories = new HashMap<>();

    /** Holder so we can recognise our own GUI safely. */
    private static class MenuHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("FFA enabled.");
    }

    @Override
    public void onDisable() {
        // give everyone their stuff back if the server stops mid-fight
        for (UUID id : new HashSet<>(inFFA)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) restoreInventory(p);
        }
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Players only.");
            return true;
        }
        Player p = (Player) sender;

        if (cmd.getName().equalsIgnoreCase("back")) {
            handleBack(p);
            return true;
        }

        // /ffa ...
        if (args.length == 0) {
            openMenu(p);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "setspawn":
                if (!p.hasPermission("ffa.admin")) { noPerm(p); return true; }
                getConfig().set("arena", p.getLocation());
                saveConfig();
                p.sendMessage(ChatColor.GREEN + "FFA arena spawn set to your location.");
                break;
            case "setlobby":
                if (!p.hasPermission("ffa.admin")) { noPerm(p); return true; }
                getConfig().set("lobby", p.getLocation());
                saveConfig();
                p.sendMessage(ChatColor.GREEN + "FFA lobby (respawn / leave point) set.");
                break;
            case "leave":
                if (!inFFA.contains(p.getUniqueId())) {
                    p.sendMessage(ChatColor.RED + "You're not in FFA.");
                    return true;
                }
                leaveFFA(p);
                p.sendMessage(ChatColor.YELLOW + "You left FFA.");
                break;
            case "kit":
                if (!p.hasPermission("ffa.admin")) { noPerm(p); return true; }
                if (args.length >= 2 && args[1].equalsIgnoreCase("create")) {
                    saveKit(p);
                    p.sendMessage(ChatColor.GREEN + "FFA kit saved from what you're wearing/holding!");
                } else if (args.length >= 2 && args[1].equalsIgnoreCase("reset")) {
                    getConfig().set("kit", null);
                    saveConfig();
                    p.sendMessage(ChatColor.YELLOW + "FFA kit reset to the default CPVP kit.");
                } else {
                    p.sendMessage(ChatColor.RED + "Usage: /ffa kit create | /ffa kit reset");
                }
                break;
            default:
                p.sendMessage(ChatColor.RED + "Usage: /ffa, /ffa leave, /ffa setspawn, /ffa setlobby, /ffa kit create|reset");
        }
        return true;
    }

    private void noPerm(Player p) {
        p.sendMessage(ChatColor.RED + "You don't have permission.");
    }

    // ------------------------------------------------------------------ GUI

    private void openMenu(Player p) {
        Inventory inv = Bukkit.createInventory(new MenuHolder(), MENU_SIZE, "FFA | Menu");

        ItemStack grass = new ItemStack(Material.GRASS_BLOCK);
        ItemMeta meta = grass.getItemMeta();
        meta.setDisplayName(ChatColor.GREEN + "" + ChatColor.BOLD + "FFA Arena");
        meta.setLore(Arrays.asList(
                ChatColor.GRAY + "Click to join the arena!",
                ChatColor.GRAY + "Kit: " + ChatColor.WHITE + "CPVP"));
        grass.setItemMeta(meta);

        inv.setItem(GRASS_SLOT, grass);
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof MenuHolder)) return;
        e.setCancelled(true); // can't take/move anything in the menu

        if (e.getClickedInventory() == null
                || !(e.getClickedInventory().getHolder() instanceof MenuHolder)) return;
        if (e.getSlot() != GRASS_SLOT) return;

        Player p = (Player) e.getWhoClicked();
        p.closeInventory();
        joinFFA(p);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof MenuHolder) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ join / leave

    private Location arena() {
        return getConfig().getLocation("arena");
    }

    private Location lobby() {
        return getConfig().getLocation("lobby");
    }

    private void joinFFA(Player p) {
        Location arena = arena();
        if (arena == null) {
            p.sendMessage(ChatColor.RED + "The arena isn't set up yet. An admin must use /ffa setspawn.");
            return;
        }
        if (!inFFA.contains(p.getUniqueId())) {
            saveInventory(p);
            inFFA.add(p.getUniqueId());
        }
        giveKit(p);
        p.teleport(arena);
        p.sendMessage(ChatColor.GREEN + "You joined the FFA arena. Good luck!");
    }

    private void leaveFFA(Player p) {
        inFFA.remove(p.getUniqueId());
        restoreInventory(p);
        Location l = lobby();
        if (l != null) p.teleport(l);
        else p.teleport(p.getWorld().getSpawnLocation());
    }

    // ------------------------------------------------------------------ /back

    private void handleBack(Player p) {
        if (inFFA.contains(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "You're already in the arena.");
            return;
        }
        Location loc = deathLocations.remove(p.getUniqueId());
        if (loc == null) {
            p.sendMessage(ChatColor.RED + "You have no death location to go back to.");
            return;
        }
        saveInventory(p);
        inFFA.add(p.getUniqueId());
        giveKit(p);
        p.teleport(loc);
        p.sendMessage(ChatColor.GREEN + "Teleported back to where you died.");
    }

    // ------------------------------------------------------------------ death / kill

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        if (!inFFA.contains(victim.getUniqueId())) return;

        // no item / xp drops in the arena
        e.getDrops().clear();
        e.setDroppedExp(0);

        deathLocations.put(victim.getUniqueId(), victim.getLocation().clone());
        inFFA.remove(victim.getUniqueId());

        Player killer = victim.getKiller();
        if (killer != null && !killer.equals(victim) && inFFA.contains(killer.getUniqueId())) {
            giveKit(killer); // kit "reloaded" / fully reclaimed
            killer.sendMessage(ChatColor.GOLD + "Kill! " + ChatColor.GRAY
                    + "Your kit has been refilled.");
        }

        victim.sendMessage(ChatColor.YELLOW + "You died! Type " + ChatColor.WHITE + "/back"
                + ChatColor.YELLOW + " to return to where you died.");
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (!savedInventories.containsKey(p.getUniqueId())) return;

        Location l = lobby();
        if (l != null) e.setRespawnLocation(l);

        // give back their real inventory right after respawn
        Bukkit.getScheduler().runTask(this, () -> restoreInventory(p));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (inFFA.remove(p.getUniqueId())) {
            restoreInventory(p);
        }
    }

    // ------------------------------------------------------------------ inventory saving

    private void saveInventory(Player p) {
        savedInventories.put(p.getUniqueId(), new ItemStack[][]{
                p.getInventory().getStorageContents().clone(),
                p.getInventory().getArmorContents().clone(),
                p.getInventory().getExtraContents().clone()
        });
    }

    private void restoreInventory(Player p) {
        ItemStack[][] saved = savedInventories.remove(p.getUniqueId());
        if (saved == null) return;
        p.getInventory().clear();
        p.getInventory().setStorageContents(saved[0]);
        p.getInventory().setArmorContents(saved[1]);
        p.getInventory().setExtraContents(saved[2]);
        p.updateInventory();
    }

    // ------------------------------------------------------------------ CPVP kit

    private ItemStack item(Material m, int amount) {
        return new ItemStack(m, amount);
    }

    private ItemStack ench(ItemStack it, Object... pairs) {
        ItemMeta meta = it.getItemMeta();
        for (int i = 0; i < pairs.length; i += 2) {
            Enchantment en = Enchantment.getByKey(NamespacedKey.minecraft((String) pairs[i]));
            if (en != null) meta.addEnchant(en, (Integer) pairs[i + 1], true);
        }
        it.setItemMeta(meta);
        return it;
    }

    // ------------------------------------------------------------------ custom kit (/ffa kit create)

    private void saveKit(Player p) {
        getConfig().set("kit.storage", Arrays.asList(p.getInventory().getStorageContents()));
        getConfig().set("kit.armor", Arrays.asList(p.getInventory().getArmorContents()));
        getConfig().set("kit.extra", Arrays.asList(p.getInventory().getExtraContents()));
        saveConfig();
    }

    private ItemStack[] loadItems(String path, int size) {
        ItemStack[] arr = new ItemStack[size];
        List<?> list = getConfig().getList(path);
        if (list != null) {
            for (int i = 0; i < Math.min(size, list.size()); i++) {
                Object o = list.get(i);
                if (o instanceof ItemStack) arr[i] = (ItemStack) o;
            }
        }
        return arr;
    }

    private void resetState(Player p) {
        for (PotionEffect eff : p.getActivePotionEffects()) p.removePotionEffect(eff.getType());
        p.setHealth(20.0);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.updateInventory();
    }

    /** Gives the custom kit if one was saved with /ffa kit create, otherwise the default CPVP kit. */
    private void giveKit(Player p) {
        if (!getConfig().contains("kit.storage")) {
            giveDefaultKit(p);
            return;
        }
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.getInventory().setStorageContents(loadItems("kit.storage", 36));
        p.getInventory().setArmorContents(loadItems("kit.armor", 4));
        p.getInventory().setExtraContents(loadItems("kit.extra", 1));
        resetState(p);
    }

    /** Built-in default CPVP kit. */
    private void giveDefaultKit(Player p) {
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);

        // ---- armor (diamond) ----
        p.getInventory().setHelmet(ench(item(Material.DIAMOND_HELMET, 1),
                "protection", 4, "unbreaking", 3, "mending", 1));
        p.getInventory().setChestplate(ench(item(Material.DIAMOND_CHESTPLATE, 1),
                "protection", 4, "unbreaking", 3, "mending", 1));
        p.getInventory().setLeggings(ench(item(Material.DIAMOND_LEGGINGS, 1),
                "protection", 4, "unbreaking", 3, "mending", 1));
        p.getInventory().setBoots(ench(item(Material.DIAMOND_BOOTS, 1),
                "protection", 4, "unbreaking", 3, "mending", 1, "feather_falling", 4));

        // ---- hotbar ----
        p.getInventory().setItem(0, ench(item(Material.DIAMOND_SWORD, 1),
                "sharpness", 5, "unbreaking", 3, "mending", 1, "fire_aspect", 2));
        p.getInventory().setItem(1, item(Material.OBSIDIAN, 64));
        p.getInventory().setItem(2, item(Material.END_CRYSTAL, 64));
        p.getInventory().setItem(3, item(Material.OBSIDIAN, 64));
        p.getInventory().setItem(4, item(Material.COBWEB, 64));
        p.getInventory().setItem(5, item(Material.ENDER_PEARL, 16));
        p.getInventory().setItem(6, item(Material.GOLDEN_APPLE, 64));
        p.getInventory().setItem(7, ench(item(Material.DIAMOND_PICKAXE, 1),
                "efficiency", 5, "unbreaking", 3, "mending", 1));
        p.getInventory().setItem(8, item(Material.EXPERIENCE_BOTTLE, 64));

        // ---- inventory (right side) ----
        p.getInventory().setItem(15, item(Material.OBSIDIAN, 64));
        p.getInventory().setItem(16, item(Material.OBSIDIAN, 64));
        p.getInventory().setItem(17, item(Material.ENDER_PEARL, 16));

        p.getInventory().setItem(24, item(Material.COBWEB, 64));
        p.getInventory().setItem(25, item(Material.END_CRYSTAL, 64));
        p.getInventory().setItem(26, item(Material.ENDER_PEARL, 16));

        p.getInventory().setItem(33, item(Material.EXPERIENCE_BOTTLE, 64));
        p.getInventory().setItem(34, item(Material.EXPERIENCE_BOTTLE, 64));
        p.getInventory().setItem(35, item(Material.ENDER_PEARL, 9));

        // ---- reset state ----
        for (PotionEffect eff : p.getActivePotionEffects()) p.removePotionEffect(eff.getType());
        p.setHealth(20.0);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.updateInventory();
    }
}
