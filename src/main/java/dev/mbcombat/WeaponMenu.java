package dev.mbcombat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

/** Меню /mbcombat weapons: конструктор власної зброї (текстура, назва, тип атаки, швидкість, шкода, перезарядки). */
public final class WeaponMenu implements Listener {
    private static final int PAGE_SIZE = 45;
    private final MbCombat plugin;
    private final Set<UUID> awaitingName = new HashSet<>();

    public WeaponMenu(MbCombat plugin) {
        this.plugin = plugin;
    }

    public static void open(MbCombat plugin, Player p) {
        new View(plugin, p, false, 0).show();
    }

    /** Один екран меню: головний або вибір текстури. */
    private static final class View implements InventoryHolder {
        final MbCombat plugin;
        final Player player;
        final boolean picker;
        final int page;
        Inventory inv;
        final List<Num> nums = new ArrayList<>();

        View(MbCombat plugin, Player player, boolean picker, int page) {
            this.plugin = plugin;
            this.player = player;
            this.picker = picker;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }

        void show() {
            inv = Bukkit.createInventory(this, 54, Component.text(picker ? "Оберіть текстуру" : "Конструктор зброї"));
            if (picker) renderPicker(); else renderMain();
            player.openInventory(inv);
        }

        // ----- головний екран -----

