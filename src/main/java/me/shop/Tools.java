package me.shop;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Gems and the five timed gem tools. */
final class Tools implements Listener, CommandExecutor {
    enum Tool {
        DRILL(Material.NETHERITE_PICKAXE, "§c", "GEM DRILL", 2500, 4, "Mines a 3x3x3 area at", "once and lasts 4 days"),
        SELL_AXE(Material.NETHERITE_AXE, "§c", "GEM SELL AXE", 2500, 4, "Mine a chest to sell its", "contents and lasts 4 days"),
        CHOPPER(Material.NETHERITE_AXE, "§c", "GEM TREE CHOPPER", 2500, 4, "Fells whole trees at", "once and lasts 4 days"),
        POTION(Material.POTION, "§5", "GEM MINE POTION", 5000, 2, "Haste VIII + Speed IV for 30", "minutes and lasts 2 days"),
        BOOSTER(Material.POTION, "§c", "GEM BOOSTER", 7500, 4, "Drink for 4X gems over", "24 hours and lasts 4 days");

        final Material mat; final String color, title, line1, line2; final long price; final int days;
        Tool(Material mat, String color, String title, long price, int days, String line1, String line2) {
            this.mat = mat; this.color = color; this.title = title; this.price = price;
            this.days = days; this.line1 = line1; this.line2 = line2;
        }
    }

    private final ShopPlugin pl;
    private final NamespacedKey idKey, expiryKey;
    private final Set<UUID> busy = new HashSet<>(); // stops extra breaks from chaining

    Tools(ShopPlugin pl) {
        this.pl = pl;
        idKey = new NamespacedKey(pl, "tool");
        expiryKey = new NamespacedKey(pl, "expires");
    }

    void enable() {
        pl.getServer().getPluginManager().registerEvents(this, pl);
        pl.getCommand("gems").setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(pl, () -> Bukkit.getOnlinePlayers().forEach(this::sweep), 200, 200);
    }

