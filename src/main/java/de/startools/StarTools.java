package de.startools;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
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

    /** Blöcke, die die Star Shovel im 3x3 Bereich abbaut. */
    private static final Set<Material> SHOVEL_BLOCKS = EnumSet.of(
            Material.SAND, Material.RED_SAND, Material.GRAVEL, Material.SOUL_SAND,
            Material.DIRT, Material.GRASS_BLOCK, Material.COARSE_DIRT, Material.PODZOL,
            Material.ROOTED_DIRT, Material.MYCELIUM);

    /** Auto-Smelt des Star-Multitools: Drop -> Ergebnis. */
    private static final Map<Material, Material> SMELT = new java.util.EnumMap<>(Material.class);

    static {
        SMELT.put(Material.RAW_IRON, Material.IRON_INGOT);
        SMELT.put(Material.RAW_GOLD, Material.GOLD_INGOT);
        SMELT.put(Material.RAW_COPPER, Material.COPPER_INGOT);
        SMELT.put(Material.IRON_ORE, Material.IRON_INGOT);
        SMELT.put(Material.DEEPSLATE_IRON_ORE, Material.IRON_INGOT);
        SMELT.put(Material.GOLD_ORE, Material.GOLD_INGOT);
        SMELT.put(Material.DEEPSLATE_GOLD_ORE, Material.GOLD_INGOT);
        SMELT.put(Material.NETHER_GOLD_ORE, Material.GOLD_INGOT);
        SMELT.put(Material.COPPER_ORE, Material.COPPER_INGOT);
        SMELT.put(Material.DEEPSLATE_COPPER_ORE, Material.COPPER_INGOT);
        SMELT.put(Material.ANCIENT_DEBRIS, Material.NETHERITE_SCRAP);
        SMELT.put(Material.SAND, Material.GLASS);
        SMELT.put(Material.RED_SAND, Material.GLASS);
        SMELT.put(Material.COBBLESTONE, Material.STONE);
        SMELT.put(Material.COBBLED_DEEPSLATE, Material.DEEPSLATE);
    }

    private NamespacedKey toolKey;
    private final Set<UUID> busy = new HashSet<>();
    private Elevators elevators;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        toolKey = new NamespacedKey(this, "star_tool");
        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("startools")).setExecutor(this);
        elevators = new Elevators(this);
        elevators.enable();
        getLogger().info("StarTools aktiviert!");
    }

    @Override
    public void onDisable() {
        if (elevators != null) elevators.disable();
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
        switch (type) {
            case "pickaxe" -> {
                mat = Material.NETHERITE_PICKAXE;
                name = ChatColor.GOLD + "★ Star Pickaxe";
            }
            case "shovel" -> {
                mat = Material.NETHERITE_SHOVEL;
                name = ChatColor.GOLD + "★ Star Shovel";
            }
            case "axe" -> {
                mat = Material.NETHERITE_AXE;
                name = ChatColor.GOLD + "★ Star Axe";
            }
            case "multitool" -> {
                mat = Material.NETHERITE_PICKAXE;
                name = ChatColor.LIGHT_PURPLE + "★ Star-Multitool";
            }
            default -> {
                return null;
            }
        }

        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(loreFor(type));
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);

        Enchantment efficiency = ench("efficiency");
        if (efficiency != null) meta.addEnchant(efficiency, 5, true);

        if (type.equals("shovel")) {
            Enchantment fortune = ench("fortune");
            if (fortune != null) meta.addEnchant(fortune, 100, true);
        }

        if (type.equals("multitool")) {
            Enchantment fortune = ench("fortune");
            if (fortune != null) meta.addEnchant(fortune, 3, true);
        }

        Pack.applyModel(this, meta, "star_" + type);
        meta.getPersistentDataContainer().set(toolKey, PersistentDataType.STRING, type);
        item.setItemMeta(meta);
        return item;
    }

    /** Beschreibung (Lore) der Tools. */
    private List<String> loreFor(String type) {
        List<String> lore = new ArrayList<>();
        lore.add("§7Ein Werkzeug aus den Sternen.");
        lore.add(" ");
        switch (type) {
            case "pickaxe" -> lore.add("§e▸ §f3x3 Abbau §7(Steine, Erze & mehr)");
            case "shovel" -> {
                lore.add("§e▸ §f3x3 Abbau §7(Sand, Kies, Erde, Soul Sand)");
                lore.add("§e▸ §fGlück 100");
            }
            case "axe" -> lore.add("§e▸ §fFällt den ganzen Baum");
            case "multitool" -> {
                lore.add("§d▸ §fAlle Tools in einem §7(Spitzhacke, Schaufel, Axt)");
                lore.add("§e▸ §f3x3 Abbau §7(Steine, Erze, Sand, Erde ...)");
                lore.add("§e▸ §fFällt den ganzen Baum");
                lore.add("§6▸ §fAuto-Smelt §7(Erze, Sand, Cobblestone)");
                lore.add("§e▸ §fGlück 3");
            }
            default -> { }
        }
        lore.add("§e▸ §fTelekinese §7(Drops landen im Inventar)");
        lore.add("§e▸ §fUnzerstörbar");
        return lore;
    }

    private String getToolType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(toolKey, PersistentDataType.STRING);
    }

    // ------------------------------------------------------------------
    // Command: /startools [pickaxe|shovel|axe|multitool|all]
    //          /startools give <Spieler> <pickaxe|shovel|axe|multitool|all>  (auch Konsole)
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("startools.give")) {
            sender.sendMessage(ChatColor.RED + "Dazu hast du keine Berechtigung.");
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("give")) {
            if (args.length < 3) {
                sender.sendMessage(ChatColor.RED + "Benutzung: /startools give <Spieler> <pickaxe|shovel|axe|multitool|all>");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(ChatColor.RED + "Spieler nicht gefunden: " + args[1]);
                return true;
            }
            if (!giveTools(target, args[2].toLowerCase())) {
                sender.sendMessage(ChatColor.RED + "Unbekanntes Tool. Nutze pickaxe, shovel, axe, multitool, aufzug oder all.");
                return true;
            }
            sender.sendMessage(ChatColor.GREEN + "Star Tools an " + target.getName() + " gegeben.");
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Konsole: /startools give <Spieler> <pickaxe|shovel|axe|multitool|all>");
            return true;
        }

        String arg = args.length > 0 ? args[0].toLowerCase() : "all";
        if (!giveTools(player, arg)) {
            player.sendMessage(ChatColor.RED + "Benutzung: /startools [pickaxe|shovel|axe|multitool|all]");
        }
        return true;
    }

    private boolean giveTools(Player target, String arg) {
        if (arg.equals("aufzug") || arg.equals("elevator")) {
            Map<Integer, ItemStack> leftover = target.getInventory().addItem(elevators.item(2));
            leftover.values().forEach(i -> target.getWorld().dropItemNaturally(target.getLocation(), i));
            target.sendMessage(ChatColor.LIGHT_PURPLE + "\u2605 Du hast 2 Star-Aufz\u00fcge erhalten!");
            return true;
        }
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
        List<String> tools = List.of("pickaxe", "shovel", "axe", "multitool", "aufzug", "all");
        List<String> out = new ArrayList<>();

        if (args.length == 1) {
            for (String s : List.of("pickaxe", "shovel", "axe", "multitool", "aufzug", "all", "give")) {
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

    /** Das Multitool ist eine Spitzhacke, soll aber Erde, Sand und Holz genauso schnell abbauen. */
    @EventHandler(ignoreCancelled = true)
    public void onDamage(BlockDamageEvent event) {
        if (!"multitool".equals(getToolType(event.getItemInHand()))) return;
        Material m = event.getBlock().getType();
        if (SHOVEL_BLOCKS.contains(m) || Tag.LOGS.isTagged(m)) event.setInstaBreak(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (busy.contains(player.getUniqueId())) return; // eigene Folge-Events ignorieren

        ItemStack tool = player.getInventory().getItemInMainHand();
        String type = getToolType(tool);
        if (type == null) return;

        Block origin = event.getBlock();
        Material originType = origin.getType();

        // Telekinese: Drops und XP landen direkt beim Spieler
        giveMainDrops(event, player, tool);

        switch (type) {
            case "pickaxe" -> {
                Predicate<Material> p = Tag.MINEABLE_PICKAXE::isTagged;
                if (!p.test(originType)) return;
                breakArea(player, origin, tool, p);
            }
            case "shovel" -> {
                Predicate<Material> p = SHOVEL_BLOCKS::contains;
                if (!p.test(originType)) return;
                breakArea(player, origin, tool, p);
            }
            case "axe" -> {
                if (!Tag.LOGS.isTagged(originType)) return;
                fellTree(player, origin, tool);
            }
            case "multitool" -> {
                if (SHOVEL_BLOCKS.contains(originType)) {
                    breakArea(player, origin, tool, SHOVEL_BLOCKS::contains);
                } else if (Tag.LOGS.isTagged(originType)) {
                    fellTree(player, origin, tool);
                } else if (Tag.MINEABLE_PICKAXE.isTagged(originType)) {
                    breakArea(player, origin, tool, Tag.MINEABLE_PICKAXE::isTagged);
                }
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
                breakExtra(player, target, tool, filter, true);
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
            breakExtra(player, log, tool, Tag.LOGS::isTagged, false);
        }
    }

    /** Baut einen zusätzlichen Block ab und respektiert Schutz-Plugins (BlockBreakEvent). */
    private void breakExtra(Player player, Block block, ItemStack tool, Predicate<Material> filter, boolean sound) {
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
        } else if (block.getState() instanceof TileState) {
            block.breakNaturally(tool); // Kisten, Öfen usw. normal abbauen, damit nichts verloren geht
        } else {
            // Telekinese: Drops direkt ins Inventar (Glück 100 der Shovel wird berücksichtigt)
            Collection<ItemStack> drops = block.getDrops(tool, player);
            Location where = block.getLocation().add(0.5, 0.5, 0.5);
            if (sound) {
                block.getWorld().playSound(where, block.getBlockData().getSoundGroup().getBreakSound(), 0.8f, 0.9f);
            }
            block.setType(Material.AIR);
            for (ItemStack drop : drops) giveOrDrop(player, drop, where);
        }
    }

    /** Telekinese für den Block, den der Spieler direkt abbaut. */
    private void giveMainDrops(BlockBreakEvent event, Player player, ItemStack tool) {
        if (!event.isDropItems() || player.getGameMode() == GameMode.CREATIVE) return;

        Block block = event.getBlock();
        if (block.getState() instanceof TileState) return; // Kisten, Öfen, Shulker usw. normal abbauen

        Collection<ItemStack> drops = block.getDrops(tool, player);
        event.setDropItems(false);

        Location where = block.getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack drop : drops) giveOrDrop(player, drop, where);

        int xp = event.getExpToDrop();
        if (xp > 0) {
            event.setExpToDrop(0);
            player.giveExp(xp);
        }
    }

    private static final NamespacedKey BLACKLIST_KEY = NamespacedKey.fromString("goldrausch:blacklist");

    /** Liest die Blacklist, die das Goldrausch-Plugin im Spieler speichert. */
    private boolean isFiltered(Player player, Material type) {
        if (BLACKLIST_KEY == null) return false;
        String s = player.getPersistentDataContainer().get(BLACKLIST_KEY, PersistentDataType.STRING);
        if (s == null || s.isEmpty()) return false;
        for (String part : s.split(",")) {
            if (part.equals(type.name())) return true;
        }
        return false;
    }

    /** Gibt das Item dem Spieler. Ist das Inventar voll, fällt der Rest auf den Boden. */
    private void giveOrDrop(Player player, ItemStack item, Location where) {
        if (isFiltered(player, item.getType())) return; // Block-Filter aus Goldrausch

        // Auto-Smelt, wenn das Star-Multitool in der Hand ist
        if ("multitool".equals(getToolType(player.getInventory().getItemInMainHand()))) {
            Material smelted = SMELT.get(item.getType());
            if (smelted != null) {
                if (isFiltered(player, smelted)) return;
                item = new ItemStack(smelted, item.getAmount());
                where.getWorld().spawnParticle(org.bukkit.Particle.FLAME, where, 3, 0.2, 0.2, 0.2, 0.01);
            }
        }
        Map<Integer, ItemStack> left = player.getInventory().addItem(item.clone());
        for (ItemStack rest : left.values()) {
            where.getWorld().dropItemNaturally(where, rest);
        }
    }

    /** Aktualisiert die Beschreibung bereits vorhandener Star Tools beim Beitritt. */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        org.bukkit.inventory.PlayerInventory inv = event.getPlayer().getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            String type = getToolType(it);
            if (type == null) continue;
            ItemMeta meta = it.getItemMeta();
            meta.setLore(loreFor(type));
            Pack.applyModel(this, meta, "star_" + type);
            it.setItemMeta(meta);
            inv.setItem(i, it);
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