        void renderMain() {
            WeaponSpec sp = plugin.draft(player);
            nums.clear();
            inv.setItem(4, preview(sp));

            inv.setItem(10, button(Material.NAME_TAG, "§eНазва: §f" + sp.name,
                    "§7Натисніть і введіть нову назву в чат", "§7(можна кольори через &, 'скасувати' для відміни)"));
            inv.setItem(12, textureIcon(sp));
            inv.setItem(14, button(sp.sweep ? Material.IRON_SWORD : Material.TRIDENT,
                    "§eТип атаки: §f" + (sp.sweep ? "рубаюча (дуга)" : "колюча (випад)"),
                    "§7Натисніть, щоб змінити"));
            inv.setItem(16, button(Material.SHIELD, "§eДві руки: §f" + yn(sp.twoHanded),
                    "§7Двуручна зброя не б'є з предметом в іншій руці", "§7і не працює разом зі щитом"));

            addNum(19, Material.REDSTONE, "Шкода", () -> sp.damage, v -> sp.damage = v, 0.5, 1, 40, "");
            addNum(20, Material.CLOCK, "Швидкість удару", () -> sp.speed, v -> sp.speed = v, 0.1, 0.4, 4.0, "");
            addNum(21, Material.LEAD, "Дальність", () -> sp.reach, v -> sp.reach = v, 0.1, 3.0, 6.0, " бл.");
            addNum(22, Material.IRON_CHESTPLATE, "Пробиття броні", () -> sp.pierce * 100, v -> sp.pierce = v / 100.0, 5, 0, 90, "%");

            inv.setItem(28, button(Material.SADDLE, "§eУдар розбігу (ПКМ): §f" + yn(sp.brace),
                    "§7Виставлення зброї і удар на розбігу/верхи", "§7Натисніть, щоб змінити"));
            addNum(29, Material.REDSTONE_TORCH, "Розбіг: множник шкоди", () -> sp.braceDamage, v -> sp.braceDamage = v, 0.1, 0.5, 5, "x");
            addNum(30, Material.CLOCK, "Розбіг: перезарядка", () -> sp.braceCooldown / 20.0, v -> sp.braceCooldown = (int) Math.round(v * 20), 0.5, 0, 20, " с");

            inv.setItem(32, button(Material.SNOWBALL, "§eМетальна (ПКМ): §f" + yn(sp.throwable),
                    "§7Кожен кидок витрачає один предмет", "§7Натисніть, щоб змінити"));
            addNum(33, Material.GUNPOWDER, "Кидок: шкода", () -> sp.throwDamage, v -> sp.throwDamage = v, 0.5, 1, 40, "");
            addNum(34, Material.FEATHER, "Кидок: швидкість", () -> sp.throwSpeed, v -> sp.throwSpeed = v, 0.1, 0.5, 5, "");
            addNum(35, Material.CLOCK, "Кидок: перезарядка", () -> sp.throwCooldown / 20.0, v -> sp.throwCooldown = (int) Math.round(v * 20), 0.25, 0, 10, " с");

            addNum(37, Material.SHIELD, "Шкода щиту", () -> sp.shieldDamage, v -> sp.shieldDamage = v, 0.25, 0, 10, "x");
            addNum(38, Material.ANVIL, "Вага", () -> sp.weight, v -> sp.weight = v, 0.5, 0, 10, "");
            inv.setItem(40, button(Material.NOTE_BLOCK, "§eЗвук змаху: §f" + soundLabel(sp.swingSound),
                    "§7ЛКМ: наступний, ПКМ: попередній (з прослуховуванням)"));
            inv.setItem(41, button(Material.JUKEBOX, "§eЗвук удару: §f" + soundLabel(sp.hitSound),
                    "§7ЛКМ: наступний, ПКМ: попередній (з прослуховуванням)"));
            addNum(39, Material.CLOCK, "Замах (тіки, -1 = стандартний)", () -> sp.windup, v -> sp.windup = (int) Math.round(v), 1, -1, 40, "");
            int st = sp.soundType();
            inv.setItem(43, button(Material.MUSIC_DISC_CAT, "§eТип звуку: §f" + (st < 0 ? "власний" : WeaponSpec.SOUND_TYPE_NAMES[st]),
                    "§7ЛКМ: наступний, ПКМ: попередній (з прослуховуванням)",
                    "§7Звичайний, свистячий (спис) або глухий (важка зброя)"));
            addNum(42, Material.BELL, "Тон звуків", () -> sp.soundPitch, v -> sp.soundPitch = v, 0.05, 0.5, 2.0, "");

            addNum(44, Material.IRON_INGOT, "Міцність (0 = не ламається)", () -> sp.durability, v -> sp.durability = (int) Math.round(v), 10, 0, 5000, "");
            addNum(46, Material.CHEST, "Макс. у стаку (1 = не стакається)", () -> sp.maxStack, v -> sp.maxStack = (int) Math.round(v), 1, 1, 64, "");
            inv.setItem(45, button(Material.BOOK, "§eЗавантажити шаблон", "§7Натисніть, щоб перемкнути на наступний:",
                    "§7" + String.join(", ", plugin.settings().weapons.keySet())));
            inv.setItem(47, button(Material.HOPPER, "§eВзяти з предмета в руці",
                    "§7Завантажити налаштування власної зброї з руки"));
            inv.setItem(49, button(Material.LIME_DYE, "§aВидати предмет", "§7Створити новий предмет у вашому інвентарі"));
            inv.setItem(51, button(Material.ANVIL, "§6Застосувати до предмета в руці",
                    "§7Предмет у руці стане: §f" + plugin.settings().weaponBaseMaterial.name()));
            inv.setItem(53, button(Material.BARRIER, "§cЗакрити"));
        }

        private void addNum(int slot, Material icon, String label, DoubleSupplier get, DoubleConsumer set,
                            double step, double min, double max, String unit) {
            Num n = new Num(slot, get, set, step, min, max);
            nums.add(n);
            inv.setItem(slot, button(icon, "§e" + label + ": §f" + fmt(get.getAsDouble()) + unit,
                    "§7ЛКМ: +" + fmt(step) + "   ПКМ: -" + fmt(step), "§7Shift: крок x5"));
        }

        void renderPicker() {
            WeaponSpec sp = plugin.draft(player);
            int from = page * PAGE_SIZE;
            for (int i = 0; i < PAGE_SIZE; i++) {
                int tex = from + i + 1;
                if (tex > WeaponSpec.TEXTURES) break;
                ItemStack it = texItem(tex);
                ItemMeta m = it.getItemMeta();
                String mark = tex == sp.model ? "§a(обрано) " : "";
                m.displayName(txt(mark + "§fТекстура №" + tex));
                it.setItemMeta(m);
                inv.setItem(i, it);
            }
            int pages = (WeaponSpec.TEXTURES + PAGE_SIZE - 1) / PAGE_SIZE;
            if (page > 0) inv.setItem(45, button(Material.ARROW, "§eПопередня сторінка"));
            if (page < pages - 1) inv.setItem(53, button(Material.ARROW, "§eНаступна сторінка"));
            inv.setItem(49, button(Material.BARRIER, "§cНазад"));
        }

