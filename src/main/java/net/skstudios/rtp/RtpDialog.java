package net.skstudios.rtp;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.skstudios.rtp.lib.economy.EconomyHook;
import net.skstudios.rtp.lib.gui.ItemSpec;
import net.skstudios.rtp.lib.gui.MenuConfig;
import net.skstudios.rtp.lib.platform.Scheduler;
import net.skstudios.rtp.lib.text.Text;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The /rtp menu as a native Minecraft dialog. Buttons come from menu-rtp.yml (same layout, same actions). */
final class RtpDialog {
    private static final int BUTTON_WIDTH = 200;
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('\u00A7').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private RtpDialog() {
    }

    private static Component comp(String text) {
        return LEGACY.deserialize(Text.toLegacy(text));
    }

    static void show(Player player, RtpPlugin plugin) {
        MenuConfig config = plugin.menuConfig();
        RtpService service = plugin.service();
        YamlConfiguration yaml = plugin.settings().yaml();
        DuelQueue queue = plugin.queue();
        boolean queueOn = queue != null && queue.enabled() && queue.menuEnabled();

        List<ActionButton> buttons = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // Walk the layout in slot order, so the buttons come in the order you arranged them in menu-rtp.yml.
        for (int slot = 0; slot < config.rows() * 9; slot++) {
            String action = config.actionAt(slot);
            if (action == null || !seen.add(action) || action.equals("close")) continue;

            if (action.equals("queue")) {
                if (!queueOn) continue;
                ItemSpec spec = config.item("queue");
                Component tooltip = spec == null ? null : tooltip(spec.build(globals(player, plugin)));
                buttons.add(ActionButton.create(
                        comp("&6Duel Queue"), tooltip, BUTTON_WIDTH,
                        click(plugin, player, () -> new QueueMenu(player, plugin, true).open())));
                continue;
            }

            RtpWorld world = service.world(action);
            if (world == null) continue;
            ItemSpec spec = config.item(action);
            Component tooltip = spec == null ? null : tooltip(spec.build(placeholders(player, plugin, world)));
            buttons.add(ActionButton.create(
                    comp(world.colour() + world.displayName()), tooltip, BUTTON_WIDTH,
                    click(plugin, player, () -> service.begin(player, world))));
        }

        if (buttons.isEmpty()) {
            new LegacyRtpMenu(player, plugin).open();
            return;
        }

        Component title = comp(yaml.getString("menu.dialog-title", "&7Random Teleport"));
        Component text = comp(yaml.getString("menu.dialog-text", "&7Select a world destination below to teleport:"));
        ActionButton exit = ActionButton.create(Component.text("\u2298 Close", NamedTextColor.RED), null, BUTTON_WIDTH, null);

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(title)
                        .body(List.of(DialogBody.plainMessage(text)))
                        .build())
                .type(DialogType.multiAction(buttons, exit, 2)));

        player.showDialog(dialog);
        plugin.sounds().play(player, "menu-open");
    }

    private static DialogAction click(RtpPlugin plugin, Player player, Runnable what) {
        return DialogAction.customClick((view, audience) ->
                Scheduler.atEntity(plugin, player, () -> {
                    plugin.sounds().play(player, "click");
                    what.run();
                }), ClickCallback.Options.builder().build());
    }

    /** Hover text of a button = the lore of the matching item in menu-rtp.yml. */
    private static Component tooltip(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        List<Component> lore = item.getItemMeta().lore();
        if (lore == null || lore.isEmpty()) return null;
        return Component.join(JoinConfiguration.newlines(), lore);
    }

    private static Map<String, String> globals(Player player, RtpPlugin plugin) {
        Map<String, String> map = new HashMap<>();
        map.put("player", player.getName());
        DuelQueue queue = plugin.queue();
        map.put("queued_total", String.valueOf(queue == null ? 0 : queue.queuedTotal()));
        map.put("required", String.valueOf(queue == null ? 0 : queue.required()));
        map.put("keep_inventory", queue == null ? "" : queue.keepInventoryHint());
        return map;
    }

    private static Map<String, String> placeholders(Player player, RtpPlugin plugin, RtpWorld rtpWorld) {
        Map<String, String> map = globals(player, plugin);
        World world = rtpWorld.world();
        DestinationPool pool = plugin.service().pool(rtpWorld.key());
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
        String border = world == null ? "-" : Fmt.blocks(world.getWorldBorder().getSize());
        map.put("border", border + " x " + border);
        map.put("ready", String.valueOf(pool == null ? 0 : pool.readyCount()));
        map.put("pool_size", String.valueOf(plugin.service().tuning().size()));
        map.put("cost", rtpWorld.cost() <= 0.0
                ? plugin.settings().yaml().getString("formats.cost-free", "Free")
                : EconomyHook.format(rtpWorld.cost()));
        long cd = plugin.service().cooldownRemaining(player, rtpWorld);
        map.put("cooldown", cd <= 0L
                ? plugin.settings().yaml().getString("formats.cooldown-ready", "Ready")
                : Fmt.duration(cd));
        return map;
    }
}
