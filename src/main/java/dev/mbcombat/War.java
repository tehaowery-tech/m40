package dev.mbcombat;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Система воєн: команди (сторони), підготовка, битва, збір трофеїв, повернення.
 * Усі команди б'ються проти всіх. Керується командою /war (права mbcombat.admin).
 */
public final class War implements CommandExecutor, TabCompleter, Listener {
    private static final String[] KEYWORDS = {"help", "addteam", "deleteteam", "list", "setspawn", "delspawn", "deathpos",
            "endpos", "start", "stop", "status", "color", "ksold", "stats"};
    private static final String[] COLORS = {"RED", "BLUE", "GREEN", "YELLOW", "AQUA", "LIGHT_PURPLE", "GOLD",
            "WHITE", "DARK_GREEN", "DARK_AQUA", "DARK_RED", "DARK_PURPLE", "DARK_BLUE", "GRAY"};

    private enum Phase { IDLE, PREP, BATTLE, POST }

    /** Сторона конфлікту. */
    private static final class WarTeam {
        String name;
        String color;
        final Map<UUID, String> members = new LinkedHashMap<>();
        final TreeMap<Integer, Location> spawns = new TreeMap<>();
        int revives;      // запас відроджень команди (0 = немає)

        Location randomSpawn() {
            if (spawns.isEmpty()) return null;
            List<Location> all = new ArrayList<>(spawns.values());
            return all.get(ThreadLocalRandom.current().nextInt(all.size()));
        }

        WarTeam(String name, String color) {
            this.name = name;
            this.color = color;
        }
    }

    /** Учасник поточної війни. */
    private static final class Member {
        final UUID id;
        final WarTeam team;
        final String name;
        boolean alive = true;
        boolean revived;
        int kills;
        int deaths;
        double damage;
        GameMode prevMode = GameMode.SURVIVAL;

        Member(UUID id, WarTeam team, String name) {
            this.id = id;
            this.team = team;
            this.name = name;
        }
    }

    private final MbCombat plugin;
    private final File file;
    private final Map<String, WarTeam> teams = new LinkedHashMap<>();
    private Location deathPos;
    private Location endPos;

    private Phase phase = Phase.IDLE;
    private int remaining;
    private BukkitTask timer;
    private final Map<UUID, Member> participants = new HashMap<>();
    private final Map<WarTeam, Integer> pool = new HashMap<>();   // відродження, що лишились
    private List<String> lastReport = new ArrayList<>();
    private final Set<UUID> pendingRestore = new HashSet<>();   // не були онлайн у кінці війни
    private BossBar bar;
    private Scoreboard board;
    private Objective objective;
    private final List<String> boardLines = new ArrayList<>();

