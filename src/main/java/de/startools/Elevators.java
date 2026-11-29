package de.startools;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Star-Aufzug: Shulker-Boxen, die genau übereinander stehen, bilden einen Aufzug.
 * Springen auf einem Aufzug = zum nächsten Aufzug darüber, Schleichen = zum nächsten darunter.
 * Nur Shulker-Boxen, die als "Star-Aufzug" (Item) platziert wurden, zählen.
 */
final class Elevators implements Listener {

    private static final long COOLDOWN_MS = 500L;
    private static final int MAX_TRIES = 6;

    private final JavaPlugin plugin;
    private final NamespacedKey itemKey;
    private final NamespacedKey recipeKey;
    private final File file;
    /** Welt -> (Säule x/z) -> Höhen der Aufzüge. */
    private final Map<String, Map<Long, TreeSet<Integer>>> data = new HashMap<>();
    private final Map<UUID, Long> lastUse = new HashMap<>();

    Elevators(JavaPlugin plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "star_elevator");
        this.recipeKey = new NamespacedKey(plugin, "star_elevator_recipe");
        this.file = new File(plugin.getDataFolder(), "elevators.yml");
    }

    // ------------------------------------------------------------------
    // Start
    // ------------------------------------------------------------------

    void enable() {
        load();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        ShapedRecipe r = new ShapedRecipe(recipeKey, item(2));
        r.shape(" P ", "PSP", " P ");
        r.setIngredient('P', Material.ENDER_PEARL);
        r.setIngredient('S', new RecipeChoice.MaterialChoice(Tag.SHULKER_BOXES));
        Bukkit.removeRecipe(recipeKey);
        Bukkit.addRecipe(r);
        for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
    }

    void disable() {
        Bukkit.removeRecipe(recipeKey);
    }

    ItemStack item(int amount) {
        ItemStack it = new ItemStack(Material.PURPLE_SHULKER_BOX, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + "★ Star-Aufzug");
        meta.setLore(List.of(
                ChatColor.GRAY + "Stelle mehrere Aufzüge genau",
                ChatColor.GRAY + "übereinander (gleiche X/Z-Position).",
                ChatColor.YELLOW + "Springen: " + ChatColor.GRAY + "nach oben",
                ChatColor.YELLOW + "Schleichen: " + ChatColor.GRAY + "nach unten"));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private boolean isElevatorItem(ItemStack it) {
        return it != null && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    // ------------------------------------------------------------------
    // Register
    // ------------------------------------------------------------------

    private static long col(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private boolean isElevator(Block b) {
        Map<Long, TreeSet<Integer>> cols = data.get(b.getWorld().getName());
        if (cols == null) return false;
        TreeSet<Integer> ys = cols.get(col(b.getX(), b.getZ()));
        return ys != null && ys.contains(b.getY());
    }

    private void add(Block b) {
        data.computeIfAbsent(b.getWorld().getName(), k -> new HashMap<>())
                .computeIfAbsent(col(b.getX(), b.getZ()), k -> new TreeSet<>()).add(b.getY());
        save();
    }

    private void remove(String world, int x, int y, int z, boolean write) {
        Map<Long, TreeSet<Integer>> cols = data.get(world);
        if (cols == null) return;
        TreeSet<Integer> ys = cols.get(col(x, z));
        if (ys == null) return;
        ys.remove(y);
        if (ys.isEmpty()) cols.remove(col(x, z));
        if (write) save();
    }

    private void load() {
        data.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String line : y.getStringList("elevators")) {
            String[] p = line.split(";");
            if (p.length != 4) continue;
            try {
                int x = Integer.parseInt(p[1]);
                int yy = Integer.parseInt(p[2]);
                int z = Integer.parseInt(p[3]);
                data.computeIfAbsent(p[0], k -> new HashMap<>())
                        .computeIfAbsent(col(x, z), k -> new TreeSet<>()).add(yy);
            } catch (NumberFormatException ignored) {
                // ungültige Zeile
            }
        }
    }

    private void save() {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Map<Long, TreeSet<Integer>>> w : data.entrySet()) {
            for (Map.Entry<Long, TreeSet<Integer>> c : w.getValue().entrySet()) {
                int x = (int) (c.getKey() >> 32);
                int z = (int) (long) c.getKey();
                for (int yy : c.getValue()) lines.add(w.getKey() + ";" + x + ";" + yy + ";" + z);
            }
        }
        YamlConfiguration y = new YamlConfiguration();
        y.set("elevators", lines);
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("elevators.yml konnte nicht gespeichert werden: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Platzieren / Abbauen / Schutz
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isElevatorItem(e.getItemInHand())) add(e.getBlockPlaced());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!isElevator(b)) return;
        remove(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), true);
        if (e.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        e.setDropItems(false);
        Location where = b.getLocation().add(0.5, 0.5, 0.5);
        if (b.getState() instanceof Container c) {
            for (ItemStack content : c.getInventory().getContents()) {
                if (content != null && !content.getType().isAir()) b.getWorld().dropItemNaturally(where, content);
            }
            c.getInventory().clear();
        }
        b.getWorld().dropItemNaturally(where, item(1));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isElevator);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isElevator);
    }

    /** Ein Shulker mit Inhalt darf nicht als Zutat verbraucht werden. */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        if (!(e.getRecipe() instanceof ShapedRecipe sr) || !sr.getKey().equals(recipeKey)) return;
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (it == null || !it.hasItemMeta()) continue;
            if (it.getItemMeta() instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof ShulkerBox sb
                    && !sb.getInventory().isEmpty()) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        e.getPlayer().discoverRecipe(recipeKey);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastUse.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------
    // Fahren
    // ------------------------------------------------------------------

    /** Der Aufzug, auf dem der Spieler genau steht, sonst null. */
    private Block standingOn(Player p) {
        if (data.isEmpty()) return null;
        Location l = p.getLocation();
        double fy = l.getY();
        if (Math.abs(fy - Math.round(fy)) > 0.06) return null;
        Block b = l.getWorld().getBlockAt(l.getBlockX(), (int) Math.round(fy) - 1, l.getBlockZ());
        return isElevator(b) ? b : null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to == null) return;
        double dy = to.getY() - e.getFrom().getY();
        if (dy < 0.2 || dy > 1.2) return; // nur ein Sprung
        Player p = e.getPlayer();
        if (p.isSneaking() || p.isFlying() || p.isInsideVehicle()) return;
        Block b = standingOn(p);
        if (b != null) ride(p, b, true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking()) return;
        Player p = e.getPlayer();
        if (p.isFlying() || p.isInsideVehicle()) return;
        Block b = standingOn(p);
        if (b != null) ride(p, b, false);
    }

    private void ride(Player p, Block from, boolean up) {
        if (!p.hasPermission("startools.elevator.use")) return;
        long now = System.currentTimeMillis();
        Long last = lastUse.get(p.getUniqueId());
        if (last != null && now - last < COOLDOWN_MS) return;
        lastUse.put(p.getUniqueId(), now);

        World w = from.getWorld();
        Map<Long, TreeSet<Integer>> cols = data.get(w.getName());
        TreeSet<Integer> ys = cols == null ? null : cols.get(col(from.getX(), from.getZ()));
        if (ys == null) return;

        Integer y = from.getY();
        for (int i = 0; i < MAX_TRIES; i++) {
            y = up ? ys.higher(y) : ys.lower(y);
            if (y == null) break;
            Block target = w.getBlockAt(from.getX(), y, from.getZ());
            if (!Tag.SHULKER_BOXES.isTagged(target.getType())) {
                remove(w.getName(), target.getX(), y, target.getZ(), true); // veralteter Eintrag
                continue;
            }
            if (!w.getBlockAt(from.getX(), y + 1, from.getZ()).isPassable()
                    || !w.getBlockAt(from.getX(), y + 2, from.getZ()).isPassable()) continue;

            Location cur = p.getLocation();
            Location dest = new Location(w, cur.getX(), y + 1, cur.getZ(), cur.getYaw(), cur.getPitch());
            final Location fin = dest;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                p.teleport(fin);
                p.setFallDistance(0f);
                p.playSound(fin, "entity.enderman.teleport", 0.6f, up ? 1.5f : 1.0f);
                w.spawnParticle(Particle.PORTAL, fin.clone().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.1);
            });
            return;
        }
        p.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                net.md_5.bungee.api.chat.TextComponent.fromLegacyText(
                        ChatColor.RED + (up ? "Kein Aufzug darüber." : "Kein Aufzug darunter.")));
    }
}
