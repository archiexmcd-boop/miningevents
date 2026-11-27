package me.miningevent;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class MiningEventPlugin extends JavaPlugin implements Listener {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private BossBar bar;
    private BukkitTask task;
    private long endTimeMillis;
    private long totalSeconds;
    private boolean active;

    private int multiplier;
    private boolean restrict;
    private final Set<Material> materials = EnumSet.noneOf(Material.class);

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        stopEvent(false);
    }

    private void loadSettings() {
        reloadConfig();
        multiplier = Math.max(1, getConfig().getInt("multiplier", 2));
        restrict = getConfig().getBoolean("restrict-to-list", false);
        materials.clear();
        for (String s : getConfig().getStringList("materials")) {
            Material m = Material.matchMaterial(s);
            if (m != null) materials.add(m);
            else getLogger().warning("Unknown material in config: " + s);
        }
    }

    // ---------- Event control ----------

    private void startEvent(long seconds) {
        active = true;
        totalSeconds = seconds;
        endTimeMillis = System.currentTimeMillis() + seconds * 1000L;

        BarColor color;
        BarStyle style;
        try { color = BarColor.valueOf(getConfig().getString("bossbar.color", "YELLOW").toUpperCase()); }
        catch (IllegalArgumentException e) { color = BarColor.YELLOW; }
        try { style = BarStyle.valueOf(getConfig().getString("bossbar.style", "SOLID").toUpperCase()); }
        catch (IllegalArgumentException e) { style = BarStyle.SOLID; }

        bar = Bukkit.createBossBar(new NamespacedKey(this, "mining_event"), "", color, style);
        bar.setProgress(1.0);
        for (Player p : Bukkit.getOnlinePlayers()) bar.addPlayer(p);
        updateBar();

        task = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (System.currentTimeMillis() >= endTimeMillis) {
                stopEvent(true);
            } else {
                updateBar();
            }
        }, 20L, 20L);

        broadcast(msg("started")
                .replace("%multiplier%", String.valueOf(multiplier))
                .replace("%duration%", formatMinutes(seconds)));
    }

    private void stopEvent(boolean announce) {
        if (task != null) { task.cancel(); task = null; }
        if (bar != null) {
            bar.removeAll();
            Bukkit.removeBossBar(new NamespacedKey(this, "mining_event"));
            bar = null;
        }
        boolean was = active;
        active = false;
        if (announce && was) broadcast(msg("ended"));
    }

    private long remainingSeconds() {
        return Math.max(0, (endTimeMillis - System.currentTimeMillis() + 999) / 1000);
    }

    private void updateBar() {
        if (bar == null) return;
        long rem = remainingSeconds();
        String title = getConfig().getString("bossbar.title", "&6Mining Event &7- &a%time%")
                .replace("%multiplier%", String.valueOf(multiplier))
                .replace("%time%", formatTime(rem));
        bar.setTitle(LEGACY.serialize(LEGACY.deserialize(title))); // keeps & colours working
        bar.setProgress(Math.min(1.0, Math.max(0.0, (double) rem / totalSeconds)));
    }

    // ---------- Drop multiplier (stacks with Fortune) ----------

    // BlockDropItemEvent fires AFTER Fortune/Silk Touch are applied, so
    // multiplying the final drops gives e.g. Fortune III roll x multiplier.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        if (!active) return;
        if (restrict && !materials.contains(e.getBlockState().getType())) return;

        List<ItemStack> extra = new ArrayList<>();
        for (Item item : e.getItems()) {
            ItemStack base = item.getItemStack();
            for (int i = 1; i < multiplier; i++) extra.add(base.clone());
        }
        var loc = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack s : extra) e.getBlock().getWorld().dropItemNaturally(loc, s);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (active && bar != null) bar.addPlayer(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (bar != null) bar.removePlayer(e.getPlayer());
    }

    // ---------- Command ----------

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("miningevent.admin")) { s.sendMessage(c(msg("no-permission"))); return true; }
        String sub = a.length == 0 ? "status" : a[0].toLowerCase();
        switch (sub) {
            case "start" -> {
                if (active) { s.sendMessage(c(msg("already-running"))); return true; }
                double mins = getConfig().getDouble("duration-minutes", 30);
                if (a.length > 1) {
                    try { mins = Double.parseDouble(a[1]); }
                    catch (NumberFormatException ex) { s.sendMessage(c("&cInvalid minutes.")); return true; }
                }
                if (mins <= 0) { s.sendMessage(c("&cMinutes must be above 0.")); return true; }
                startEvent((long) (mins * 60));
            }
            case "stop" -> {
                if (!active) { s.sendMessage(c(msg("not-running"))); return true; }
                stopEvent(true);
            }
            case "reload" -> { loadSettings(); s.sendMessage(c("&aConfig reloaded.")); }
            default -> {
                if (active) s.sendMessage(c("&eMining event active: &f" + formatTime(remainingSeconds()) + " &eleft."));
                else s.sendMessage(c("&7No event running. Use &f/miningevent start [minutes]"));
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        if (a.length == 1) return List.of("start", "stop", "status", "reload");
        return List.of();
    }

    // ---------- Helpers ----------

    private String msg(String key) { return getConfig().getString("messages." + key, ""); }

    private Component c(String legacy) { return LEGACY.deserialize(legacy); }

    private void broadcast(String legacy) { Bukkit.broadcast(c(legacy)); }

    private static String formatTime(long sec) {
        return String.format("%02d:%02d", sec / 60, sec % 60);
    }

    private static String formatMinutes(long sec) {
        double m = sec / 60.0;
        return m == Math.floor(m) ? String.valueOf((long) m) : String.format("%.1f", m);
    }
}