    public War(MbCombat plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "war.yml");
        load();
    }

    // ===================== збереження =====================

    private void load() {
        teams.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection ts = y.getConfigurationSection("teams");
        if (ts != null) {
            for (String key : ts.getKeys(false)) {
                ConfigurationSection t = ts.getConfigurationSection(key);
                if (t == null) continue;
                WarTeam wt = new WarTeam(t.getString("name", key), t.getString("color", "RED"));
                Location legacy = t.getLocation("spawn");
                if (legacy != null) wt.spawns.put(1, legacy);
                ConfigurationSection sp = t.getConfigurationSection("spawns");
                if (sp != null) {
                    for (String n : sp.getKeys(false)) {
                        Location l = sp.getLocation(n);
                        try {
                            if (l != null) wt.spawns.put(Integer.parseInt(n), l);
                        } catch (NumberFormatException ignored) {
                            // пошкоджений номер
                        }
                    }
                }
                wt.revives = Math.max(0, t.getInt("revives", 0));
                ConfigurationSection ms = t.getConfigurationSection("members");
                if (ms != null) {
                    for (String id : ms.getKeys(false)) {
                        try {
                            wt.members.put(UUID.fromString(id), ms.getString(id, "?"));
                        } catch (IllegalArgumentException ignored) {
                            // пошкоджений запис
                        }
                    }
                }
                teams.put(key, wt);
            }
        }
        deathPos = y.getLocation("deathpos");
        endPos = y.getLocation("endpos");
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (var en : teams.entrySet()) {
            String base = "teams." + en.getKey();
            WarTeam t = en.getValue();
            y.set(base + ".name", t.name);
            y.set(base + ".color", t.color);
            for (var sp : t.spawns.entrySet()) y.set(base + ".spawns." + sp.getKey(), sp.getValue());
            y.set(base + ".revives", t.revives);
            for (var m : t.members.entrySet()) y.set(base + ".members." + m.getKey(), m.getValue());
        }
        y.set("deathpos", deathPos);
        y.set("endpos", endPos);
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Не вдалося зберегти war.yml: " + e.getMessage());
        }
    }

    // ===================== налаштування =====================

    private int cfgInt(String path, int def) {
        return Math.max(1, plugin.getConfig().getInt("war." + path, def));
    }

    private boolean cfgBool(String path, boolean def) {
        return plugin.getConfig().getBoolean("war." + path, def);
    }

    private GameMode deadMode() {
        try {
            return GameMode.valueOf(plugin.getConfig().getString("war.dead-gamemode", "ADVENTURE").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return GameMode.ADVENTURE;
        }
    }

    // ===================== допоміжне =====================

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static boolean isKeyword(String s) {
        for (String k : KEYWORDS) if (k.equalsIgnoreCase(s)) return true;
        return false;
    }

    private ChatColor chat(WarTeam t) {
        try {
            return ChatColor.valueOf(t.color);
        } catch (IllegalArgumentException e) {
            return ChatColor.WHITE;
        }
    }

    private NamedTextColor text(WarTeam t) {
        NamedTextColor c = NamedTextColor.NAMES.value(t.color.toLowerCase(Locale.ROOT));
        return c == null ? NamedTextColor.WHITE : c;
    }

    private String colored(WarTeam t) {
        return chat(t) + t.name + ChatColor.RESET;
    }

    private static String fmtTime(int sec) {
        return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
    }

    /** Розбиває аргументи на токени з урахуванням лапок: /war "Червоні воїни" add Steve. */
    private static List<String> tokens(String[] args) {
        String s = String.join(" ", args);
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        boolean had = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                quoted = !quoted;
                had = true;
            } else if (c == ' ' && !quoted) {
                if (had || cur.length() > 0) out.add(cur.toString());
                cur.setLength(0);
                had = false;
            } else {
                cur.append(c);
            }
        }
        if (had || cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private WarTeam team(String name) {
        return name == null ? null : teams.get(key(name));
    }

    private boolean running() {
        return phase != Phase.IDLE;
    }

    private static String fmtLoc(Location l) {
        if (l == null || l.getWorld() == null) return "§cне задано";
        return "§f" + l.getWorld().getName() + " " + Math.round(l.getX()) + " " + Math.round(l.getY()) + " " + Math.round(l.getZ());
    }

    private Location spread(Location base) {
        double r = Math.max(0.0, plugin.getConfig().getDouble("war.spawn-spread", 1.5));
        if (r <= 0.0) return base.clone();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        return base.clone().add((rnd.nextDouble() * 2 - 1) * r, 0, (rnd.nextDouble() * 2 - 1) * r);
    }

    // ===================== команди =====================

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("mbcombat.admin")) {
            sender.sendMessage("§cНемає прав.");
            return true;
        }
        List<String> t = tokens(args);
        if (t.isEmpty() || t.get(0).equalsIgnoreCase("help")) {
            help(sender);
            return true;
        }
        String k = t.get(0).toLowerCase(Locale.ROOT);
        if (isKeyword(k)) {
            subCommand(sender, k, t);
        } else {
            teamCommand(sender, t);
        }
        return true;
    }

    private void help(CommandSender s) {
        s.sendMessage("§6=== Війни (/war) ===");
        s.sendMessage("§e/war addteam \"назва\" §7- створити команду (сторону)");
        s.sendMessage("§e/war deleteteam \"назва\" §7- видалити команду");
        s.sendMessage("§e/war list §7- список команд");
        s.sendMessage("§e/war \"назва\" add \"нік\" §7- додати гравця в команду");
        s.sendMessage("§e/war \"назва\" remove \"нік\" §7- прибрати гравця з команди");
        s.sendMessage("§e/war \"назва\" list §7- гравці команди");
        s.sendMessage("§e/war color \"назва\" <колір> §7- колір команди (" + String.join(", ", COLORS).toLowerCase(Locale.ROOT) + ")");
        s.sendMessage("§e/war setspawn \"назва\" [номер] §7- додати спавн команди (де ви стоїте); спавнів може бути кілька, місце вибирається випадково");
        s.sendMessage("§e/war delspawn \"назва\" <номер|all> §7- видалити спавн");
        s.sendMessage("§e/war ksold \"назва\" <кількість> §7- запас відроджень команди (0 = немає)");
        s.sendMessage("§e/war stats §7- повторно показати підсумки останньої битви");
        s.sendMessage("§e/war deathpos §7- місце очікування померлих");
        s.sendMessage("§e/war endpos §7- місце після закінчення війни");
        s.sendMessage("§e/war start §7- почати (підготовка, битва, збір трофеїв)");
        s.sendMessage("§e/war stop §7- негайно зупинити війну");
        s.sendMessage("§e/war status §7- стан війни та налаштування");
        s.sendMessage("§7Час підготовки, битви й збору налаштовується в config.yml (секція war).");
    }

    private void subCommand(CommandSender sender, String k, List<String> t) {
        switch (k) {
            case "list" -> list(sender);
            case "status" -> status(sender);
            case "stop" -> {
                if (!running()) {
                    sender.sendMessage("§cВійна не йде.");
                    return;
                }
                finish(true);
                sender.sendMessage("§aВійну зупинено.");
            }
            case "start" -> start(sender);
            case "addteam" -> {
                if (guard(sender)) return;
                if (t.size() < 2) {
                    sender.sendMessage("§cВикористання: /war addteam \"назва\"");
                    return;
                }
                String name = t.get(1).trim();
                if (name.isEmpty() || name.length() > 24) {
                    sender.sendMessage("§cНазва має бути від 1 до 24 символів.");
                    return;
                }
                if (isKeyword(name)) {
                    sender.sendMessage("§cЦя назва зарезервована командою.");
                    return;
                }
                if (team(name) != null) {
                    sender.sendMessage("§cТака команда вже є.");
                    return;
                }
                String color = COLORS[teams.size() % COLORS.length];
                teams.put(key(name), new WarTeam(name, color));
                save();
                sender.sendMessage("§aКоманду створено: " + ChatColor.valueOf(color) + name
                        + "§a. Додайте гравців: §f/war \"" + name + "\" add нік");
            }
            case "deleteteam" -> {
                if (guard(sender)) return;
                WarTeam wt = t.size() < 2 ? null : team(t.get(1));
                if (wt == null) {
                    sender.sendMessage("§cКоманду не знайдено. Використання: /war deleteteam \"назва\"");
                    return;
                }
                teams.remove(key(wt.name));
                save();
                sender.sendMessage("§aКоманду видалено: §f" + wt.name);
            }
            case "color" -> {
                if (guard(sender)) return;
                WarTeam wt = t.size() < 2 ? null : team(t.get(1));
                if (wt == null || t.size() < 3) {
                    sender.sendMessage("§cВикористання: /war color \"назва\" <колір>");
                    return;
                }
                String c = t.get(2).toUpperCase(Locale.ROOT);
                boolean ok = false;
                for (String s : COLORS) if (s.equals(c)) ok = true;
                if (!ok) {
                    sender.sendMessage("§cКолір має бути одним з: §f" + String.join(", ", COLORS).toLowerCase(Locale.ROOT));
                    return;
                }
                wt.color = c;
                save();
                sender.sendMessage("§aКолір змінено: " + colored(wt));
            }
            case "setspawn" -> {
                if (guard(sender) || !(sender instanceof Player p)) {
                    if (!(sender instanceof Player)) sender.sendMessage("§cЦю команду виконує лише гравець.");
                    return;
                }
                WarTeam wt = t.size() < 2 ? null : team(t.get(1));
                if (wt == null) {
                    sender.sendMessage("§cВикористання: /war setspawn \"назва команди\"");
                    return;
                }
                int num = wt.spawns.isEmpty() ? 1 : wt.spawns.lastKey() + 1;
                if (t.size() >= 3) {
                    try {
                        num = Integer.parseInt(t.get(2));
                    } catch (NumberFormatException ex) {
                        sender.sendMessage("§cНомер спавну має бути числом.");
                        return;
                    }
                }
                if (num < 1 || num > 99) {
                    sender.sendMessage("§cНомер спавну від 1 до 99.");
                    return;
                }
                boolean replaced = wt.spawns.containsKey(num);
                wt.spawns.put(num, p.getLocation());
                save();
                sender.sendMessage("§aСпавн №" + num + " команди " + colored(wt) + (replaced ? "§a оновлено: " : "§a задано: ")
                        + fmtLoc(p.getLocation()) + "§a. Усього спавнів: §f" + wt.spawns.size());
            }
            case "delspawn" -> {
                if (guard(sender)) return;
                WarTeam wt = t.size() < 2 ? null : team(t.get(1));
                if (wt == null || t.size() < 3) {
                    sender.sendMessage("§cВикористання: /war delspawn \"назва\" <номер|all>");
                    return;
                }
                if (t.get(2).equalsIgnoreCase("all")) {
                    wt.spawns.clear();
                    save();
                    sender.sendMessage("§aУсі спавни команди " + colored(wt) + "§a видалено.");
                    return;
                }
                try {
                    int num = Integer.parseInt(t.get(2));
                    if (wt.spawns.remove(num) == null) {
                        sender.sendMessage("§cСпавну з таким номером немає. Є: §f" + wt.spawns.keySet());
                        return;
                    }
                    save();
                    sender.sendMessage("§aСпавн №" + num + " команди " + colored(wt) + "§a видалено. Лишилось: §f" + wt.spawns.size());
                } catch (NumberFormatException ex) {
                    sender.sendMessage("§cНомер спавну має бути числом або all.");
                }
            }
            case "ksold" -> {
                if (guard(sender)) return;
                WarTeam wt = t.size() < 2 ? null : team(t.get(1));
                if (wt == null || t.size() < 3) {
                    sender.sendMessage("§cВикористання: /war ksold \"назва\" <кількість відроджень>");
                    return;
                }
                try {
                    int n = Integer.parseInt(t.get(2));
                    if (n < 0 || n > 100000) throw new NumberFormatException();
                    wt.revives = n;
                    save();
                    sender.sendMessage("§aЗапас відроджень команди " + colored(wt) + "§a: §f" + n
                            + (n == 0 ? " §7(без відроджень)" : ""));
                } catch (NumberFormatException ex) {
                    sender.sendMessage("§cКількість має бути цілим числом від 0.");
                }
            }
            case "stats" -> {
                if (lastReport.isEmpty()) {
                    sender.sendMessage("§7Підсумків ще немає: жодної битви не завершено.");
                } else {
                    for (String line : lastReport) sender.sendMessage(line);
                }
            }
            case "deathpos", "endpos" -> {
                if (guard(sender)) return;
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("§cЦю команду виконує лише гравець.");
                    return;
                }
                if (k.equals("deathpos")) {
                    deathPos = p.getLocation();
                    sender.sendMessage("§aМісце очікування померлих задано: " + fmtLoc(deathPos));
                } else {
                    endPos = p.getLocation();
                    sender.sendMessage("§aМісце кінця бою задано: " + fmtLoc(endPos));
                }
                save();
            }
            default -> help(sender);
        }
    }

    /** true, якщо війна йде і зміни заборонені. */
    private boolean guard(CommandSender s) {
        if (running()) {
            s.sendMessage("§cПід час війни це змінювати не можна. Спочатку §f/war stop§c.");
            return true;
        }
        return false;
    }

    private void teamCommand(CommandSender sender, List<String> t) {
        WarTeam wt = team(t.get(0));
        if (wt == null) {
            sender.sendMessage("§cНевідома підкоманда або команда §f" + t.get(0) + "§c. Довідка: §f/war help");
            return;
        }
        String action = t.size() < 2 ? "list" : t.get(1).toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                sender.sendMessage("§6Команда " + colored(wt) + "§6 (" + wt.members.size() + " гравців), спавнів: §f" + wt.spawns.size()
                        + "§6, відроджень: §f" + wt.revives);
                for (var sp : wt.spawns.entrySet()) sender.sendMessage("§7  спавн №" + sp.getKey() + ": " + fmtLoc(sp.getValue()));
                if (wt.members.isEmpty()) sender.sendMessage("§7  (порожньо)");
                for (var m : wt.members.entrySet()) {
                    Player on = Bukkit.getPlayer(m.getKey());
                    sender.sendMessage("§7  - §f" + m.getValue() + (on != null ? " §a(онлайн)" : " §8(офлайн)"));
                }
            }
            case "add", "remove" -> {
                if (guard(sender)) return;
                if (t.size() < 3) {
                    sender.sendMessage("§cВикористання: /war \"" + wt.name + "\" " + action + " \"нік\"");
                    return;
                }
                String nick = t.get(2);
                if (action.equals("add")) addMember(sender, wt, nick);
                else removeMember(sender, wt, nick);
            }
            default -> sender.sendMessage("§cДії: add, remove, list. Довідка: §f/war help");
        }
    }

    private void addMember(CommandSender sender, WarTeam wt, String nick) {
        Player on = Bukkit.getPlayerExact(nick);
        OfflinePlayer op = on != null ? on : Bukkit.getOfflinePlayerIfCached(nick);
        if (op == null) {
            sender.sendMessage("§cГравця §f" + nick + "§c не знайдено (він має хоча б раз заходити на сервер).");
            return;
        }
        UUID id = op.getUniqueId();
        String name = op.getName() != null ? op.getName() : nick;
        for (WarTeam other : teams.values()) {
            if (other != wt && other.members.remove(id) != null) {
                sender.sendMessage("§7Гравця §f" + name + "§7 переведено з команди " + colored(other));
            }
        }
        if (wt.members.put(id, name) != null) {
            sender.sendMessage("§eГравець §f" + name + "§e вже в команді.");
            return;
        }
        save();
        sender.sendMessage("§aГравця §f" + name + "§a додано в команду " + colored(wt));
    }

    private void removeMember(CommandSender sender, WarTeam wt, String nick) {
        UUID found = null;
        for (var m : wt.members.entrySet()) if (m.getValue().equalsIgnoreCase(nick)) found = m.getKey();
        if (found == null) {
            sender.sendMessage("§cТакого гравця в команді немає.");
            return;
        }
        String name = wt.members.remove(found);
        save();
        sender.sendMessage("§aГравця §f" + name + "§a видалено з команди " + colored(wt));
    }

    private void list(CommandSender s) {
        if (teams.isEmpty()) {
            s.sendMessage("§7Команд ще немає. Створіть: §f/war addteam \"назва\"");
            return;
        }
        s.sendMessage("§6Команди:");
        for (WarTeam wt : teams.values()) {
            s.sendMessage(" " + colored(wt) + "§7: " + wt.members.size() + " гравців, спавнів: " + wt.spawns.size()
                    + ", відроджень: " + wt.revives);
        }
        s.sendMessage("§6Місце очікування померлих: " + fmtLoc(deathPos));
        s.sendMessage("§6Місце кінця бою: " + fmtLoc(endPos));
    }

    private void status(CommandSender s) {
        if (!running()) {
            s.sendMessage("§7Війни зараз немає.");
            list(s);
            return;
        }
        String ph = switch (phase) {
            case PREP -> "підготовка";
            case BATTLE -> "битва";
            default -> "збір трофеїв";
        };
        s.sendMessage("§6Війна: §f" + ph + "§6, залишилось §f" + fmtTime(remaining));
        for (WarTeam wt : teams.values()) {
            int total = total(wt);
            if (total == 0) continue;
            s.sendMessage(" " + colored(wt) + "§7: живих §f" + alive(wt) + "§7, загиблих §f" + (total - alive(wt)));
        }
    }

    // ===================== перебіг війни =====================

    private int total(WarTeam wt) {
        int n = 0;
        for (Member m : participants.values()) if (m.team == wt) n++;
        return n;
    }

    private int alive(WarTeam wt) {
        int n = 0;
        for (Member m : participants.values()) if (m.team == wt && m.alive) n++;
        return n;
    }

    private void start(CommandSender sender) {
        if (running()) {
            sender.sendMessage("§cВійна вже йде.");
            return;
        }
        if (teams.size() < 2) {
            sender.sendMessage("§cПотрібно щонайменше дві команди.");
            return;
        }
        for (WarTeam wt : teams.values()) {
            if (wt.spawns.isEmpty()) {
                sender.sendMessage("§cУ команди " + colored(wt) + "§c немає спавну: §f/war setspawn \"" + wt.name + "\"");
                return;
            }
        }
        if (deathPos == null || deathPos.getWorld() == null) {
            sender.sendMessage("§cСпочатку задайте місце очікування померлих: §f/war deathpos");
            return;
        }
        if (endPos == null || endPos.getWorld() == null) {
            sender.sendMessage("§cСпочатку задайте місце кінця бою: §f/war endpos");
            return;
        }

        participants.clear();
        Set<WarTeam> active = new HashSet<>();
        for (WarTeam wt : teams.values()) {
            for (var m : wt.members.entrySet()) {
                Player p = Bukkit.getPlayer(m.getKey());
                if (p == null || !p.isOnline()) continue;
                Member mem = new Member(p.getUniqueId(), wt, p.getName());
                mem.prevMode = p.getGameMode();
                participants.put(p.getUniqueId(), mem);
                active.add(wt);
            }
        }
        if (active.size() < 2) {
            participants.clear();
            sender.sendMessage("§cПотрібні онлайн-гравці щонайменше з двох команд.");
            return;
        }

        pool.clear();
        for (WarTeam wt : teams.values()) pool.put(wt, wt.revives);
        buildBoard();
        phase = Phase.PREP;
        remaining = cfgInt("prep-seconds", 60);
        bar = BossBar.bossBar(Component.text("Підготовка до битви: " + fmtTime(remaining), NamedTextColor.YELLOW),
                1.0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        for (Member m : participants.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) continue;
            p.showBossBar(bar);
            p.setScoreboard(board);
            p.showTitle(Title.title(Component.text("ВІЙНА", NamedTextColor.GOLD),
                    Component.text("Підготовка: " + fmtTime(remaining), NamedTextColor.YELLOW)));
            p.sendMessage("§6Війна починається! Ваша команда: " + colored(m.team) + "§6. Підготовка: §f" + fmtTime(remaining));
        }
        refreshBoard();
        sender.sendMessage("§aВійну розпочато: " + participants.size() + " гравців.");
        timer = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    private void buildBoard() {
        board = Bukkit.getScoreboardManager().getNewScoreboard();
        objective = board.registerNewObjective("war", Criteria.DUMMY, Component.text("ВІЙНА", NamedTextColor.GOLD));
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        int i = 0;
        for (WarTeam wt : teams.values()) {
            if (total(wt) == 0) continue;
            Team st = board.registerNewTeam("wt" + (i++));
            st.color(text(wt));
            st.setAllowFriendlyFire(true);
            for (Member m : participants.values()) if (m.team == wt) st.addEntry(m.name);
        }
        boardLines.clear();
    }

    private void refreshBoard() {
        if (objective == null) return;
        for (String old : boardLines) board.resetScores(old);
        boardLines.clear();
        List<WarTeam> shown = new ArrayList<>();
        for (WarTeam wt : teams.values()) if (total(wt) > 0) shown.add(wt);
        int score = shown.size() + 1;
        int n = 0;
        for (WarTeam wt : shown) {
            int total = total(wt);
            int al = alive(wt);
            // відрізняємо рядки невидимими кодами кольору, щоб однакові тексти не зливались
            String line = chat(wt) + wt.name + " §a" + al + "§7 ж. §c" + (total - al) + "§7 заг." + (wt.revives > 0 ? " §d↻" + pool.getOrDefault(wt, 0) : "") + "§" + Integer.toHexString(n++ % 16) + "§r";
            boardLines.add(line);
            objective.getScore(line).setScore(score--);
        }
        String time = "§7Час: §f" + fmtTime(remaining);
        boardLines.add(time);
        objective.getScore(time).setScore(score);
    }

    private void tickSecond() {
        remaining--;
        switch (phase) {
            case PREP -> {
                if (remaining <= 0) {
                    beginBattle();
                } else {
                    if (remaining <= 5) {
                        for (Member m : participants.values()) {
                            Player p = Bukkit.getPlayer(m.id);
                            if (p != null) {
                                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.MASTER, 1.0f, 1.0f);
                                p.showTitle(Title.title(Component.text(String.valueOf(remaining), NamedTextColor.RED), Component.empty(),
                                        Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(900), java.time.Duration.ZERO)));
                            }
                        }
                    }
                    updateBar("Підготовка до битви: ", cfgInt("prep-seconds", 60), BossBar.Color.YELLOW, NamedTextColor.YELLOW);
                }
            }
            case BATTLE -> {
                if (remaining <= 0) {
                    timeUp();
                } else {
                    updateBar("Битва: ", cfgInt("battle-seconds", 3600), BossBar.Color.RED, NamedTextColor.RED);
                }
            }
            case POST -> {
                if (remaining <= 0) {
                    finish(false);
                } else {
                    updateBar("Збір трофеїв: ", cfgInt("post-seconds", 300), BossBar.Color.GREEN, NamedTextColor.GREEN);
                }
            }
            default -> { }
        }
        if (phase != Phase.IDLE) refreshBoard();
    }

    private void updateBar(String prefix, int total, BossBar.Color color, NamedTextColor tc) {
        if (bar == null) return;
        bar.name(Component.text(prefix + fmtTime(Math.max(0, remaining)), tc));
        bar.color(color);
        bar.progress((float) Math.max(0.0, Math.min(1.0, remaining / (double) Math.max(1, total))));
    }

    private void beginBattle() {
        phase = Phase.BATTLE;
        remaining = cfgInt("battle-seconds", 3600);
        boolean heal = cfgBool("heal-on-start", true);
        for (Member m : participants.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) {
                m.alive = false;
                continue;
            }
            p.teleport(spread(m.team.randomSpawn()));
            if (heal) {
                var max = p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH);
                p.setHealth(max == null ? 20.0 : max.getValue());
                p.setFoodLevel(20);
                p.setSaturation(20f);
            }
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 1.0f, 1.0f);
            p.showTitle(Title.title(Component.text("БИТВА!", NamedTextColor.RED),
                    Component.text("Тривалість: " + fmtTime(remaining), NamedTextColor.GOLD)));
        }
        updateBar("Битва: ", remaining, BossBar.Color.RED, NamedTextColor.RED);
        checkWin();
    }

    private void timeUp() {
        WarTeam best = null;
        int bestN = -1;
        boolean tie = false;
        for (WarTeam wt : teams.values()) {
            if (total(wt) == 0) continue;
            int a = alive(wt);
            if (a > bestN) {
                best = wt;
                bestN = a;
                tie = false;
            } else if (a == bestN) {
                tie = true;
            }
        }
        endBattle(tie ? null : best, "час вийшов");
    }

    /** Перевірка після кожної смерті: лишилась одна команда з живими або жодної. */
    private void checkWin() {
        if (phase != Phase.BATTLE) return;
        WarTeam last = null;
        int teamsAlive = 0;
        for (WarTeam wt : teams.values()) {
            if (total(wt) > 0 && alive(wt) > 0) {
                teamsAlive++;
                last = wt;
            }
        }
        if (teamsAlive <= 1) endBattle(last, "усіх ворогів переможено");
    }

    private void endBattle(WarTeam winner, String reason) {
        phase = Phase.POST;
        remaining = cfgInt("post-seconds", 300);
        updateBar("Збір трофеїв: ", remaining, BossBar.Color.GREEN, NamedTextColor.GREEN);
        String msg = winner == null ? "§6Війна закінчилась внічию (" + reason + ")."
                : "§6Війну виграла команда " + colored(winner) + "§6! (" + reason + ")";
        lastReport = buildReport(winner, reason);
        for (String line : lastReport) Bukkit.broadcastMessage(line);
        for (Member m : participants.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) continue;
            playVictory(p, winner != null && m.team == winner);
            p.showTitle(Title.title(
                    winner == null ? Component.text("НІЧИЯ", NamedTextColor.GRAY)
                            : Component.text("Перемога: " + winner.name, text(winner)),
                    Component.text("Збір трофеїв: " + fmtTime(remaining), NamedTextColor.GREEN)));
            p.sendMessage("§aУ вас є §f" + fmtTime(remaining) + "§a, щоб зібрати ресурси.");
        }
    }

    /** Урочисте закінчення бою: ріг, фанфари і феєрверк (переможцям повніше). */
    private void playVictory(Player p, boolean winner) {
        Location l = p.getLocation();
        p.playSound(l, Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 1.0f, 0.9f);
        p.playSound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 1.0f, 1.0f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER, 1.0f, winner ? 1.2f : 0.8f);
            p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.MASTER, 1.0f, 1.0f);
        }, 12L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, SoundCategory.MASTER, 1.0f, 1.0f);
            if (winner) p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.MASTER, 0.4f, 1.3f);
        }, 30L);
    }

    /** Підсумкова таблиця: переможець, по командах і по гравцях (найкращі за вбивствами). */
    private List<String> buildReport(WarTeam winner, String reason) {
        List<String> out = new ArrayList<>();
        out.add("§6§m                                        ");
        out.add(winner == null ? "§6§lВІЙНА ЗАВЕРШЕНА: НІЧИЯ §7(" + reason + ")"
                : "§6§lПЕРЕМОГЛА КОМАНДА " + chat(winner) + "§l" + winner.name.toUpperCase(Locale.ROOT) + " §7(" + reason + ")");
        int top = Math.max(1, plugin.getConfig().getInt("war.stats-top", 10));
        for (WarTeam wt : teams.values()) {
            int total = total(wt);
            if (total == 0) continue;
            int k = 0;
            int d = 0;
            double dmg = 0;
            List<Member> list = new ArrayList<>();
            for (Member m : participants.values()) {
                if (m.team != wt) continue;
                k += m.kills;
                d += m.deaths;
                dmg += m.damage;
                list.add(m);
            }
            out.add(" " + chat(wt) + "§l" + wt.name + (wt == winner ? " §e★" : "") + "§r§7: живих §a" + alive(wt) + "§7/" + total
                    + ", вбивств §f" + k + "§7, смертей §f" + d + "§7, шкоди §f" + Math.round(dmg));
            list.sort((a, b) -> a.kills != b.kills ? Integer.compare(b.kills, a.kills) : Double.compare(b.damage, a.damage));
            int shown = 0;
            for (Member m : list) {
                if (shown++ >= top) {
                    out.add("   §8... ще " + (list.size() - top) + " гравців");
                    break;
                }
                out.add("   §f" + m.name + " §7У: §a" + m.kills + " §7С: §c" + m.deaths + " §7Шкода: §e" + Math.round(m.damage));
            }
        }
        out.add("§6§m                                        ");
        return out;
    }

    /** Завершення: повертаємо всіх, відновлюємо померлих, знімаємо бар і табло. */
    private void finish(boolean forced) {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
        for (Member m : participants.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) {
                pendingRestore.add(m.id);
                continue;
            }
            restore(p, m);
        }
        if (!forced) Bukkit.broadcastMessage("§6Війна завершена. Учасників повернуто.");
        participants.clear();
        phase = Phase.IDLE;
        bar = null;
        board = null;
        objective = null;
        boardLines.clear();
    }

    private void restore(Player p, Member m) {
        if (bar != null) p.hideBossBar(bar);
        p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        p.setGameMode(m.prevMode);
        if (!m.alive) {
            var max = p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH);
            p.setHealth(max == null ? 20.0 : max.getValue());
            p.setFoodLevel(20);
            p.setSaturation(20f);
            p.setFireTicks(0);
        }
        if (endPos != null && endPos.getWorld() != null) p.teleport(endPos);
    }

    public void shutdown() {
        if (running()) finish(true);
    }

    // ===================== події =====================

    private Member member(Player p) {
        return participants.get(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Member m = member(e.getEntity());
        if (m == null) return;
        if (cfgBool("drop-items-on-death", true)) {
            e.setKeepInventory(false);
            e.setKeepLevel(false);
        }
        if (phase == Phase.BATTLE && m.alive) {
            m.deaths++;
            Player killer = e.getEntity().getKiller();
            Member km = killer == null ? null : member(killer);
            if (km != null && km != m && km.team != m.team) km.kills++;
            int left = pool.getOrDefault(m.team, 0);
            if (left > 0) {
                pool.put(m.team, left - 1);       // відродження за очки команди
                m.revived = true;
            } else {
                m.alive = false;
            }
            refreshBoard();
            checkWin();
        }
        Player p = e.getEntity();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isDead()) p.spigot().respawn();
        });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        Member m = member(e.getPlayer());
        if (m == null) return;
        if (phase == Phase.BATTLE && !m.alive && deathPos != null) {
            e.setRespawnLocation(deathPos);
            Player p = e.getPlayer();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (phase == Phase.BATTLE && !m.alive) {
                    p.setGameMode(deadMode());
                    p.sendMessage("§7Ви загинули. Чекайте кінця бою тут.");
                }
            });
        } else if (phase != Phase.IDLE && m.team.randomSpawn() != null) {
            e.setRespawnLocation(spread(m.team.randomSpawn()));
            if (m.revived) {
                m.revived = false;
                Player rp = e.getPlayer();
                Bukkit.getScheduler().runTask(plugin, () -> rp.sendMessage("§aВас відроджено! Залишилось відроджень команди: §f" + pool.getOrDefault(m.team, 0)));
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!running() || !(e.getEntity() instanceof Player victim)) return;
        Member vm = member(victim);
        if (vm == null) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player p) attacker = p;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) attacker = p;
        if (attacker == null) return;
        Member am = member(attacker);
        if (am == null) return;
        boolean cancel = false;
        if (!vm.alive || !am.alive) cancel = true;                                    // померлі не б'ють і не страждають
        else if (phase == Phase.PREP && !cfgBool("pvp-in-prep", false)) cancel = true;
        else if (phase == Phase.POST && !cfgBool("pvp-in-post", false)) cancel = true;
        else if (am.team == vm.team && !cfgBool("friendly-fire", false)) cancel = true;
        if (cancel) e.setCancelled(true);
    }

    /** Завдана шкода ворожим гравцям під час битви (з урахуванням броні, щитів тощо). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageStats(EntityDamageByEntityEvent e) {
        if (phase != Phase.BATTLE || !(e.getEntity() instanceof Player victim)) return;
        Member vm = member(victim);
        if (vm == null || !vm.alive) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player p) attacker = p;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) attacker = p;
        if (attacker == null) return;
        Member am = member(attacker);
        if (am == null || am.team == vm.team) return;
        am.damage += Math.min(e.getFinalDamage(), victim.getHealth());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Member m = member(e.getPlayer());
        if (m == null) return;
        if (phase == Phase.PREP) {
            participants.remove(m.id);
            e.getPlayer().hideBossBar(bar);
            if (board != null) {
                Team st = board.getEntryTeam(m.name);
                if (st != null) st.removeEntry(m.name);
            }
            return;
        }
        if (phase == Phase.BATTLE && m.alive) {
            m.alive = false;
            Bukkit.getScheduler().runTask(plugin, () -> {
                refreshBoard();
                checkWin();
            });
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (pendingRestore.remove(p.getUniqueId())) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
                p.setGameMode(GameMode.SURVIVAL);
                if (endPos != null && endPos.getWorld() != null) p.teleport(endPos);
            });
            return;
        }
        Member m = member(p);
        if (m == null || !running()) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (bar != null) p.showBossBar(bar);
            if (board != null) p.setScoreboard(board);
            if (phase == Phase.BATTLE && !m.alive && deathPos != null) {
                p.teleport(deathPos);
                p.setGameMode(deadMode());
                p.sendMessage("§7Війна триває, ви вибули з бою. Чекайте кінця тут.");
            }
        });
    }

    // ===================== підказки =====================

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!sender.hasPermission("mbcombat.admin")) return out;
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT).replace("\"", "");
        if (args.length == 1) {
            for (String k : KEYWORDS) out.add(k);
            for (WarTeam wt : teams.values()) out.add(wt.name.contains(" ") ? "\"" + wt.name + "\"" : wt.name);
        } else {
            String first = args[0].toLowerCase(Locale.ROOT).replace("\"", "");
            if (args.length == 2 && (first.equals("deleteteam") || first.equals("setspawn") || first.equals("delspawn")
                    || first.equals("ksold") || first.equals("color"))) {
                for (WarTeam wt : teams.values()) out.add(wt.name.contains(" ") ? "\"" + wt.name + "\"" : wt.name);
            } else if (args.length == 3 && first.equals("color")) {
                for (String c : COLORS) out.add(c.toLowerCase(Locale.ROOT));
            } else if (!isKeyword(first)) {
                // /war <команда> <дія> <нік>
                int actionIdx = 1;
                for (int i = 0; i < args.length; i++) {
                    if (args[i].endsWith("\"") && i > 0 || (i == 0 && args[0].endsWith("\"") && args[0].length() > 1)) {
                        actionIdx = i + 1;
                        break;
                    }
                }
                if (args.length - 1 == actionIdx) {
                    out.add("add");
                    out.add("remove");
                    out.add("list");
                } else if (args.length - 1 == actionIdx + 1) {
                    String act = args[actionIdx].toLowerCase(Locale.ROOT);
                    if (act.equals("add")) {
                        for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
                    } else if (act.equals("remove")) {
                        WarTeam wt = team(String.join(" ", java.util.Arrays.copyOfRange(args, 0, actionIdx)).replace("\"", ""));
                        if (wt != null) out.addAll(wt.members.values());
                    }
                }
            }
        }
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).replace("\"", "").startsWith(last));
        return out;
    }
}
