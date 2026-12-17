/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.World
 *  org.bukkit.entity.Player
 *  org.bukkit.event.inventory.InventoryClickEvent
 *  org.bukkit.inventory.Inventory
 */
package net.skstudios.rtp;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.skstudios.rtp.DestinationPool;
import net.skstudios.rtp.DuelQueue;
import net.skstudios.rtp.Fmt;
import net.skstudios.rtp.QueueMenu;
import net.skstudios.rtp.RtpPlugin;
import net.skstudios.rtp.RtpWorld;
import net.skstudios.rtp.lib.economy.EconomyHook;
import net.skstudios.rtp.lib.gui.ItemSpec;
import net.skstudios.rtp.lib.gui.Menu;
import net.skstudios.rtp.lib.gui.MenuConfig;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

public final class LegacyRtpMenu
extends Menu {
    private final RtpPlugin plugin;
    private final MenuConfig config;

    public LegacyRtpMenu(Player player, RtpPlugin rtpPlugin) {
        super(player);
        this.plugin = rtpPlugin;
        this.config = rtpPlugin.menuConfig();
    }

    @Override
    protected String title() {
        return this.config.title();
    }

    @Override
    protected int rows() {
        return this.config.rows();
    }

    @Override
    protected void draw() {
        Inventory inventory = this.getInventory();
        LinkedHashMap<Integer, RtpWorld> linkedHashMap = new LinkedHashMap<Integer, RtpWorld>();
        HashSet<Character> hashSet = new HashSet<Character>();
        for (int i = 0; i < inventory.getSize(); ++i) {
            RtpWorld object;
            String string = this.config.actionAt(i);
            if (string == null || (object = this.plugin.service().world(string)) == null) continue;
            linkedHashMap.put(i, object);
            hashSet.add(Character.valueOf(this.config.layout().symbolAt(i)));
        }
        this.config.render(inventory, this.globals(), LegacyRtpMenu.toArray(hashSet));
        DuelQueue duelQueue = this.plugin.queue();
        if (duelQueue == null || !duelQueue.enabled() || !duelQueue.menuEnabled()) {
            this.config.fill(inventory, "queue");
        }
        for (Map.Entry entry : linkedHashMap.entrySet()) {
            ItemSpec itemSpec = this.config.item(this.config.actionAt((Integer)entry.getKey()));
            if (itemSpec == null) continue;
            inventory.setItem(((Integer)entry.getKey()).intValue(), itemSpec.build(this.placeholders((RtpWorld)entry.getValue())));
        }
    }

    private static char[] toArray(Set<Character> set) {
        char[] cArray = new char[set.size()];
        int n = 0;
        for (char c : set) {
            cArray[n++] = c;
        }
        return cArray;
    }

    private Map<String, String> globals() {
        HashMap<String, String> hashMap = new HashMap<String, String>();
        hashMap.put("player", this.viewer.getName());
        DuelQueue duelQueue = this.plugin.queue();
        hashMap.put("queued_total", String.valueOf(duelQueue == null ? 0 : duelQueue.queuedTotal()));
        hashMap.put("required", String.valueOf(duelQueue == null ? 0 : duelQueue.required()));
        hashMap.put("keep_inventory", duelQueue == null ? "" : duelQueue.keepInventoryHint());
        return hashMap;
    }

    private Map<String, String> placeholders(RtpWorld rtpWorld) {
        Map<String, String> map = this.globals();
        World world = rtpWorld.world();
        DestinationPool destinationPool = this.plugin.service().pool(rtpWorld.key());
        map.put("key", rtpWorld.key());
        map.put("world", rtpWorld.worldName());
        map.put("name", rtpWorld.displayName());
        map.put("name_caps", rtpWorld.displayNameCaps());
        map.put("color", rtpWorld.colour());
        map.put("players", String.valueOf(rtpWorld.playerCount()));
        map.put("min", Fmt.blocks(rtpWorld.minRadius()));
        map.put("max", Fmt.blocks(rtpWorld.maxRadius()));
        map.put("min_blocks", String.valueOf(rtpWorld.minRadius()));
        map.put("max_blocks", String.valueOf(rtpWorld.maxRadius()));
        map.put("radius", Fmt.blocks(rtpWorld.minRadius()) + " - " + Fmt.blocks(rtpWorld.maxRadius()));
        String string = world == null ? "-" : Fmt.blocks(world.getWorldBorder().getSize());
        map.put("border", string + " x " + string);
        map.put("ready", String.valueOf(destinationPool == null ? 0 : destinationPool.readyCount()));
        map.put("pool_size", String.valueOf(this.plugin.service().tuning().size()));
        map.put("cost", rtpWorld.cost() <= 0.0 ? this.plugin.settings().yaml().getString("formats.cost-free", "Free") : EconomyHook.format(rtpWorld.cost()));
        long l = this.plugin.service().cooldownRemaining(this.viewer, rtpWorld);
        map.put("cooldown", l <= 0L ? this.plugin.settings().yaml().getString("formats.cooldown-ready", "Ready") : Fmt.duration(l));
        return map;
    }

    @Override
    protected void onClick(InventoryClickEvent inventoryClickEvent) {
        if (!this.clickedTopInventory(inventoryClickEvent)) {
            return;
        }
        String string = this.config.actionAt(inventoryClickEvent.getSlot());
        if (string == null) {
            return;
        }
        if (string.equals("close")) {
            this.plugin.sounds().play(this.viewer, "click");
            this.spaeter(() -> ((Player)this.viewer).closeInventory());
            return;
        }
        if (string.equals("queue")) {
            if (!this.plugin.queue().enabled() || !this.plugin.queue().menuEnabled()) {
                return;
            }
            this.plugin.sounds().play(this.viewer, "click");
            this.spaeter(() -> new QueueMenu(this.viewer, this.plugin, true).open());
            return;
        }
        RtpWorld rtpWorld = this.plugin.service().world(string);
        if (rtpWorld == null) {
            return;
        }
        this.plugin.sounds().play(this.viewer, "click");
        this.spaeter(() -> {
            this.viewer.closeInventory();
            this.plugin.service().begin(this.viewer, rtpWorld);
        });
    }
}

