package me.shop;

import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.scoreboard.*;

/** Economy, scoreboard, teleports and teams. */
final class Core implements CommandExecutor, Listener {
    private final ShopPlugin pl;
    private final Map<UUID, UUID> tpa = new HashMap<>();      // target -> requester
    private final Map<UUID, Long> tpaTime = new HashMap<>();
    private final Map<UUID, String> invites = new HashMap<>();

    Core(ShopPlugin pl) { this.pl = pl; }

    void enable() {
        for (String c : List.of("balance", "pay", "eco", "spawn", "setspawn", "home", "sethome", "delhome",
                "tpa", "tpaccept", "tpdeny", "team", "crates"))
            pl.getCommand(c).setExecutor(this);
        pl.getServer().getPluginManager().registerEvents(this, pl);
        Bukkit.getScheduler().runTaskTimer(pl, () -> Bukkit.getOnlinePlayers().forEach(this::board), 20, 20);
        Bukkit.getScheduler().runTaskTimer(pl, () -> Bukkit.getOnlinePlayers().forEach(p -> {
                pl.setShards(p, pl.shards(p) + pl.getConfig().getLong("playtime-shards", 25));
                pl.tools.earn(p, pl.getConfig().getLong("playtime-gems", 25));
            }), 12000, 12000);
    }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) { s.sendMessage("Players only."); return true; }
        switch (cmd.getName()) {
            case "balance" -> p.sendMessage("§aMoney: §f$" + ShopPlugin.money(pl.money(p)) + "  §dShards: §f" + pl.shards(p) + "  §cGems: §f" + pl.tools.gems(p));
            case "pay" -> pay(p, a);
            case "eco" -> eco(p, a);
            case "crates" -> pl.crates(p);
            case "setspawn" -> { pl.data.set("spawn", p.getLocation()); pl.save(); p.sendMessage("§aSpawn set."); }
            case "spawn" -> teleport(p, pl.data.getLocation("spawn"), "§cSpawn isn't set.");
            case "sethome" -> {
                String n = home(a);
                var sec = pl.data.getConfigurationSection(pl.key(p, "homes"));
                int max = pl.getConfig().getInt("max-homes", 3);
                if (sec != null && !sec.contains(n) && sec.getKeys(false).size() >= max) p.sendMessage("§cYou can only have " + max + " homes.");
                else { pl.data.set(pl.key(p, "homes." + n), p.getLocation()); pl.save(); p.sendMessage("§aHome '" + n + "' set."); }
            }
            case "home" -> teleport(p, pl.data.getLocation(pl.key(p, "homes." + home(a))), "§cNo home with that name.");
            case "delhome" -> { pl.data.set(pl.key(p, "homes." + home(a)), null); pl.save(); p.sendMessage("§aHome deleted."); }
            case "tpa" -> {
                Player t = a.length == 1 ? Bukkit.getPlayerExact(a[0]) : null;
                if (t == null || t == p) { p.sendMessage("§cUse /tpa <online player>."); break; }
                tpa.put(t.getUniqueId(), p.getUniqueId());
                tpaTime.put(t.getUniqueId(), System.currentTimeMillis());
                p.sendMessage("§aRequest sent.");
                t.sendMessage("§e" + p.getName() + " wants to teleport to you. §a/tpaccept §cor /tpdeny §7(60s)");
            }
            case "tpaccept", "tpdeny" -> {
                UUID from = tpa.remove(p.getUniqueId());
                Player r = from == null ? null : Bukkit.getPlayer(from);
                if (r == null || System.currentTimeMillis() - tpaTime.getOrDefault(p.getUniqueId(), 0L) > 60000) p.sendMessage("§cNo pending request.");
                else if (cmd.getName().equals("tpaccept")) teleport(r, p.getLocation(), "");
                else r.sendMessage("§cTeleport request denied.");
            }
            case "team" -> team(p, a);
        }
        return true;
    }

    // Home names are limited so they can't break the data file.
    private static String home(String[] a) {
        String n = a.length > 0 ? a[0].toLowerCase() : "home";
        return n.matches("[a-z0-9_]{1,16}") ? n : "home";
    }

    /** 3 second warmup, cancelled by moving. */
    private void teleport(Player p, Location to, String missing) {
        if (to == null) { p.sendMessage(missing); return; }
        Location from = p.getLocation().clone();
        p.sendMessage("§eTeleporting in 3 seconds. Don't move.");
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            if (!p.isOnline() || p.isDead()) return;
            if (p.getWorld() != from.getWorld() || p.getLocation().distanceSquared(from) > 0.25) p.sendMessage("§cTeleport cancelled.");
            else p.teleport(to);
        }, 60);
    }

    // ---------- economy ----------
    private void pay(Player p, String[] a) {
        Player t = a.length == 2 ? Bukkit.getPlayerExact(a[0]) : null;
        double n = a.length == 2 ? number(a[1]) : -1;
        if (t == null || t == p || n < 1) p.sendMessage("§cUse /pay <online player> <amount>.");
        else if (pl.money(p) < n) p.sendMessage("§cYou don't have that much.");
        else {
            pl.setMoney(p, pl.money(p) - n);
            pl.setMoney(t, pl.money(t) + n);
            p.sendMessage("§aYou paid " + t.getName() + " $" + ShopPlugin.money(n) + ".");
            t.sendMessage("§a" + p.getName() + " paid you $" + ShopPlugin.money(n) + ".");
        }
    }

    private void eco(Player p, String[] a) {
        Player t = a.length == 3 && a[0].equalsIgnoreCase("give") ? Bukkit.getPlayerExact(a[1]) : null;
        double n = a.length == 3 ? number(a[2]) : -1;
        if (t == null || n < 0) p.sendMessage("§cUse /eco give <online player> <amount>.");
        else { pl.setMoney(t, pl.money(t) + n); p.sendMessage("§aDone."); }
    }

    private static double number(String s) {
        try {
            double d = Double.parseDouble(s);
            return Double.isFinite(d) ? Math.floor(d) : -1;
        } catch (NumberFormatException e) { return -1; }
    }

    // ---------- teams ----------
    private String teamOf(UUID id) { return pl.data.getString(id + ".team"); }

    private void tell(String team, String msg) {
        for (Player o : Bukkit.getOnlinePlayers()) if (team.equals(teamOf(o.getUniqueId()))) o.sendMessage(msg);
    }

    private void team(Player p, String[] a) {
        String sub = a.length > 0 ? a[0].toLowerCase() : "";
        String arg = a.length > 1 ? a[1] : "";
        String mine = teamOf(p.getUniqueId());
        boolean owner = mine != null && p.getUniqueId().toString().equals(pl.data.getString("teams." + mine));
        switch (sub) {
            case "create" -> {
                String n = arg.toLowerCase();
                if (mine != null) p.sendMessage("§cLeave your team first.");
                else if (!n.matches("[a-z0-9_]{3,12}")) p.sendMessage("§cNames are 3-12 letters or numbers.");
                else if (pl.data.contains("teams." + n)) p.sendMessage("§cThat name is taken.");
                else {
                    pl.data.set("teams." + n, p.getUniqueId().toString());
                    pl.data.set(pl.key(p, "team"), n);
                    pl.save();
                    p.sendMessage("§aTeam created.");
                }
            }
            case "invite" -> {
                Player t = Bukkit.getPlayerExact(arg);
                if (!owner || t == null || teamOf(t.getUniqueId()) != null) p.sendMessage("§cOwners can invite online players who have no team.");
                else {
                    invites.put(t.getUniqueId(), mine);
                    t.sendMessage("§eYou're invited to " + mine + ". Type /team join " + mine);
                    p.sendMessage("§aInvite sent.");
                }
            }
            case "join" -> {
                String n = arg.toLowerCase();
                if (mine != null || !n.equals(invites.get(p.getUniqueId())) || !pl.data.contains("teams." + n)) p.sendMessage("§cYou can't join that team.");
                else {
                    invites.remove(p.getUniqueId());
                    pl.data.set(pl.key(p, "team"), n);
                    pl.save();
                    tell(n, "§a" + p.getName() + " joined the team.");
                }
            }
            case "leave" -> {
                if (mine == null || owner) p.sendMessage(owner ? "§cOwners use /team disband." : "§cYou're not in a team.");
                else { pl.data.set(pl.key(p, "team"), null); pl.save(); p.sendMessage("§aYou left the team."); }
            }
            case "kick" -> {
                OfflinePlayer t = Bukkit.getOfflinePlayerIfCached(arg);
                if (!owner || t == null || t.getUniqueId().equals(p.getUniqueId()) || !mine.equals(teamOf(t.getUniqueId()))) p.sendMessage("§cYou can't kick that player.");
                else { pl.data.set(t.getUniqueId() + ".team", null); pl.save(); p.sendMessage("§aKicked."); }
            }
            case "disband" -> {
                if (!owner) { p.sendMessage("§cOnly the owner can do that."); return; }
                tell(mine, "§cThe team was disbanded.");
                for (String k : pl.data.getKeys(false))
                    if (mine.equals(pl.data.getString(k + ".team"))) pl.data.set(k + ".team", null);
                pl.data.set("teams." + mine, null);
                invites.values().removeIf(mine::equals);
                pl.save();
            }
            case "chat" -> {
                if (mine == null || a.length < 2) p.sendMessage("§cUse /team chat <message> while in a team.");
                else tell(mine, "§b[Team] " + p.getName() + ": §f" + String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
            }
            default -> p.sendMessage("§e/team create|invite|join|leave|kick|disband|chat" + (mine == null ? "" : " §7(your team: " + mine + ")"));
        }
    }

    @EventHandler public void onHit(EntityDamageByEntityEvent e) {
        var src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player s ? s : e.getDamager();
        if (e.getEntity() instanceof Player v && src instanceof Player d && v != d) {
            String t = teamOf(v.getUniqueId());
            if (t != null && t.equals(teamOf(d.getUniqueId()))) e.setCancelled(true);
        }
    }

    // ---------- kills and scoreboard ----------
    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Player v = e.getEntity(), k = v.getKiller();
        pl.data.set(pl.key(v, "deaths"), pl.data.getInt(pl.key(v, "deaths")) + 1);
        if (k != null && k != v) {
            pl.data.set(pl.key(k, "kills"), pl.data.getInt(pl.key(k, "kills")) + 1);
            // no rewards for killing the same player twice in a row (stops farming)
            if (!v.getUniqueId().toString().equals(pl.data.getString(pl.key(k, "lastkill")))) {
                pl.data.set(pl.key(k, "lastkill"), v.getUniqueId().toString());
                pl.setMoney(k, pl.money(k) + pl.getConfig().getDouble("kill-money", 100));
                pl.setShards(k, pl.shards(k) + pl.getConfig().getLong("kill-shards", 10));
                pl.tools.earn(k, pl.getConfig().getLong("kill-gems", 10));
            }
        }
        pl.save();
    }

    private void board(Player p) {
        Scoreboard sb = p.getScoreboard();
        if (sb.getObjective("core") == null) {
            sb = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective o = sb.registerNewObjective("core", Criteria.DUMMY, "§d§lFLUX CORE");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            for (int i = 0; i < 7; i++) {
                String entry = "§" + i + "§r";
                sb.registerNewTeam("line" + i).addEntry(entry);
                o.getScore(entry).setScore(7 - i);
            }
            p.setScoreboard(sb);
        }
        int mins = p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 1200;
        String team = teamOf(p.getUniqueId());
        String[] lines = {
            "§aMoney: §f$" + ShopPlugin.money(pl.money(p)),
            "§dShards: §f" + pl.shards(p),
            "§4Gems: §f" + pl.tools.gems(p),
            "§cKills: §f" + pl.data.getInt(pl.key(p, "kills")),
            "§6Deaths: §f" + pl.data.getInt(pl.key(p, "deaths")),
            "§ePlaytime: §f" + mins / 1440 + "d " + mins / 60 % 24 + "h " + mins % 60 + "m",
            "§bTeam: §f" + (team == null ? "None" : team)
        };
        for (int i = 0; i < 7; i++) sb.getTeam("line" + i).setPrefix(lines[i]);
    }
}