    // ---------- gems ----------
    long gems(Player p) { return pl.data.getLong(pl.key(p, "gems")); }
    private void setGems(Player p, long n) { pl.data.set(pl.key(p, "gems"), n); pl.save(); }
    /** Gems earned by playing; the booster multiplies these. */
    void earn(Player p, long n) {
        boolean boosted = pl.data.getLong(pl.key(p, "boost")) > System.currentTimeMillis();
        setGems(p, gems(p) + (boosted ? n * 4 : n));
    }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 3 && a[0].equalsIgnoreCase("give") && s.hasPermission("shop.admin")) {
            Player t = Bukkit.getPlayerExact(a[1]);
            try {
                long n = Long.parseLong(a[2]);
                if (t == null) s.sendMessage("§cThat player isn't online.");
                else { setGems(t, Math.max(0, gems(t) + n)); s.sendMessage("§a" + t.getName() + " now has " + gems(t) + " Gems."); }
            } catch (NumberFormatException e) { s.sendMessage("§cThat isn't a whole number."); }
        } else if (s instanceof Player p) p.sendMessage("§cGems: §f" + gems(p));
        return true;
    }

    // ---------- buying ----------
    ItemStack icon(Tool t) {
        ItemStack it = new ItemStack(t.mat);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(t.color + "§l" + t.title);
        m.setLore(List.of("§7Description", "", t.color + "Information:", "§f" + t.line1, "§f" + t.line2, "",
                t.color + "▷ §fBuy Price: " + t.color + ShopPlugin.money(t.price) + " Gems", "", "§e▷ §e§l§nCLICK§e To Buy!"));
        if (m instanceof PotionMeta pm) pm.setColor(t == Tool.POTION ? Color.PURPLE : Color.BLUE);
        it.setItemMeta(m);
        return it;
    }

    void buy(Player p, Tool t) {
        if (p.getInventory().firstEmpty() < 0) { p.sendMessage("§cNot enough inventory space."); return; }
        if (gems(p) < t.price) { p.sendMessage("§cNot enough Gems."); return; }
        setGems(p, gems(p) - t.price);
        long expires = System.currentTimeMillis() + t.days * 86_400_000L;
        ItemStack it = icon(t);
        ItemMeta m = it.getItemMeta();
        m.setLore(List.of(t.color + "Information:", "§f" + t.line1, "§f" + t.line2, "",
                "§7Expires: " + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(expires))));
        m.setUnbreakable(true);
        m.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, t.name());
        m.getPersistentDataContainer().set(expiryKey, PersistentDataType.LONG, expires);
        it.setItemMeta(m);
        p.getInventory().addItem(it);
        p.sendMessage("§aBought " + t.title + ".");
    }

    int owned(Player p) {
        Set<Tool> found = new HashSet<>();
        for (ItemStack it : p.getInventory().getContents()) {
            Tool t = tool(it);
            if (t != null) found.add(t);
        }
        return found.size();
    }

    // ---------- expiry ----------
    private Tool tool(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
        return id == null ? null : Tool.valueOf(id);
    }

    private boolean expired(ItemStack it) {
        return tool(it) != null && it.getItemMeta().getPersistentDataContainer()
                .getOrDefault(expiryKey, PersistentDataType.LONG, 0L) < System.currentTimeMillis();
    }

    private void sweep(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++)
            if (expired(inv.getItem(i))) { inv.setItem(i, null); p.sendMessage("§cOne of your gem tools expired."); }
    }

    // ---------- potions ----------
    @EventHandler(ignoreCancelled = true) public void onDrink(PlayerItemConsumeEvent e) {
        Tool t = tool(e.getItem());
        if (t == null) return;
        Player p = e.getPlayer();
        if (expired(e.getItem())) {
            e.setCancelled(true);
            Bukkit.getScheduler().runTask(pl, () -> sweep(p));
        } else if (t == Tool.POTION) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 36000, 7));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 36000, 3));
        } else if (t == Tool.BOOSTER) {
            pl.data.set(pl.key(p, "boost"), System.currentTimeMillis() + 86_400_000L);
            pl.save();
            p.sendMessage("§a4X Gems for 24 hours.");
        }
    }

    @EventHandler public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && expired(p.getInventory().getItemInMainHand())) {
            e.setCancelled(true);
            sweep(p);
        }
    }

    // ---------- tools ----------
    // HIGHEST + ignoreCancelled: protection plugins get to refuse first
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        Tool t = tool(hand);
        if (t == null) return;
        if (expired(hand)) { e.setCancelled(true); sweep(p); return; }
        if (busy.contains(p.getUniqueId())) return;
        Block b = e.getBlock();
        if (t == Tool.SELL_AXE && b.getState() instanceof Chest chest) {
            e.setCancelled(true); // the chest stays, only its contents are sold
            sell(p, chest.getInventory());
            return;
        }
        List<Block> extra = new ArrayList<>();
        if (t == Tool.DRILL) {
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
                Block n = b.getRelative(x, y, z);
                if (!n.equals(b) && !n.isEmpty() && !n.isLiquid() && n.getType().getHardness() >= 0
                        && !(n.getState() instanceof TileState)) extra.add(n);
            }
        } else if (t == Tool.CHOPPER && Tag.LOGS.isTagged(b.getType())) extra = tree(b);
        if (extra.isEmpty()) return;
        List<Block> targets = extra;
        busy.add(p.getUniqueId());
        try { targets.forEach(p::breakBlock); } finally { busy.remove(p.getUniqueId()); }
    }

    /** Connected logs, only if natural leaves touch them, so log houses are left alone. */
    private List<Block> tree(Block start) {
        List<Block> logs = new ArrayList<>();
        Set<Block> seen = new HashSet<>(Set.of(start));
        Deque<Block> queue = new ArrayDeque<>(List.of(start));
        boolean natural = false;
        while (!queue.isEmpty() && logs.size() < 128) {
            Block b = queue.poll();
            logs.add(b);
            for (int x = -1; x <= 1; x++) for (int y = 0; y <= 1; y++) for (int z = -1; z <= 1; z++) {
                Block n = b.getRelative(x, y, z);
                if (n.getBlockData() instanceof Leaves l && !l.isPersistent()) natural = true;
                if (n.getType() == start.getType() && seen.add(n)) queue.add(n);
            }
        }
        logs.remove(start);
        return natural ? logs : new ArrayList<>();
    }

    private void sell(Player p, Inventory inv) {
        double total = 0, rate = pl.getConfig().getDouble("sell-rate", 0.04);
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            // named, enchanted or filled items are never sold
            if (it == null || it.hasItemMeta()) continue;
            double price = pl.getConfig().getDouble("prices." + it.getType().name(), 0);
            if (price <= 0) continue;
            total += price * rate * it.getAmount();
            inv.setItem(i, null);
        }
        if (total > 0) pl.setMoney(p, pl.money(p) + total);
        p.sendMessage(total > 0 ? "§aSold for $" + ShopPlugin.money(total) + "." : "§cNothing in there to sell.");
    }
}