        ItemStack textureIcon(WeaponSpec sp) {
            ItemStack it = texItem(sp.model);
            ItemMeta m = it.getItemMeta();
            m.displayName(txt("§eТекстура: §f№" + sp.model));
            m.lore(List.of(txt("§7Натисніть, щоб обрати іншу")));
            it.setItemMeta(m);
            return it;
        }

        ItemStack preview(WeaponSpec sp) {
            ItemStack it = texItem(sp.model);
            ItemMeta m = it.getItemMeta();
            m.displayName(LegacyComponentSerializer.legacyAmpersand().deserialize(sp.name)
                    .decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            lore.add(txt("§7Тип атаки: §f" + (sp.sweep ? "рубаюча" : "колюча")));
            lore.add(txt("§7Шкода §f" + fmt(sp.damage) + "§7, швидкість §f" + fmt(sp.speed)));
            lore.add(txt("§7Дальність §f" + fmt(sp.reach)));
            m.lore(lore);
            it.setItemMeta(m);
            return it;
        }

        ItemStack texItem(int tex) {
            ItemStack it = new ItemStack(plugin.settings().weaponBaseMaterial);
            ItemMeta m = it.getItemMeta();
            m.setCustomModelData(WeaponSpec.MODEL_BASE + tex);
            it.setItemMeta(m);
            return it;
        }

        ItemStack button(Material mat, String name, String... lore) {
            ItemStack it = new ItemStack(mat);
            ItemMeta m = it.getItemMeta();
            m.displayName(txt(name));
            if (lore.length > 0) {
                List<Component> l = new ArrayList<>();
                for (String s : lore) l.add(txt(s));
                m.lore(l);
            }
            m.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
            it.setItemMeta(m);
            return it;
        }
    }

    private record Num(int slot, DoubleSupplier get, DoubleConsumer set, double step, double min, double max) { }

    // ----- події -----

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View view)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        if (!(e.getWhoClicked() instanceof Player p) || !p.hasPermission("mbcombat.admin")) return;
        int slot = e.getSlot();
        WeaponSpec sp = plugin.draft(p);

        if (view.picker) {
            if (slot < PAGE_SIZE) {
                int tex = view.page * PAGE_SIZE + slot + 1;
                if (tex <= WeaponSpec.TEXTURES) {
                    sp.model = tex;
                    new View(plugin, p, false, 0).show();
                }
            } else if (slot == 45 && view.page > 0) {
                new View(plugin, p, true, view.page - 1).show();
            } else if (slot == 53 && (view.page + 1) * PAGE_SIZE < WeaponSpec.TEXTURES) {
                new View(plugin, p, true, view.page + 1).show();
            } else if (slot == 49) {
                new View(plugin, p, false, 0).show();
            }
            return;
        }

        for (Num n : view.nums) {
            if (n.slot() != slot) continue;
            double mult = e.isShiftClick() ? 5.0 : 1.0;
            double delta = n.step() * mult * (e.isRightClick() ? -1 : 1);
            double v = Math.max(n.min(), Math.min(n.max(), n.get().getAsDouble() + delta));
            n.set().accept(Math.round(v * 1000.0) / 1000.0);
            new View(plugin, p, false, 0).show();
            return;
        }

