package net.skstudios.rtp;

import org.bukkit.entity.Player;

/**
 * Replacement for the original chest-based RtpMenu.
 * Same constructor and open() as before, so RtpCommand and QueueMenu keep working untouched.
 * Shows a native Minecraft dialog (Paper 1.21.7+); on older servers it falls back to the old chest menu.
 */
public final class RtpMenu {
    private static final boolean DIALOGS = probe();
    private static volatile boolean warned;

    private final Player player;
    private final RtpPlugin plugin;

    public RtpMenu(Player player, RtpPlugin plugin) {
        this.player = player;
        this.plugin = plugin;
    }

    public void open() {
        if (DIALOGS) {
            try {
                RtpDialog.show(this.player, this.plugin);
                return;
            } catch (Throwable t) {
                if (!warned) {
                    warned = true;
                    this.plugin.getLogger().warning("Dialog menu failed (" + t + ") - using the chest menu instead.");
                }
            }
        }
        new LegacyRtpMenu(this.player, this.plugin).open();
    }

    private static boolean probe() {
        try {
            Class.forName("io.papermc.paper.dialog.Dialog");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
