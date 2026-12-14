package me.ffa;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

public class FFAPlugin extends JavaPlugin implements Listener {

    private static final int MENU_SIZE = 27;
    private static final String[] MODES = {"crystal", "spvp", "mace"};

    private static final Set<Material> UNSAFE = EnumSet.of(
            Material.WATER, Material.LAVA, Material.MAGMA_BLOCK, Material.CACTUS, Material.FIRE,
            Material.SOUL_FIRE, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW, Material.WITHER_ROSE, Material.BUBBLE_COLUMN);

    /** Players currently in an FFA arena -> their mode (crystal / spvp / mace). */
    private final Map<UUID, String> modes = new HashMap<>();
    /** Where / in which mode each player last died (for /back). */
    private final Map<UUID, Location> deathLocations = new HashMap<>();
    private final Map<UUID, String> deathModes = new HashMap<>();
    /** Player's real inventory, saved when they join FFA. */
    private final Map<UUID, ItemStack[][]> savedInventories = new HashMap<>();

    /** RTP biome zones. */
    private final Map<String, Zone> zones = new LinkedHashMap<>();
    /** RTP queue: zone id -> player waiting for an opponent. */
    private final Map<String, UUID> waiting = new HashMap<>();
    /** Players currently in a match countdown. */
    private final Set<UUID> matching = new HashSet<>();

    private static final class Zone {
        final String id;
        final String name;
        final Material icon;
        final int slot;
        final Set<String> biomes;