        switch (slot) {
            case 10 -> {
                awaitingName.add(p.getUniqueId());
                p.closeInventory();
                p.sendMessage("§eВведіть назву зброї в чат (кольори через &) або напишіть §fскасувати§e.");
            }
            case 12 -> new View(plugin, p, true, (sp.model - 1) / PAGE_SIZE).show();
            case 14 -> { sp.sweep = !sp.sweep; new View(plugin, p, false, 0).show(); }
            case 16 -> { sp.twoHanded = !sp.twoHanded; new View(plugin, p, false, 0).show(); }
            case 28 -> { sp.brace = !sp.brace; new View(plugin, p, false, 0).show(); }
            case 32 -> { sp.throwable = !sp.throwable; new View(plugin, p, false, 0).show(); }
            case 43 -> {
                int cur = sp.soundType();
                int next = cur < 0 ? 0 : cur + (e.isRightClick() ? -1 : 1);
                sp.applySoundType(next);
                String preview = sp.swingSound.isEmpty() ? "entity.player.attack.sweep" : sp.swingSound;
                p.playSound(p.getLocation(), preview, org.bukkit.SoundCategory.PLAYERS, 0.8f, (float) sp.soundPitch);
                new View(plugin, p, false, 0).show();
            }
            case 40, 41 -> {
                String[] opts = slot == 40 ? WeaponSpec.SWING_SOUNDS : WeaponSpec.HIT_SOUNDS;
                String cur = slot == 40 ? sp.swingSound : sp.hitSound;
                int idx = 0;
                for (int i = 0; i < opts.length; i++) if (opts[i].equals(cur)) idx = i;
                idx = (idx + (e.isRightClick() ? opts.length - 1 : 1)) % opts.length;
                if (slot == 40) sp.swingSound = opts[idx]; else sp.hitSound = opts[idx];
                if (!opts[idx].isEmpty()) {
                    p.playSound(p.getLocation(), opts[idx], org.bukkit.SoundCategory.PLAYERS, 0.8f, (float) sp.soundPitch);
                }
                new View(plugin, p, false, 0).show();
            }
            case 45 -> {
                List<WeaponType> list = new ArrayList<>(plugin.settings().weapons.values());
                if (!list.isEmpty()) {
                    int next = 0;
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).name.equals(sp.name)) { next = (i + 1) % list.size(); break; }
                    }
                    WeaponSpec preset = WeaponSpec.fromType(list.get(next));
                    plugin.setDraft(p, preset);
                }
                new View(plugin, p, false, 0).show();
            }
            case 47 -> {
                WeaponSpec held = plugin.specOf(p.getInventory().getItemInMainHand());
                if (held == null) {
                    p.sendMessage("§cПредмет у руці не створено цим меню.");
                } else {
                    plugin.setDraft(p, held);
                }
                new View(plugin, p, false, 0).show();
            }
            case 49 -> {
                ItemStack item = plugin.applySpec(new ItemStack(plugin.settings().weaponBaseMaterial), sp);
                var left = p.getInventory().addItem(item);
                if (!left.isEmpty()) p.getWorld().dropItemNaturally(p.getLocation(), item);
                p.sendMessage("§aПредмет видано: §f" + sp.name.replace('&', '§'));
            }
            case 51 -> {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    p.sendMessage("§cВізьміть предмет у руку.");
                } else {
                    if (hand.getAmount() > 1) {
                        // зі стака беремо один предмет, решта лишається як була
                        ItemStack one = hand.clone();
                        one.setAmount(1);
                        plugin.applySpec(one, sp);
                        hand.setAmount(hand.getAmount() - 1);
                        p.getInventory().setItemInMainHand(hand);
                        var left = p.getInventory().addItem(one);
                        if (!left.isEmpty()) p.getWorld().dropItemNaturally(p.getLocation(), one);
                    } else {
                        plugin.applySpec(hand, sp);
                        p.getInventory().setItemInMainHand(hand);
                    }
                    p.sendMessage("§aНалаштування застосовано до предмета в руці.");
                }
            }
            case 53 -> p.closeInventory();
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        awaitingName.remove(e.getPlayer().getUniqueId());
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        if (!awaitingName.remove(p.getUniqueId())) return;
        e.setCancelled(true);
        String msg = e.getMessage().trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!msg.isEmpty() && !msg.equalsIgnoreCase("скасувати") && !msg.equalsIgnoreCase("cancel")) {
                plugin.draft(p).name = msg.length() > 48 ? msg.substring(0, 48) : msg;
            }
            if (p.isOnline()) new View(plugin, p, false, 0).show();
        });
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }

    private static String soundLabel(String id) {
        return id.isEmpty() ? "стандартний" : id;
    }

    private static String yn(boolean b) {
        return b ? "§aтак" : "§cні";
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
