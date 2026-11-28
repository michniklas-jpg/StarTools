package de.startools;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;

import java.util.*;
import java.util.function.Predicate;

public class StarTools extends JavaPlugin implements Listener, TabExecutor {

    private static final int MAX_LOGS = 300;      // maximale Anzahl Holzblöcke pro Baum
    private static final int MAX_RADIUS = 8;      // maximale horizontale Reichweite vom Startblock

    private NamespacedKey toolKey;
    private final Set<UUID> busy = new HashSet<>();

    @Override
    public void onEnable() {
        toolKey = new NamespacedKey(this, "star_tool");
        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("startools")).setExecutor(this);
        getLogger().info("StarTools aktiviert!");
    }

    // ------------------------------------------------------------------
    // Items erstellen
    // ------------------------------------------------------------------

    private Enchantment ench(String key) {
        return Enchantment.getByKey(NamespacedKey.minecraft(key));
    }

    private ItemStack createTool(String type) {
        Material mat;
        String name;
        List<String> lore = new ArrayList<>();

        switch (type) {
            case "pickaxe" -> {
                mat = Material.NETHERITE_PICKAXE;
                name = ChatColor.GOLD + "★ Star Pickaxe";
                lore.add(ChatColor.GRAY + "Baut 3x3 Blöcke gleichzeitig ab.");
            }
            case "shovel" -> {
                mat = Material.NETHERITE_SHOVEL;
                name = ChatColor.GOLD + "★ Star Shovel";
                lore.add(ChatColor.GRAY + "Baut Sand & Kies im 3x3 Bereich ab.");
                lore.add(ChatColor.GRAY + "Glück 100.");
            }
            case "axe" -> {
                mat = Material.NETHERITE_AXE;
                name = ChatColor.GOLD + "★ Star Axe";
                lore.add(ChatColor.GRAY + "Fällt den ganzen Baum auf einmal.");
            }
            default -> {
                return null;
            }
        }

        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(lore);
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);

        Enchantment efficiency = ench("efficiency");
        if (efficiency != null) meta.addEnchant(efficiency, 5, true);

        if (type.equals("shovel")) {
            Enchantment fortune = ench("fortune");
            if (fortune != null) meta.addEnchant(fortune, 100, true);
        }

        meta.getPersistentDataContainer().set(toolKey, PersistentDataType.STRING, type);
        item.setItemMeta(meta);
        return item;
    }

    private String getToolType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(toolKey, PersistentDataType.STRING);
    }

    // ------------------------------------------------------------------
    // Command: /startools [pickaxe|shovel|axe|all]
    //          /startools give <Spieler> <pickaxe|shovel|axe|all>  (auch Konsole)
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("startools.give")) {
            sender.sendMessage(ChatColor.RED + "Dazu hast du keine Berechtigung.");
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("give")) {
            if (args.length < 3) {
                sender.sendMessage(ChatColor.RED + "Benutzung: /startools give <Spieler> <pickaxe|shovel|axe|all>");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(ChatColor.RED + "Spieler nicht gefunden: " + args[1]);
                return true;
            }
            if (!giveTools(target, args[2].toLowerCase())) {
                sender.sendMessage(ChatColor.RED + "Unbekanntes Tool. Nutze pickaxe, shovel, axe oder all.");
                return true;
            }
            sender.sendMessage(ChatColor.GREEN + "Star Tools an " + target.getName() + " gegeben.");
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Konsole: /startools give <Spieler> <pickaxe|shovel|axe|all>");
            return true;
        }

        String arg = args.length > 0 ? args[0].toLowerCase() : "all";
        if (!giveTools(player, arg)) {
            player.sendMessage(ChatColor.RED + "Benutzung: /startools [pickaxe|shovel|axe|all]");
        }
        return true;
    }

    private boolean giveTools(Player target, String arg) {
        List<String> types = arg.equals("all") ? List.of("pickaxe", "shovel", "axe") : List.of(arg);

        List<ItemStack> items = new ArrayList<>();
        for (String type : types) {
            ItemStack tool = createTool(type);
            if (tool == null) return false;
            items.add(tool);
        }

        for (ItemStack tool : items) {
            Map<Integer, ItemStack> leftover = target.getInventory().addItem(tool);
            leftover.values().forEach(i -> target.getWorld().dropItemNaturally(target.getLocation(), i));
        }
        target.sendMessage(ChatColor.GOLD + "\u2605 Du hast deine Star Tools erhalten!");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> tools = List.of("pickaxe", "shovel", "axe", "all");
        List<String> out = new ArrayList<>();

        if (args.length == 1) {
            for (String s : List.of("pickaxe", "shovel", "axe", "all", "give")) {
                if (s.startsWith(args[0].toLowerCase())) out.add(s);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) out.add(p.getName());
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            for (String s : tools) {
                if (s.startsWith(args[2].toLowerCase())) out.add(s);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Block-Abbau
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (busy.contains(player.getUniqueId())) return; // eigene Folge-Events ignorieren

        ItemStack tool = player.getInventory().getItemInMainHand();
        String type = getToolType(tool);
        if (type == null) return;

        Block origin = event.getBlock();
        Material originType = origin.getType();

        switch (type) {
            case "pickaxe" -> {
                Predicate<Material> p = Tag.MINEABLE_PICKAXE::isTagged;
                if (!p.test(originType)) return;
                breakArea(player, origin, tool, p);
            }
            case "shovel" -> {
                Predicate<Material> p = m -> m == Material.SAND || m == Material.RED_SAND || m == Material.GRAVEL;
                if (!p.test(originType)) return;
                breakArea(player, origin, tool, p);
            }
            case "axe" -> {
                if (!Tag.LOGS.isTagged(originType)) return;
                fellTree(player, origin, tool);
            }
        }
    }

    /** Baut eine 3x3 Fläche (senkrecht zur angeklickten Seite) ab. */
    private void breakArea(Player player, Block origin, ItemStack tool, Predicate<Material> filter) {
        BlockFace face = getFace(player, origin);

        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                if (a == 0 && b == 0) continue;

                Block target;
                if (face.getModX() != 0) {
                    target = origin.getRelative(0, a, b);
                } else if (face.getModY() != 0) {
                    target = origin.getRelative(a, 0, b);
                } else {
                    target = origin.getRelative(a, b, 0);
                }
                breakExtra(player, target, tool, filter);
            }
        }
    }

    /** Fällt den gesamten Baum, in dem der Block steht. */
    private void fellTree(Player player, Block origin, ItemStack tool) {
        Set<Block> logs = new LinkedHashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        logs.add(origin);
        queue.add(origin);
        boolean hasLeaves = false;

        while (!queue.isEmpty() && logs.size() < MAX_LOGS) {
            Block cur = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Block n = cur.getRelative(dx, dy, dz);
                        if (logs.contains(n)) continue;
                        if (Math.abs(n.getX() - origin.getX()) > MAX_RADIUS
                                || Math.abs(n.getZ() - origin.getZ()) > MAX_RADIUS) continue;

                        Material m = n.getType();
                        if (Tag.LOGS.isTagged(m)) {
                            logs.add(n);
                            queue.add(n);
                        } else if (Tag.LEAVES.isTagged(m)) {
                            hasLeaves = true;
                        }
                    }
                }
            }
        }

        // Schutz: Nur echte Bäume fällen (mit Blättern), keine gebauten Holzhäuser
        if (!hasLeaves) return;

        logs.remove(origin); // der Startblock wird vom normalen Event abgebaut
        for (Block log : logs) {
            breakExtra(player, log, tool, Tag.LOGS::isTagged);
        }
    }

    /** Baut einen zusätzlichen Block ab und respektiert Schutz-Plugins (BlockBreakEvent). */
    private void breakExtra(Player player, Block block, ItemStack tool, Predicate<Material> filter) {
        Material type = block.getType();
        if (type.isAir() || !filter.test(type)) return;
        if (type.getHardness() < 0) return; // Bedrock etc.

        BlockBreakEvent ev = new BlockBreakEvent(block, player);
        busy.add(player.getUniqueId());
        try {
            Bukkit.getPluginManager().callEvent(ev);
        } finally {
            busy.remove(player.getUniqueId());
        }
        if (ev.isCancelled()) return;

        if (player.getGameMode() == GameMode.CREATIVE || !ev.isDropItems()) {
            block.setType(Material.AIR);
        } else {
            block.breakNaturally(tool); // nutzt Fortune 100 beim Shovel
        }
    }

    /** Ermittelt die Seite des Blocks, auf die der Spieler schaut. */
    private BlockFace getFace(Player player, Block origin) {
        RayTraceResult r = player.rayTraceBlocks(7.0);
        if (r != null && origin.equals(r.getHitBlock()) && r.getHitBlockFace() != null) {
            return r.getHitBlockFace();
        }
        float pitch = player.getLocation().getPitch();
        if (pitch > 45) return BlockFace.UP;
        if (pitch < -45) return BlockFace.DOWN;
        return player.getFacing().getOppositeFace();
    }
}