        Zone(String id, String name, Material icon, int slot, String... biomes) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.slot = slot;
            this.biomes = new HashSet<>(Arrays.asList(biomes));
        }
    }

    /** Holder so we can recognise our own GUIs safely. type = "ffa", "rtp" or "queue". */
    private static final class MenuHolder implements InventoryHolder {
        final String type;

        MenuHolder(String type) {
            this.type = type;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onEnable() {
        saveDefaultConfig();
        addZone("plains", "Plains", Material.GRASS_BLOCK, 11, "plains", "sunflower_plains");
        addZone("mushroom", "Mushroom", Material.MYCELIUM, 12, "mushroom_fields");
        addZone("desert", "Desert", Material.SAND, 13, "desert");
        addZone("snow", "Snow", Material.SNOW_BLOCK, 14, "snowy_plains", "snowy_taiga", "ice_spikes", "snowy_beach");
        addZone("badlands", "Badlands", Material.ORANGE_TERRACOTTA, 15, "badlands", "eroded_badlands", "wooded_badlands");

        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("FFA enabled.");
    }

    @Override
    public void onDisable() {
        for (UUID id : new HashSet<>(modes.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) restoreInventory(p);
        }
    }

    private void addZone(String id, String name, Material icon, int slot, String... biomes) {
        zones.put(id, new Zone(id, name, icon, slot, biomes));
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Players only.");
            return true;
        }
        Player p = (Player) sender;
        String name = cmd.getName().toLowerCase();

        switch (name) {
            case "back":
                handleBack(p);
                return true;
            case "rtp":
                if (blockedInFFA(p)) return true;
                openZoneMenu(p, false);
                return true;
            case "rtpqueue":
                if (blockedInFFA(p)) return true;
                if (args.length > 0 && args[0].equalsIgnoreCase("leave")) {
                    leaveQueue(p, true);
                    return true;
                }
                openZoneMenu(p, true);
                return true;
            default:
                return handleFFA(p, args);
        }
    }

    private boolean blockedInFFA(Player p) {
        if (modes.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "Leave FFA first (/ffa leave).");
            return true;
        }
        return false;
    }

    private boolean handleFFA(Player p, String[] args) {
        if (args.length == 0) {
            openFfaMenu(p);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "setspawn": {
                if (!p.hasPermission("ffa.admin")) { noPerm(p); return true; }
                String mode = args.length > 1 ? args[1].toLowerCase() : "";
                if (!isMode(mode)) {
                    p.sendMessage(ChatColor.RED + "Usage: /ffa setspawn <crystal|spvp|mace>");
                    return true;
                }
                getConfig().set("arenas." + mode, p.getLocation());
                saveConfig();
                p.sendMessage(ChatColor.GREEN + "Spawn for " + modeName(mode) + " set to your location.");
                break;
            }
            case "setlobby":
                if (!p.hasPermission("ffa.admin")) { noPerm(p); return true; }
                getConfig().set("lobby", p.getLocation());
                saveConfig();
                p.sendMessage(ChatColor.GREEN + "FFA lobby (respawn / leave point) set.");
                break;
            case "leave":
                if (!modes.containsKey(p.getUniqueId())) {
                    p.sendMessage(ChatColor.RED + "You're not in FFA.");
                    return true;
                }
                leaveFFA(p);
                p.sendMessage(ChatColor.YELLOW + "You left FFA.");
                break;
            case "kit": {
                if (!p.hasPermission("ffa.admin")) { noPerm(p); return true; }
                String action = args.length > 1 ? args[1].toLowerCase() : "";
                String mode = args.length > 2 ? args[2].toLowerCase() : "";
                if ((!action.equals("create") && !action.equals("reset")) || !isMode(mode)) {
                    p.sendMessage(ChatColor.RED + "Usage: /ffa kit create <crystal|spvp|mace>  |  /ffa kit reset <crystal|spvp|mace>");
                    return true;
                }
                if (action.equals("create")) {
                    saveKit(p, mode);
                    p.sendMessage(ChatColor.GREEN + modeName(mode) + " kit saved from what you're wearing/holding!");
                } else {
                    getConfig().set("kits." + mode, null);
                    if (mode.equals("crystal")) getConfig().set("kit", null);
                    saveConfig();
                    p.sendMessage(ChatColor.YELLOW + modeName(mode) + " kit reset to the default.");
                }
                break;
            }
            default:
                p.sendMessage(ChatColor.RED + "Usage: /ffa, /ffa leave, /ffa setspawn <mode>, /ffa setlobby, /ffa kit create|reset <mode>");
        }
        return true;
    }

    private void noPerm(Player p) {
        p.sendMessage(ChatColor.RED + "You don't have permission.");
    }

    private boolean isMode(String m) {
        for (String s : MODES) if (s.equals(m)) return true;
        return false;
    }

    private String modeName(String mode) {
        switch (mode) {
            case "crystal": return "Crystal PvP";
            case "spvp": return "SPvP";
            default: return "Mace PvP";
        }
    }

    // ------------------------------------------------------------------ menus

    private ItemStack named(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(lore));
        it.setItemMeta(meta);
        return it;
    }

    private int countInMode(String mode) {
        int n = 0;
        for (String m : modes.values()) if (m.equals(mode)) n++;
        return n;
    }

    private void openFfaMenu(Player p) {
        Inventory inv = Bukkit.createInventory(new MenuHolder("ffa"), MENU_SIZE, "FFA | Menu");

        Material mace = Material.matchMaterial("MACE");
        if (mace == null) mace = Material.DIAMOND_AXE;

        inv.setItem(11, named(Material.END_CRYSTAL, ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Crystal PvP",
                ChatColor.GRAY + "Click to join the arena!",
                ChatColor.GRAY + "Playing: " + ChatColor.WHITE + countInMode("crystal")));
        inv.setItem(13, named(Material.DIAMOND_SWORD, ChatColor.AQUA + "" + ChatColor.BOLD + "SPvP",
                ChatColor.GRAY + "Click to join the arena!",
                ChatColor.GRAY + "Playing: " + ChatColor.WHITE + countInMode("spvp")));
        inv.setItem(15, named(mace, ChatColor.GOLD + "" + ChatColor.BOLD + "Mace PvP",
                ChatColor.GRAY + "Click to join the arena!",
                ChatColor.GRAY + "Playing: " + ChatColor.WHITE + countInMode("mace")));
        p.openInventory(inv);
    }

    private void openZoneMenu(Player p, boolean queue) {
        String title = queue ? "RTP Queue | World Selection" : "World Selection (Solo)";
        Inventory inv = Bukkit.createInventory(new MenuHolder(queue ? "queue" : "rtp"), MENU_SIZE, title);
        for (Zone z : zones.values()) {
            if (queue) {
                int w = waitingCount(z);
                inv.setItem(z.slot, named(z.icon, ChatColor.GREEN + "" + ChatColor.BOLD + z.name.toUpperCase(),
                        ChatColor.YELLOW + "Information:",
                        ChatColor.GRAY + "Click here to queue for world: " + ChatColor.GREEN + z.name.toUpperCase(),
                        "",
                        ChatColor.GRAY + "Players waiting: " + ChatColor.GREEN + w + "/2",
                        "",
                        ChatColor.GREEN + "\u25BA CLICK to Queue"));
            } else {
                inv.setItem(z.slot, named(z.icon, ChatColor.GREEN + "" + ChatColor.BOLD + z.name.toUpperCase(),
                        ChatColor.YELLOW + "Information:",
                        ChatColor.GRAY + "Click here to teleport to: " + ChatColor.GREEN + z.name.toUpperCase(),
                        "",
                        ChatColor.GREEN + "\u25BA CLICK to Teleport"));
            }
        }
        p.openInventory(inv);
    }

    private int waitingCount(Zone z) {
        UUID id = waiting.get(z.id);
        if (id == null) return 0;
        Player w = Bukkit.getPlayer(id);
        return (w != null && w.isOnline()) ? 1 : 0;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder top = e.getView().getTopInventory().getHolder();
        if (!(top instanceof MenuHolder)) return;
        e.setCancelled(true);

        if (e.getClickedInventory() == null
                || !(e.getClickedInventory().getHolder() instanceof MenuHolder)) return;

        Player p = (Player) e.getWhoClicked();
        String type = ((MenuHolder) top).type;
        int slot = e.getSlot();

        if (type.equals("ffa")) {
            String mode = slot == 11 ? "crystal" : slot == 13 ? "spvp" : slot == 15 ? "mace" : null;
            if (mode == null) return;
            p.closeInventory();
            joinFFA(p, mode);
            return;
        }

        Zone zone = null;
        for (Zone z : zones.values()) if (z.slot == slot) zone = z;
        if (zone == null) return;
        p.closeInventory();

        if (type.equals("rtp")) startRtp(p, zone);
        else joinQueue(p, zone);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof MenuHolder) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ RTP (solo)

    private World rtpWorld() {
        World w = Bukkit.getWorld(getConfig().getString("rtp.world", "world"));
        return w != null ? w : Bukkit.getWorlds().get(0);
    }

    private void startRtp(Player p, Zone z) {
        if (matching.contains(p.getUniqueId())) return;
        leaveQueue(p, false);
        p.sendMessage(ChatColor.GRAY + "RTP \u00BB Searching for a safe " + ChatColor.GREEN + z.name
                + ChatColor.GRAY + " location...");
        findLocation(z, 8, loc -> {
            if (!p.isOnline()) return;
            if (loc == null) {
                p.sendMessage(ChatColor.RED + "Couldn't find a safe " + z.name + " spot. Try again!");
                return;
            }
            p.teleport(loc);
            p.sendMessage(ChatColor.GREEN + "RTP \u00BB Teleported to " + z.name + " ("
                    + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")");
        });
    }

    /** Picks a random spot inside the zone's biomes, loads the chunk, checks it's safe, then calls back (main thread). */
    private void findLocation(Zone zone, int tries, Consumer<Location> callback) {
        World w = rtpWorld();
        if (w == null || tries <= 0) {
            callback.accept(null);
            return;
        }

        int radius = getConfig().getInt("rtp.radius", 5000);
        int border = (int) (w.getWorldBorder().getSize() / 2) - 16;
        if (border > 0 && border < radius) radius = border;
        int samples = getConfig().getInt("rtp.biome-samples", 4000);

        ThreadLocalRandom r = ThreadLocalRandom.current();
        int fx = 0, fz = 0;
        boolean found = false;
        for (int i = 0; i < samples; i++) {
            int x = r.nextInt(-radius, radius + 1);
            int z = r.nextInt(-radius, radius + 1);
            String key = w.getBiome(x, 64, z).getKey().getKey();
            if (zone.biomes.contains(key)) {
                fx = x;
                fz = z;
                found = true;
                break;
            }
        }
        if (!found) {
            callback.accept(null);
            return;
        }

        final int cx = fx, cz = fz;
        w.getChunkAtAsync(cx >> 4, cz >> 4).thenAccept(chunk ->
                Bukkit.getScheduler().runTask(this, () -> {
                    Location loc = safeSpot(w, cx, cz);
                    if (loc == null) findLocation(zone, tries - 1, callback);
                    else callback.accept(loc);
                }));
    }

    private Location safeSpot(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (y <= w.getMinHeight()) return null;
        Block ground = w.getBlockAt(x, y, z);
        if (ground.isLiquid() || UNSAFE.contains(ground.getType())) return null;
        if (!w.getBlockAt(x, y + 1, z).isPassable() || !w.getBlockAt(x, y + 2, z).isPassable()) return null;
        if (w.getBlockAt(x, y + 1, z).isLiquid()) return null;
        return new Location(w, x + 0.5, y + 1, z + 0.5, ThreadLocalRandom.current().nextFloat() * 360f, 0f);
    }

    // ------------------------------------------------------------------ RTP queue (1v1)

    private static final String QP = ChatColor.GREEN + "RTPQUEUE " + ChatColor.GRAY + "\u00BB " + ChatColor.YELLOW;

    private String queuedZone(UUID id) {
        for (Map.Entry<String, UUID> en : waiting.entrySet()) {
            if (en.getValue().equals(id)) return en.getKey();
        }
        return null;
    }

    private void leaveQueue(Player p, boolean message) {
        String z = queuedZone(p.getUniqueId());
        if (z != null) {
            waiting.remove(z);
            if (message) p.sendMessage(QP + "You left the RTPQueue.");
        } else if (message) {
            p.sendMessage(ChatColor.RED + "You're not in the queue.");
        }
    }

    private void joinQueue(Player p, Zone z) {
        UUID id = p.getUniqueId();
        if (matching.contains(id)) {
            p.sendMessage(ChatColor.RED + "You're already being teleported!");
            return;
        }
        String current = queuedZone(id);
        if (z.id.equals(current)) {
            p.sendMessage(ChatColor.RED + "You're already in the queue for " + z.name + ".");
            return;
        }
        if (current != null) waiting.remove(current);

        UUID otherId = waiting.get(z.id);
        Player other = otherId == null ? null : Bukkit.getPlayer(otherId);
        if (other != null && other.isOnline() && !other.equals(p)) {
            waiting.remove(z.id);
            startMatch(other, p, z);
            return;
        }

        waiting.put(z.id, id);
        p.sendMessage(QP + "You joined the RTPQueue, wait for an opponent...");
        Bukkit.broadcastMessage(ChatColor.GREEN + "" + ChatColor.BOLD + "\u2726 RTPQUEUE \u2726");
        Bukkit.broadcastMessage(ChatColor.YELLOW + p.getName() + ChatColor.GREEN + " is waiting for an opponent to fight! "
                + ChatColor.GRAY + "(" + z.name + ")");
        Bukkit.broadcastMessage(ChatColor.GREEN + "" + ChatColor.BOLD + "+ /rtpqueue +");
    }

    private void startMatch(Player a, Player b, Zone z) {
        final UUID aid = a.getUniqueId();
        final UUID bid = b.getUniqueId();
        matching.add(aid);
        matching.add(bid);

        a.sendMessage(QP + "Opponent found: " + ChatColor.GREEN + b.getName());
        b.sendMessage(QP + "Opponent found: " + ChatColor.GREEN + a.getName());

        new BukkitRunnable() {
            int t = 3;

            @Override
            public void run() {
                Player pa = Bukkit.getPlayer(aid);
                Player pb = Bukkit.getPlayer(bid);
                boolean aOn = pa != null && pa.isOnline();
                boolean bOn = pb != null && pb.isOnline();

                if (!aOn || !bOn) {
                    cancel();
                    matching.remove(aid);
                    matching.remove(bid);
                    Player left = aOn ? pa : (bOn ? pb : null);
                    if (left != null) left.sendMessage(QP + "Your opponent left. Match cancelled.");
                    return;
                }

                if (t > 0) {
                    String msg = QP + "Teleportation in " + ChatColor.RED + t + "s";
                    pa.sendMessage(msg);
                    pb.sendMessage(msg);
                    t--;
                    return;
                }

                cancel();
                findLocation(z, 8, loc -> {
                    matching.remove(aid);
                    matching.remove(bid);
                    Player ca = Bukkit.getPlayer(aid);
                    Player cb = Bukkit.getPlayer(bid);
                    boolean ok = ca != null && ca.isOnline() && cb != null && cb.isOnline();
                    if (!ok) {
                        if (ca != null && ca.isOnline()) ca.sendMessage(QP + "Your opponent left. Match cancelled.");
                        if (cb != null && cb.isOnline()) cb.sendMessage(QP + "Your opponent left. Match cancelled.");
                        return;
                    }
                    if (loc == null) {
                        ca.sendMessage(ChatColor.RED + "Couldn't find a safe " + z.name + " spot. Queue again!");
                        cb.sendMessage(ChatColor.RED + "Couldn't find a safe " + z.name + " spot. Queue again!");
                        return;
                    }
                    ca.teleport(loc);
                    cb.teleport(loc);
                    ca.sendMessage(QP + "Fight! " + ChatColor.GREEN + "Good luck vs " + cb.getName());
                    cb.sendMessage(QP + "Fight! " + ChatColor.GREEN + "Good luck vs " + ca.getName());
                });
            }
        }.runTaskTimer(this, 0L, 20L);
    }

    // ------------------------------------------------------------------ FFA join / leave

    private Location arena(String mode) {
        Location l = getConfig().getLocation("arenas." + mode);
        if (l == null && mode.equals("crystal")) l = getConfig().getLocation("arena"); // old config
        return l;
    }

    private Location lobby() {
        return getConfig().getLocation("lobby");
    }

    private void joinFFA(Player p, String mode) {
        Location arena = arena(mode);
        if (arena == null) {
            p.sendMessage(ChatColor.RED + "The " + modeName(mode)
                    + " arena isn't set up yet. An admin must use /ffa setspawn " + mode);
            return;
        }
        leaveQueue(p, false);
        if (!modes.containsKey(p.getUniqueId())) saveInventory(p);
        modes.put(p.getUniqueId(), mode);
        giveKit(p, mode);
        p.teleport(arena);
        p.sendMessage(ChatColor.GREEN + "You joined " + modeName(mode) + ". Good luck!");
    }

    private void leaveFFA(Player p) {
        modes.remove(p.getUniqueId());
        restoreInventory(p);
        Location l = lobby();
        if (l != null) p.teleport(l);
        else p.teleport(p.getWorld().getSpawnLocation());
    }

    // ------------------------------------------------------------------ /back

    private void handleBack(Player p) {
        if (modes.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "You're already in the arena.");
            return;
        }
        Location loc = deathLocations.remove(p.getUniqueId());
        String mode = deathModes.remove(p.getUniqueId());
        if (loc == null || mode == null) {
            p.sendMessage(ChatColor.RED + "You have no death location to go back to.");
            return;
        }
        saveInventory(p);
        modes.put(p.getUniqueId(), mode);
        giveKit(p, mode);
        p.teleport(loc);
        p.sendMessage(ChatColor.GREEN + "Teleported back to where you died.");
    }

    // ------------------------------------------------------------------ death / kill

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        String vMode = modes.get(victim.getUniqueId());
        if (vMode == null) return;

        e.getDrops().clear();
        e.setDroppedExp(0);

        deathLocations.put(victim.getUniqueId(), victim.getLocation().clone());
        deathModes.put(victim.getUniqueId(), vMode);
        modes.remove(victim.getUniqueId());

        Player killer = victim.getKiller();
        if (killer != null && !killer.equals(victim)) {
            String kMode = modes.get(killer.getUniqueId());
            if (kMode != null) {
                giveKit(killer, kMode);
                killer.sendMessage(ChatColor.GOLD + "Kill! " + ChatColor.GRAY + "Your kit has been refilled.");
            }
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
        Bukkit.getScheduler().runTask(this, () -> restoreInventory(p));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        leaveQueue(p, false);
        if (modes.remove(p.getUniqueId()) != null) restoreInventory(p);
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

    // ------------------------------------------------------------------ kit helpers

    private ItemStack item(Material m, int amount) {
        return new ItemStack(m, amount);
    }

    /** Item by name that may not exist on older versions; falls back (or null). */
    private ItemStack opt(String name, Material fallback, int amount) {
        Material m = Material.matchMaterial(name);
        if (m == null) m = fallback;
        return m == null ? null : new ItemStack(m, amount);
    }

    private ItemStack ench(ItemStack it, Object... pairs) {
        if (it == null) return null;
        ItemMeta meta = it.getItemMeta();
        for (int i = 0; i < pairs.length; i += 2) {
            Enchantment en = Enchantment.getByKey(NamespacedKey.minecraft((String) pairs[i]));
            if (en != null) meta.addEnchant(en, (Integer) pairs[i + 1], true);
        }
        it.setItemMeta(meta);
        return it;
    }

    private void put(Player p, int slot, ItemStack it) {
        if (it != null) p.getInventory().setItem(slot, it);
    }

    private void giveArmor(Player p, String tier) {
        p.getInventory().setHelmet(ench(item(Material.valueOf(tier + "_HELMET"), 1),
                "protection", 4, "unbreaking", 3, "mending", 1));
        p.getInventory().setChestplate(ench(item(Material.valueOf(tier + "_CHESTPLATE"), 1),
                "protection", 4, "unbreaking", 3, "mending", 1));
        p.getInventory().setLeggings(ench(item(Material.valueOf(tier + "_LEGGINGS"), 1),
                "protection", 4, "unbreaking", 3, "mending", 1));
        p.getInventory().setBoots(ench(item(Material.valueOf(tier + "_BOOTS"), 1),
                "protection", 4, "unbreaking", 3, "mending", 1, "feather_falling", 4));
    }

    // ------------------------------------------------------------------ custom kits (/ffa kit create <mode>)

    private void saveKit(Player p, String mode) {
        String base = "kits." + mode;
        getConfig().set(base + ".storage", Arrays.asList(p.getInventory().getStorageContents()));
        getConfig().set(base + ".armor", Arrays.asList(p.getInventory().getArmorContents()));
        getConfig().set(base + ".extra", Arrays.asList(p.getInventory().getExtraContents()));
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

    private String customKitPath(String mode) {
        if (getConfig().contains("kits." + mode + ".storage")) return "kits." + mode;
        if (mode.equals("crystal") && getConfig().contains("kit.storage")) return "kit"; // old config
        return null;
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

    /** Gives the saved custom kit for the mode, or the built-in default. */
    private void giveKit(Player p, String mode) {
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);

        String path = customKitPath(mode);
        if (path != null) {
            p.getInventory().setStorageContents(loadItems(path + ".storage", 36));
            p.getInventory().setArmorContents(loadItems(path + ".armor", 4));
            p.getInventory().setExtraContents(loadItems(path + ".extra", 1));
        } else if (mode.equals("spvp")) {
            defaultSpvp(p);
        } else if (mode.equals("mace")) {
            defaultMace(p);
        } else {
            defaultCrystal(p);
        }
        resetState(p);
    }

    private void defaultCrystal(Player p) {
        giveArmor(p, "DIAMOND");

        put(p, 0, ench(item(Material.DIAMOND_SWORD, 1),
                "sharpness", 5, "unbreaking", 3, "mending", 1, "fire_aspect", 2));
        put(p, 1, item(Material.OBSIDIAN, 64));
        put(p, 2, item(Material.END_CRYSTAL, 64));
        put(p, 3, item(Material.OBSIDIAN, 64));
        put(p, 4, item(Material.COBWEB, 64));
        put(p, 5, item(Material.ENDER_PEARL, 16));
        put(p, 6, item(Material.GOLDEN_APPLE, 64));
        put(p, 7, ench(item(Material.DIAMOND_PICKAXE, 1),
                "efficiency", 5, "unbreaking", 3, "mending", 1));
        put(p, 8, item(Material.EXPERIENCE_BOTTLE, 64));

        put(p, 15, item(Material.OBSIDIAN, 64));
        put(p, 16, item(Material.OBSIDIAN, 64));
        put(p, 17, item(Material.ENDER_PEARL, 16));
        put(p, 24, item(Material.COBWEB, 64));
        put(p, 25, item(Material.END_CRYSTAL, 64));
        put(p, 26, item(Material.ENDER_PEARL, 16));
        put(p, 33, item(Material.EXPERIENCE_BOTTLE, 64));
        put(p, 34, item(Material.EXPERIENCE_BOTTLE, 64));
        put(p, 35, item(Material.ENDER_PEARL, 9));
    }

    private void defaultSpvp(Player p) {
        giveArmor(p, "DIAMOND");

        put(p, 0, ench(item(Material.DIAMOND_SWORD, 1),
                "sharpness", 5, "unbreaking", 3, "mending", 1, "fire_aspect", 2));
        put(p, 1, item(Material.GOLDEN_APPLE, 32));
        put(p, 2, item(Material.ENDER_PEARL, 8));
        put(p, 3, item(Material.COOKED_BEEF, 32));
        put(p, 4, item(Material.WATER_BUCKET, 1));
        put(p, 5, item(Material.COBWEB, 8));
        put(p, 6, ench(item(Material.BOW, 1), "power", 5, "unbreaking", 3, "infinity", 1));
        put(p, 7, item(Material.ARROW, 1));
        p.getInventory().setItemInOffHand(item(Material.SHIELD, 1));
    }

    private void defaultMace(Player p) {
        giveArmor(p, "NETHERITE");

        put(p, 0, ench(opt("MACE", Material.DIAMOND_AXE, 1),
                "density", 5, "breach", 4, "unbreaking", 3, "mending", 1, "sharpness", 5));
        put(p, 1, ench(item(Material.NETHERITE_SWORD, 1),
                "sharpness", 5, "unbreaking", 3, "mending", 1));
        put(p, 2, opt("WIND_CHARGE", null, 64));
        put(p, 3, item(Material.ENCHANTED_GOLDEN_APPLE, 16));
        put(p, 4, item(Material.ENDER_PEARL, 16));
        put(p, 5, item(Material.WATER_BUCKET, 1));
        put(p, 6, item(Material.COBWEB, 16));
        put(p, 7, item(Material.TOTEM_OF_UNDYING, 1));
        p.getInventory().setItemInOffHand(item(Material.TOTEM_OF_UNDYING, 1));
    }
}
