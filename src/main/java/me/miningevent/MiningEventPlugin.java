package me.miningevent;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Tag;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.DecoratedPot;
import org.bukkit.block.Jukebox;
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
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.*;

public class MiningEventPlugin extends JavaPlugin implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private BossBar bar;
    private BukkitTask task;
    private long endTimeMillis;
    private long totalSeconds;
    private boolean active;
    private long lastWarn = -1;

    private int multiplier;
    private boolean restrict;
    private final Set<Material> materials = EnumSet.noneOf(Material.class);
    private final Map<UUID, Integer> bonus = new HashMap<>();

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

    // ---------------- Event control ----------------

    private void startEvent(long seconds) {
        active = true;
        totalSeconds = seconds;
        endTimeMillis = System.currentTimeMillis() + seconds * 1000L;
        lastWarn = -1;
        bonus.clear();

        BossBar.Color color = parseEnum(BossBar.Color.class, getConfig().getString("bossbar.color"), BossBar.Color.YELLOW);
        BossBar.Overlay overlay = parseEnum(BossBar.Overlay.class, getConfig().getString("bossbar.overlay"), BossBar.Overlay.NOTCHED_20);
        bar = BossBar.bossBar(Component.empty(), 1.0f, color, overlay);
        for (Player p : Bukkit.getOnlinePlayers()) p.showBossBar(bar);
        updateBar();

        task = Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);

        String dur = formatMinutes(seconds);
        String mult = String.valueOf(multiplier);
        Bukkit.getServer().sendMessage(mm(msg("started-chat"), "%multiplier%", mult, "%duration%", dur));
        Bukkit.getServer().showTitle(Title.title(
                mm(msg("started-title"), "%multiplier%", mult, "%duration%", dur),
                mm(msg("started-subtitle"), "%multiplier%", mult, "%duration%", dur),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(800))));
        playSound("ui.toast.challenge_complete", 1.0f, 1.0f);
    }

    private void tick() {
        long rem = remainingSeconds();
        if (rem <= 0) { stopEvent(true); return; }
        updateBar();

        if ((rem == 300 || rem == 60) && rem != lastWarn) {
            lastWarn = rem;
            Bukkit.getServer().sendMessage(mm(msg("warning"), "%time%", formatTime(rem)));
            playSound("block.note_block.pling", 1.0f, 1.4f);
        } else if (rem <= 5) {
            playSound("block.note_block.hat", 1.0f, 1.0f + (5 - rem) * 0.15f);
        }
    }

    private void stopEvent(boolean announce) {
        if (task != null) { task.cancel(); task = null; }
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
            bar = null;
        }
        boolean was = active;
        active = false;

        if (announce && was) {
            Bukkit.getServer().sendMessage(mm(msg("ended-chat")));
            int top = getConfig().getInt("effects.top-miners-count", 3);
            if (top > 0 && !bonus.isEmpty()) {
                Bukkit.getServer().sendMessage(mm(msg("top-header")));
                List<Map.Entry<UUID, Integer>> list = new ArrayList<>(bonus.entrySet());
                list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
                for (int i = 0; i < Math.min(top, list.size()); i++) {
                    var e = list.get(i);
                    String name = Optional.ofNullable(Bukkit.getOfflinePlayer(e.getKey()).getName()).orElse("Unknown");
                    Bukkit.getServer().sendMessage(mm(msg("top-line"),
                            "%rank%", String.valueOf(i + 1), "%player%", name, "%amount%", String.valueOf(e.getValue())));
                }
            }
            Bukkit.getServer().sendMessage(mm(msg("closing-line")));
            playSound("entity.player.levelup", 1.0f, 1.0f);
        }
        bonus.clear();
    }

    private long remainingSeconds() {
        return Math.max(0, (endTimeMillis - System.currentTimeMillis() + 999) / 1000);
    }

    private void updateBar() {
        if (bar == null) return;
        long rem = remainingSeconds();
        String timeColor = rem > 300 ? "green" : rem > 60 ? "yellow" : "red";
        String title = getConfig().getString("bossbar.title", "<gold>Mining Event <green>%time%")
                .replace("%timecolor%", timeColor);
        bar.name(mm(title, "%multiplier%", String.valueOf(multiplier), "%time%", formatTime(rem)));
        bar.progress((float) Math.min(1.0, Math.max(0.0, (double) rem / totalSeconds)));
        if (getConfig().getBoolean("bossbar.red-when-low", true) && rem <= 60) {
            bar.color(BossBar.Color.RED);
        }
    }

    // ------------- Drop multiplier (stacks with Fortune) -------------
    // BlockDropItemEvent fires AFTER Fortune / Silk Touch are applied, so the
    // multiplier is applied on top of the final drops.

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        if (!active || multiplier <= 1) return;

        BlockState state = e.getBlockState();
        if (isStorageBlock(state)) return; // never multiply chests, shulkers, barrels, etc.
        if (restrict && !materials.contains(state.getType())) return;

        List<ItemStack> extra = new ArrayList<>();
        int count = 0;
        for (Item item : e.getItems()) {
            ItemStack base = item.getItemStack();
            if (isUnsafeItem(base)) continue; // never duplicate items that hold other items
            for (int i = 1; i < multiplier; i++) {
                extra.add(base.clone());
                count += base.getAmount();
            }
        }
        if (extra.isEmpty()) return;

        var world = e.getBlock().getWorld();
        var loc = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack s : extra) world.dropItemNaturally(loc, s);

        if (getConfig().getBoolean("effects.particles", true)) {
            world.spawnParticle(Particle.HAPPY_VILLAGER, loc, 8, 0.3, 0.3, 0.3, 0);
        }
        Player p = e.getPlayer();
        bonus.merge(p.getUniqueId(), count, Integer::sum);
        if (getConfig().getBoolean("effects.actionbar", true)) {
            p.sendActionBar(mm(msg("actionbar"), "%amount%", String.valueOf(count)));
        }
    }

    // Blocks whose contents spill out when broken (would be duplicated)
    private boolean isStorageBlock(BlockState state) {
        return state instanceof InventoryHolder
                || state instanceof Container
                || state instanceof Jukebox
                || state instanceof DecoratedPot;
    }

    // Items that carry other items inside them
    private boolean isUnsafeItem(ItemStack stack) {
        if (Tag.SHULKER_BOXES.isTagged(stack.getType())) return true;
        var meta = stack.getItemMeta();
        if (meta instanceof BundleMeta) return true;
        if (meta instanceof BlockStateMeta bsm && bsm.hasBlockState()
                && bsm.getBlockState() instanceof Container) return true;
        return false;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (active && bar != null) e.getPlayer().showBossBar(bar);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (bar != null) e.getPlayer().hideBossBar(bar);
    }

    // ---------------- Command ----------------

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("miningevent.admin")) { s.sendMessage(mm(msg("no-permission"))); return true; }
        String sub = a.length == 0 ? "status" : a[0].toLowerCase();
        switch (sub) {
            case "start" -> {
                if (active) { s.sendMessage(mm(msg("already-running"))); return true; }
                double mins = getConfig().getDouble("duration-minutes", 30);
                if (a.length > 1) {
                    try { mins = Double.parseDouble(a[1]); }
                    catch (NumberFormatException ex) { s.sendMessage(mm("<red>Invalid minutes.")); return true; }
                }
                if (mins <= 0) { s.sendMessage(mm("<red>Minutes must be above 0.")); return true; }
                startEvent((long) (mins * 60));
            }
            case "stop" -> {
                if (!active) { s.sendMessage(mm(msg("not-running"))); return true; }
                stopEvent(true);
            }
            case "reload" -> { loadSettings(); s.sendMessage(mm("<green>Config reloaded.")); }
            default -> {
                if (active) s.sendMessage(mm("<yellow>Mining event active: <white>" + formatTime(remainingSeconds()) + " <yellow>left."));
                else s.sendMessage(mm("<gray>No event running. Use <white>/miningevent start [minutes]"));
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        return a.length == 1 ? List.of("start", "stop", "status", "reload") : List.of();
    }

    // ---------------- Helpers ----------------

    private String msg(String key) { return getConfig().getString("messages." + key, ""); }

    private Component mm(String raw, String... pairs) {
        for (int i = 0; i + 1 < pairs.length; i += 2) raw = raw.replace(pairs[i], pairs[i + 1]);
        return MM.deserialize(raw);
    }

    private void playSound(String key, float vol, float pitch) {
        if (!getConfig().getBoolean("effects.sounds", true)) return;
        Audience all = Bukkit.getServer();
        all.playSound(Sound.sound(Key.key(key), Sound.Source.MASTER, vol, pitch));
    }

    private static <T extends Enum<T>> T parseEnum(Class<T> cls, String v, T def) {
        if (v == null) return def;
        try { return Enum.valueOf(cls, v.toUpperCase()); } catch (IllegalArgumentException e) { return def; }
    }

    private static String formatTime(long sec) {
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
    }

    private static String formatMinutes(long sec) {
        double m = sec / 60.0;
        return m == Math.floor(m) ? String.valueOf((long) m) : String.format("%.1f", m);
    }
}
