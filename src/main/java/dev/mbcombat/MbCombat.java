package dev.mbcombat;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.util.Transformation;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MbCombat extends JavaPlugin {
    /** Межі власної чутливості, яку гравець може задати командою. */
    private static final double MIN_SENSITIVITY = 0.01;
    private static final double MAX_SENSITIVITY = 0.30;

    private Settings settings;
    private Hud hud;
    private PlayerData data;
    private final Map<UUID, AimState> states = new HashMap<>();
    private long tick;
    private NamespacedKey weaponKey;
    private NamespacedKey specKey;
    private NamespacedKey uidKey;
    private NamespacedKey durKey;
    private static final class Thrown {
        final org.bukkit.entity.AbstractArrow proj;
        final ItemDisplay display;
        final double damage;
        int stuck;
        Thrown(org.bukkit.entity.AbstractArrow proj, ItemDisplay display, double damage) {
            this.proj = proj;
            this.display = display;
            this.damage = damage;
        }
    }

    private War war;
    private final Map<org.bukkit.entity.AbstractArrow, Thrown> thrown = new HashMap<>();
    private final Map<String, WeaponSpec> specObjCache = new HashMap<>();
    private final Map<String, WeaponType> specCache = new HashMap<>();
    private final Map<UUID, WeaponSpec> drafts = new HashMap<>();
    private static final UUID DAMAGE_UUID = UUID.fromString("6d0b4f10-3c5e-4f0a-9d53-0a6b1f8e1001");
    private static final UUID WEIGHT_UUID = UUID.fromString("6d0b4f10-3c5e-4f0a-9d53-0a6b1f8e1003");
    private static final UUID HORSE_UUID = UUID.fromString("6d0b4f10-3c5e-4f0a-9d53-0a6b1f8e1004");
    /** Удар із замахом: шкода завдається не одразу, а через windup тіків. */
    public static final class Pending {
        public final UUID target;
        public final Direction dir;
        public final double damage;
        final boolean sprinting;
        org.bukkit.scheduler.BukkitTask task;

        Pending(UUID target, Direction dir, double damage, boolean sprinting) {
            this.target = target;
            this.dir = dir;
            this.damage = damage;
            this.sprinting = sprinting;
        }
    }

    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, HorseState> horses = new HashMap<>();
    private static final UUID SPEED_UUID = UUID.fromString("6d0b4f10-3c5e-4f0a-9d53-0a6b1f8e1002");

    @Override
    public void onEnable() {
        saveDefaultConfig();
        weaponKey = new NamespacedKey(this, "weapon");
        specKey = new NamespacedKey(this, "spec");
        uidKey = new NamespacedKey(this, "uid");
        durKey = new NamespacedKey(this, "dur");
        settings = new Settings(getConfig());
        hud = new Hud(this);
        data = new PlayerData(this);

        Bukkit.getPluginManager().registerEvents(new CombatListener(this), this);
        Bukkit.getPluginManager().registerEvents(new WeaponMenu(this), this);
        war = new War(this);
        Bukkit.getPluginManager().registerEvents(war, this);
        if (getCommand("war") != null) {
            getCommand("war").setExecutor(war);
            getCommand("war").setTabCompleter(war);
        }
        Bukkit.getScheduler().runTaskTimer(this, this::tickAll, 1L, 1L);
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            AimState st = states.get(p.getUniqueId());
            if (st != null && st.hudShown) hud.hide(p);
            clearWeight(p);
        }
        for (UUID id : new ArrayList<>(horses.keySet())) releaseHorse(id);
        if (war != null) war.shutdown();
        for (Thrown t : thrown.values()) {
            t.display.remove();
            t.proj.remove();
        }
        thrown.clear();
        for (Pending pd : pending.values()) if (pd.task != null) pd.task.cancel();
        pending.clear();
        states.clear();
        if (data != null) data.save();
    }

    public Settings settings() {
        return settings;
    }

    public long currentTick() {
        return tick;
    }

    public AimState state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> {
            AimState st = new AimState();
            st.sensitivityOverride = data.sensitivity(k);
            return st;
        });
    }

    /** Тип зброї, виданий предмету командою /mbcombat weapon (або null). */
    public WeaponType weaponOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        var pdc = item.getItemMeta().getPersistentDataContainer();
        String spec = pdc.get(specKey, PersistentDataType.STRING);
        if (spec != null) {
            if (specCache.size() > 512) specCache.clear();
            return specCache.computeIfAbsent(spec, k -> WeaponSpec.parse(k).toType());
        }
        String id = pdc.get(weaponKey, PersistentDataType.STRING);
        return id == null ? null : settings.weapons.get(id);
    }

    public WeaponSpec draft(Player p) {
        return drafts.computeIfAbsent(p.getUniqueId(), k -> new WeaponSpec());
    }

    public void setDraft(Player p, WeaponSpec spec) {
        drafts.put(p.getUniqueId(), spec);
    }

    /** Власна зброя з предмета (або null, якщо це не предмет, створений меню). */
    public WeaponSpec specOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String text = item.getItemMeta().getPersistentDataContainer().get(specKey, PersistentDataType.STRING);
        if (text == null) return null;
        WeaponSpec spec = WeaponSpec.parse(text);
        ItemMeta meta = item.getItemMeta();
        if (meta.hasDisplayName()) {
            spec.name = LegacyComponentSerializer.legacyAmpersand().serialize(meta.displayName());
        }
        return spec;
    }

    /** Унікальна мітка, щоб зброя не складалась у стаки (предмети з різною міткою не об'єднуються). */
    private void makeUnique(ItemMeta meta) {
        meta.getPersistentDataContainer().set(uidKey, PersistentDataType.STRING, java.util.UUID.randomUUID().toString());
    }

    /** Робить із предмета власну зброю: модель, назва, шкода, швидкість, опис. Предмет стає базовим матеріалом. */
    public ItemStack applySpec(ItemStack item, WeaponSpec sp) {
        item.setType(settings.weaponBaseMaterial);
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().remove(weaponKey);
        meta.getPersistentDataContainer().set(specKey, PersistentDataType.STRING, sp.serialize());
        if (sp.maxStack <= 1 || sp.durability > 0) makeUnique(meta);
        else meta.getPersistentDataContainer().remove(uidKey);
        if (sp.durability > 0) meta.getPersistentDataContainer().set(durKey, PersistentDataType.INTEGER, sp.durability);
        else meta.getPersistentDataContainer().remove(durKey);
        meta.setCustomModelData(WeaponSpec.MODEL_BASE + Math.max(1, Math.min(WeaponSpec.TEXTURES, sp.model)));
        meta.displayName(LegacyComponentSerializer.legacyAmpersand().deserialize(sp.name)
                .decoration(TextDecoration.ITALIC, false));
        meta.removeAttributeModifier(org.bukkit.attribute.Attribute.GENERIC_ATTACK_DAMAGE);
        meta.removeAttributeModifier(org.bukkit.attribute.Attribute.GENERIC_ATTACK_SPEED);
        meta.addAttributeModifier(org.bukkit.attribute.Attribute.GENERIC_ATTACK_DAMAGE, new AttributeModifier(
                DAMAGE_UUID, "mbcombat.damage", sp.damage - 1.0, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlot.HAND));
        meta.addAttributeModifier(org.bukkit.attribute.Attribute.GENERIC_ATTACK_SPEED, new AttributeModifier(
                SPEED_UUID, "mbcombat.speed", sp.speed - 4.0, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlot.HAND));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);

        List<String> lore = new ArrayList<>();
        lore.add("§7Тип атаки: §f" + (sp.sweep ? "рубаюча (дуга)" : "колюча (випад)"));
        lore.add("§7Шкода: §f" + fmt(sp.damage) + "  §7Швидкість: §f" + fmt(sp.speed));
        lore.add("§7Дальність: §f" + fmt(sp.reach) + (sp.pierce > 0 ? "  §7Пробиття броні: §f" + Math.round(sp.pierce * 100) + "%" : ""));
        if (sp.windup >= 0) lore.add("§7Замах: §f" + fmt(sp.windup / 20.0) + " с");
        if (sp.weight > 0) lore.add("§7Вага: §f" + fmt(sp.weight));
        if (Math.abs(sp.shieldDamage - 1.0) > 0.001) lore.add("§7Шкода щиту: §fx" + fmt(sp.shieldDamage));
        if (sp.durability > 0) lore.add("§7Міцність: §f" + sp.durability);
        if (sp.maxStack > 1 && sp.durability <= 0) lore.add("§7Стак: §fдо " + sp.maxStack);
        if (sp.twoHanded) lore.add("§7Двуручна");
        if (sp.brace) lore.add("§7Удар розбігу (ПКМ): §fx" + fmt(sp.braceDamage) + ", перезарядка " + fmt(sp.braceCooldown / 20.0) + " с");
        if (sp.throwable) lore.add("§7Метальна (ПКМ): §f" + fmt(sp.throwDamage) + " шкоди, перезарядка " + fmt(sp.throwCooldown / 20.0) + " с");
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /** Зброя: або предмет із виданим типом, або матеріал із weapon-suffixes. */
    public boolean isWeapon(ItemStack item) {
        if (item == null) return false;
        return weaponOf(item) != null || settings.isWeapon(item.getType());
    }

    public boolean isActive(Player p) {
        return !data.isDisabled(p.getUniqueId());
    }

    public void forget(Player p) {
        cancelStrike(p);
        if (p.getVehicle() instanceof AbstractHorse h) releaseHorse(h.getUniqueId());
        clearWeight(p);
        states.remove(p.getUniqueId());
    }

    /** Вага зброї в руці сповільнює рух (тимчасовий модифікатор, не зберігається у файлі гравця). */
    private void applyWeight(Player p, AimState st, double penalty) {
        if (Math.abs(st.weightPenalty - penalty) < 1.0e-6) return;
        AttributeInstance inst = p.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
            if (m.getUniqueId().equals(WEIGHT_UUID)) inst.removeModifier(m);
        }
        if (penalty > 0.0) {
            inst.addTransientModifier(new AttributeModifier(WEIGHT_UUID, "mbcombat.weight", -penalty,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
        st.weightPenalty = penalty;
    }

    private void clearWeight(Player p) {
        AttributeInstance inst = p.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
            if (m.getUniqueId().equals(WEIGHT_UUID)) inst.removeModifier(m);
        }
    }

    /** Стан коня під вершником: як довго він безперервно рухається і чи котиться за інерцією. */
    private static final class HorseState {
        boolean init;
        double lx;
        double lz;
        double lastD;
        double lastDx;
        double lastDz;
        int moving;
        final Map<UUID, Long> trampled = new HashMap<>();
    }

    /**
     * Ходи коня: швидкість росте ступенями (крок, рись, галоп) за час безперервного руху.
     * Керування те саме (WASD), змінюється лише розгін. Швидкістю коня керує клієнт вершника, тому
     * сервер змінює лише атрибут швидкості, а не швидкість руху напряму (це зависало коня в повітрі).
     */
    private void tickHorse(Player p, AbstractHorse h) {
        HorseState hs = horses.computeIfAbsent(h.getUniqueId(), k -> new HorseState());
        Location loc = h.getLocation();
        if (!hs.init) {
            hs.init = true;
            hs.lx = loc.getX();
            hs.lz = loc.getZ();
            return;
        }
        double dx = loc.getX() - hs.lx;
        double dz = loc.getZ() - hs.lz;
        double d = Math.hypot(dx, dz);
        if (d > 3.0) { // телепорт
            d = 0.0;
            dx = 0.0;
            dz = 0.0;
        }

        if (settings.horseGaitEnabled) {
            if (d > 0.04) hs.moving = Math.min(settings.horseAccelTicks, hs.moving + 1);
            else hs.moving = Math.max(0, hs.moving - 3);
            double frac = settings.horseStartFraction
                    + (1.0 - settings.horseStartFraction) * hs.moving / (double) settings.horseAccelTicks;
            // ступенями по 5%, щоб не засипати клієнт оновленнями атрибута щотіка
            setHorseSpeedModifier(h, -Math.round((1.0 - frac) * 20.0) / 20.0);
        } else {
            setHorseSpeedModifier(h, 0.0);
        }

        if (settings.trampleEnabled && d >= settings.trampleMinSpeed) trample(p, h, hs, d, dx, dz);

        hs.lastD = d;
        if (d > 1.0e-4) {
            hs.lastDx = dx;
            hs.lastDz = dz;
        }
        hs.lx = loc.getX();
        hs.lz = loc.getZ();
    }

    /** Кінь на галопі топче тих, на кого наскочив: шкода росте зі швидкістю, у кожної цілі своя перезарядка. */
    private void trample(Player rider, AbstractHorse h, HorseState hs, double d, double dx, double dz) {
        double len = Math.hypot(dx, dz);
        if (len < 1.0e-6) return;
        double nx = dx / len;
        double nz = dz / len;
        for (Entity e : h.getNearbyEntities(1.0, 0.8, 1.0)) {
            if (!(e instanceof LivingEntity le) || e instanceof org.bukkit.entity.ArmorStand || le.isDead()) continue;
            if (e.equals(rider) || e.equals(h) || e instanceof AbstractHorse) continue;
            if (h.getPassengers().contains(e) || h.equals(e.getVehicle())) continue;
            if (e instanceof org.bukkit.entity.Tameable t && rider.equals(t.getOwner())) continue;
            if (e instanceof Player pl) {
                if (!settings.trampleAffectsPlayers) continue;
                if (pl.getGameMode() == GameMode.CREATIVE || pl.getGameMode() == GameMode.SPECTATOR) continue;
            } else if (!settings.trampleAffectsMobs) {
                continue;
            }
            Vector to = e.getLocation().toVector().subtract(h.getLocation().toVector());
            if (to.getX() * nx + to.getZ() * nz < -0.2) continue;   // тільки те, що попереду або збоку
            Long last = hs.trampled.get(e.getUniqueId());
            if (last != null && tick - last < settings.trampleCooldown) continue;
            hs.trampled.put(e.getUniqueId(), tick);

            le.damage(settings.trampleBase + d * settings.tramplePerSpeed, h);
            le.setVelocity(le.getVelocity().add(new Vector(nx * settings.trampleKnockback, 0.25, nz * settings.trampleKnockback)));
            if (settings.trampleSound) {
                h.getWorld().playSound(e.getLocation(), Sound.ENTITY_HORSE_STEP_WOOD, SoundCategory.NEUTRAL, 1.0f, 0.6f);
                h.getWorld().playSound(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.PLAYERS, 0.8f, 0.8f);
            }
            h.getWorld().spawnParticle(Particle.CLOUD, e.getLocation().add(0, 0.2, 0), 6, 0.3, 0.1, 0.3, 0.05);
        }
        hs.trampled.values().removeIf(t -> tick - t > 200);
    }

    private void setHorseSpeedModifier(AbstractHorse h, double amount) {
        AttributeInstance inst = h.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (inst == null) return;
        AttributeModifier current = null;
        for (AttributeModifier m : inst.getModifiers()) {
            if (m.getUniqueId().equals(HORSE_UUID)) current = m;
        }
        if (current != null && Math.abs(current.getAmount() - amount) < 0.02) return;
        if (current == null && amount > -0.02) return;
        if (current != null) inst.removeModifier(current);
        if (amount < -0.001) {
            inst.addTransientModifier(new AttributeModifier(HORSE_UUID, "mbcombat.gait", amount,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
    }

    public boolean hasPending(Player p) {
        return pending.containsKey(p.getUniqueId());
    }

    public java.util.List<Map.Entry<UUID, Pending>> pendingStrikes() {
        return new ArrayList<>(pending.entrySet());
    }

    /** Починає замах: напрямок фіксується, шкода завдається через ticks тіків. */
    public void startStrike(Player attacker, LivingEntity target, double damage, int ticks) {
        AimState st = state(attacker);
        Direction dir = st.direction();
        Pending pd = new Pending(target.getUniqueId(), dir, damage, attacker.isSprinting());
        st.forcedDir = dir;
        pd.task = Bukkit.getScheduler().runTaskLater(this, () -> executeStrike(attacker), Math.max(1, ticks));
        pending.put(attacker.getUniqueId(), pd);
    }

    /** Скасовує замах (парирування, переривання, вихід гравця). */
    public void cancelStrike(Player attacker) {
        Pending pd = pending.remove(attacker.getUniqueId());
        if (pd != null && pd.task != null) pd.task.cancel();
        AimState st = states.get(attacker.getUniqueId());
        if (st != null) st.forcedDir = null;
    }

    private void executeStrike(Player attacker) {
        Pending pd = pending.remove(attacker.getUniqueId());
        if (pd == null) return;
        AimState st = state(attacker);
        try {
            if (!attacker.isOnline() || attacker.isDead()) return;
            ItemStack held = attacker.getInventory().getItemInMainHand();
            if (!isWeapon(held)) return;
            Entity e = Bukkit.getEntity(pd.target);
            if (!(e instanceof LivingEntity t) || t.isDead() || !t.getWorld().equals(attacker.getWorld())) return;
            WeaponType w = weaponOf(held);
            double reach = (w != null ? w.reach : 3.0) + 1.3;     // запас, якщо ціль трохи відступила
            if (attacker.getEyeLocation().toVector().distance(t.getBoundingBox().getCenter()) > reach) return;
            st.delayedHit = true;
            try {
                t.damage(pd.damage, attacker);
            } finally {
                st.delayedHit = false;
            }
            if (st.lastHitTick == tick) applyAttackAftermath(attacker, t, pd.sprinting);
        } finally {
            st.forcedDir = null;
        }
    }

    /**
     * Те, що ванільний удар робить після влучання, а наш удар із замахом (ми скасовуємо ванільний) ні:
     * відкидання (чари і спринт), знос зброї, втома і скидання спринту.
     */
    public void applyAttackAftermath(Player attacker, LivingEntity target, boolean wasSprinting) {
        ItemStack held = attacker.getInventory().getItemInMainHand();
        GameMode mode = attacker.getGameMode();

        // відкидання: рівень чарів Knockback + 1 за удар зі спринту, сила 0.5 за рівень
        int kb = held.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.KNOCKBACK) + (wasSprinting ? 1 : 0);
        if (kb > 0) {
            double yaw = Math.toRadians(attacker.getLocation().getYaw());
            Vector forward = new Vector(-Math.sin(yaw), 0.0, Math.cos(yaw));
            double strength = kb * 0.5;
            var res = target.getAttribute(Attribute.GENERIC_KNOCKBACK_RESISTANCE);
            if (res != null) strength *= Math.max(0.0, 1.0 - res.getValue());
            if (strength > 0.0) {
                Vector v = target.getVelocity();
                double vy = target.isOnGround() ? Math.min(0.4, v.getY() / 2.0 + strength) : v.getY();
                target.setVelocity(new Vector(v.getX() / 2.0 + forward.getX() * strength, vy,
                        v.getZ() / 2.0 + forward.getZ() * strength));
            }
            // нападник трохи гальмує і втрачає спринт
            Vector av = attacker.getVelocity();
            attacker.setVelocity(new Vector(av.getX() * 0.6, av.getY(), av.getZ() * 0.6));
            attacker.setSprinting(false);
        }

        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return;

        // втома: 0.1 за удар
        attacker.setExhaustion(attacker.getExhaustion() + 0.1f);

        // знос зброї на 1 одиницю з урахуванням міцності (Unbreaking)
        if (held.getType().getMaxDurability() > 0 && held.hasItemMeta()
                && held.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable dm && !dm.isUnbreakable()) {
            int unb = held.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.DURABILITY);
            if (unb == 0 || java.util.concurrent.ThreadLocalRandom.current().nextInt(unb + 1) == 0) {
                dm.setDamage(dm.getDamage() + 1);
                if (dm.getDamage() >= held.getType().getMaxDurability()) {
                    attacker.getInventory().setItemInMainHand(null);
                    attacker.getWorld().playSound(attacker.getLocation(), Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 0.8f, 1.0f);
                } else {
                    held.setItemMeta(dm);
                }
            }
        }
    }

    /** Повідомлення над хотбаром; міцність не перекриває його ~3 секунди. */
    public void msg(Player p, Component text) {
        state(p).msgUntil = tick + 60;
        p.sendActionBar(text);
    }

    /** Орієнтація текстури вздовж польоту: вістря (верхній правий кут текстури) дивиться за напрямком руху. */
    private Transformation orientThrown(Vector velocity) {
        Vector3f d = new Vector3f((float) velocity.getX(), (float) velocity.getY(), (float) velocity.getZ());
        if (d.lengthSquared() < 1.0e-6f) d.set(0, 0, 1);
        d.normalize();
        Vector3f up = Math.abs(d.y) > 0.99f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
        Vector3f n = new Vector3f(d).cross(up).normalize();      // нормаль до площини текстури (убік)
        Vector3f u = new Vector3f(n).cross(d).normalize();       // "угору" у площині текстури
        Matrix3f world = new Matrix3f(d.x, d.y, d.z, u.x, u.y, u.z, n.x, n.y, n.z);
        float r = (float) Math.sqrt(0.5);
        // осі текстури: вістря (1,1,0)/√2, поперек (-1,1,0)/√2, нормаль (0,0,1)
        Matrix3f local = new Matrix3f(r, r, 0, -r, r, 0, 0, 0, 1);
        Matrix3f rot = new Matrix3f(world).mul(new Matrix3f(local).transpose());
        Quaternionf q = rot.getNormalizedRotation(new Quaternionf());
        float sc = (float) settings.throwScale;
        Vector3f shift = new Vector3f(-d.x * (float) settings.throwBackShift,
                (float) settings.throwOffsetY - d.y * (float) settings.throwBackShift,
                -d.z * (float) settings.throwBackShift);
        return new Transformation(shift, q, new Vector3f(sc, sc, sc), new Quaternionf());
    }

    /** Метальна зброя: справжній тризуб (прозорий у ресурспаку) + ItemDisplay із текстурою зброї, що летить разом. */
    public void attachThrownDisplay(org.bukkit.entity.AbstractArrow proj, ItemStack item, double damage) {
        if (item == null) return;
        ItemDisplay display = null;
        if (settings.throwDisplay) {
            ItemStack shown = item.clone();
            shown.setAmount(1);
            display = proj.getWorld().spawn(proj.getLocation(), ItemDisplay.class, e -> {
                e.setItemStack(shown);
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                e.setTransformation(orientThrown(proj.getVelocity()));
                e.setInterpolationDuration(2);
                e.setPersistent(false);
            });
            proj.addPassenger(display);
        }
        thrown.put(proj, new Thrown(proj, display, damage));
    }

    public Double thrownDamage(org.bukkit.entity.AbstractArrow proj) {
        Thrown t = thrown.get(proj);
        return t == null ? null : t.damage;
    }

    /** Після влучання в істоту: на тік пізніше (щоб шкода встигла завдатись) прибираємо снаряд. */
    public void removeThrownLater(org.bukkit.entity.AbstractArrow proj) {
        if (!thrown.containsKey(proj)) return;
        Bukkit.getScheduler().runTask(this, () -> {
            Thrown t = thrown.remove(proj);
            if (t == null) return;
            if (t.display != null) t.display.remove();
            proj.remove();
        });
    }

    private void tickThrown() {
        if (thrown.isEmpty()) return;
        var it = thrown.entrySet().iterator();
        while (it.hasNext()) {
            Thrown t = it.next().getValue();
            org.bukkit.entity.AbstractArrow proj = t.proj;
            if (!proj.isValid() || (t.display != null && !t.display.isValid())) {
                if (t.display != null) t.display.remove();
                it.remove();
                continue;
            }
            if (proj.isInBlock()) {
                // встромилась у блок: лишається стирчати stay-ticks, потім зникає
                if (++t.stuck > settings.throwStayTicks) {
                    if (t.display != null) t.display.remove();
                    proj.remove();
                    it.remove();
                }
                continue;
            }
            if (t.display != null && proj.getVelocity().lengthSquared() > 1.0e-4) {
                t.display.setTransformation(orientThrown(proj.getVelocity()));
                t.display.setInterpolationDelay(0);
            }
        }
    }

    private WeaponSpec specCached(String text) {
        if (specObjCache.size() > 512) specObjCache.clear();
        return specObjCache.computeIfAbsent(text, WeaponSpec::parse);
    }

    /** Зброя з міцністю в основній руці: [поточна, максимальна] або null. */
    private int[] durabilityOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        var pdc = item.getItemMeta().getPersistentDataContainer();
        String text = pdc.get(specKey, PersistentDataType.STRING);
        if (text == null) return null;
        int max = specCached(text).durability;
        if (max <= 0) return null;
        Integer cur = pdc.get(durKey, PersistentDataType.INTEGER);
        return new int[]{cur == null ? max : Math.min(cur, max), max};
    }

    /** Знос на 1 за влучання; при 0 зброя ламається. */
    public void wearWeapon(Player p) {
        GameMode mode = p.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return;
        ItemStack held = p.getInventory().getItemInMainHand();
        int[] d = durabilityOf(held);
        if (d == null) return;
        int left = d[0] - 1;
        if (left <= 0) {
            p.getInventory().setItemInMainHand(null);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, SoundCategory.PLAYERS, 0.9f, 1.0f);
            msg(p, Component.text("Зброя зламалась!", NamedTextColor.RED));
            state(p).durShown = -2;
            return;
        }
        ItemMeta meta = held.getItemMeta();
        meta.getPersistentDataContainer().set(durKey, PersistentDataType.INTEGER, left);
        held.setItemMeta(meta);
    }

    /** Напис міцності на екрані, зсунутий вліво від хотбару (зсув робить шрифт mbcombat:shift з ресурспака). */
    private void tickDurabilityHud(Player p, AimState st) {
        int[] d = settings.durHud ? durabilityOf(p.getInventory().getItemInMainHand()) : null;
        if (d == null) {
            if (st.durShown != -2) {
                st.durShown = -2;
                if (tick < st.msgUntil) return;
                p.sendActionBar(Component.empty());
            }
            return;
        }
        if (tick < st.msgUntil) {          // на екрані інше повідомлення плагіна: не перекриваємо
            st.durShown = -1;                // після нього покажемо міцність знову
            return;
        }
        if (st.durShown == d[0] && tick % 40 != 0) return;
        st.durShown = d[0];
        NamedTextColor color = NamedTextColor.GRAY;
        Component bar = Component.empty();
        if (settings.durHudShift > 0) {
            bar = bar.append(Component.text("\uE100".repeat(settings.durHudShift))
                    .font(net.kyori.adventure.key.Key.key("mbcombat:shift")));
        }
        bar = bar.append(Component.text(d[0] + "/" + d[1], color).font(net.kyori.adventure.key.Key.key("minecraft:default")));
        p.sendActionBar(bar);
    }

    /** Стаки власної зброї більші за дозволений ліміт розбиваються на кілька стаків. */
    private void enforceStackLimit(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack it = inv.getItem(slot);
            if (it == null || it.getAmount() <= 1 || it.getType() != settings.weaponBaseMaterial || !it.hasItemMeta()) continue;
            String text = it.getItemMeta().getPersistentDataContainer().get(specKey, PersistentDataType.STRING);
            if (text == null) continue;
            int max = specCached(text).maxStack;
            if (it.getAmount() <= max) continue;
            int excess = it.getAmount() - max;
            it.setAmount(max);
            while (excess > 0) {
                int free = inv.firstEmpty();
                ItemStack part = it.clone();
                part.setAmount(Math.min(excess, max));
                excess -= part.getAmount();
                if (free < 0 || free >= 36) p.getWorld().dropItemNaturally(p.getLocation(), part);
                else inv.setItem(free, part);
            }
        }
    }

    /** Збиває вершника з коня і на кілька секунд забороняє сісти назад. */
    public void unseat(Player rider) {
        if (!(rider.getVehicle() instanceof AbstractHorse)) return;
        rider.leaveVehicle();
        state(rider).remountBlockedUntil = tick + settings.horseRemountTicks;
        rider.setVelocity(rider.getVelocity().add(new Vector(0, 0.35, 0)));
        rider.getWorld().playSound(rider.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.PLAYERS, 1.0f, 0.7f);
        msg(rider, Component.text("Вас збито з коня!", NamedTextColor.RED));
    }

    public boolean mountBlocked(Player p) {
        return tick < state(p).remountBlockedUntil;
    }

    private void releaseHorse(UUID id) {
        horses.remove(id);
        Entity e = Bukkit.getEntity(id);
        if (e instanceof AbstractHorse h) setHorseSpeedModifier(h, 0.0);
    }

    private void tickAll() {
        tick++;
        tickThrown();
        java.util.Set<UUID> riddenNow = new java.util.HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            AimState st = state(p);

            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                st.drawTicks = 0;
                hideHud(p, st);
                continue;
            }

            // приціл відстежуємо завжди, щоб напрямок був актуальний у момент удару
            st.update(p, settings);
            st.trackMotion(p);
            st.cdSample = p.getCooledAttackStrength(0.5f);
            if (tick % 5 == 0 && isActive(p)) tickDurabilityHud(p, st);
            if (tick % 20 == 0) enforceStackLimit(p);
            if (settings.horseEnabled && isActive(p) && p.getVehicle() instanceof AbstractHorse horse
                    && p.equals(horse.getPassengers().isEmpty() ? null : horse.getPassengers().get(0))) {
                riddenNow.add(horse.getUniqueId());
                tickHorse(p, horse);
            }
            {
                WeaponType wt = isActive(p) ? weaponOf(p.getInventory().getItemInMainHand()) : null;
                double penalty = wt == null ? 0.0
                        : Math.min(settings.weightMaxPenalty, wt.weight * settings.weightPenaltyPerPoint);
                applyWeight(p, st, penalty);
            }

            PlayerInventory inv = p.getInventory();
            Material main = inv.getItemInMainHand().getType();
            Material off = inv.getItemInOffHand().getType();

            // лук: показуємо приціл, поки тятива натягнута
            boolean bowInHand = main == Material.BOW || (off == Material.BOW && main == Material.AIR);
            boolean drawing = settings.archEnabled && isActive(p)
                    && bowInHand && p.isHandRaised() && !p.isBlocking();
            if (drawing) {
                st.drawTicks++;
                if (settings.archCrosshair && settings.useFont) {
                    double force = Archery.force(st.drawTicks, settings.archFullTicks);
                    int level = Archery.level(settings,
                            Archery.spread(settings, force, st.moveFactor(p), st.drawTicks));
                    if (!st.hudShown || st.shownLevel != level || tick - st.lastHudTick >= settings.refreshTicks) {
                        hud.showCrosshair(p, level);
                        st.hudShown = true;
                        st.shownLevel = level;
                        st.shownSword = null;
                        st.shownShield = null;
                        st.lastHudTick = tick;
                    }
                    continue;
                }
            } else {
                st.drawTicks = 0;
            }

            WeaponType heldType = weaponOf(inv.getItemInMainHand());
            if (heldType != null && heldType.brace && isActive(p)) tickBrace(p, st, heldType);
            if (!isActive(p) || !isWeapon(inv.getItemInMainHand())) {
                hideHud(p, st);
                continue;
            }

            // виставлений спис: приціл як остання стадія прицілу лука; під час перезарядки він
            // розширюється і звужується назад, коли удар знову готовий
            if (heldType != null && heldType.brace && settings.braceIndicator
                    && tick - st.braceUseTick <= settings.braceHoldTicks) {
                int level = 0;
                if (tick < st.braceReadyTick && heldType.braceCooldown > 0) {
                    double left = (st.braceReadyTick - tick) / (double) heldType.braceCooldown;
                    level = (int) Math.round(Math.min(1.0, left) * (Settings.CROSSHAIR_LEVELS - 1));
                }
                if (settings.useFont) {
                    if (!st.hudShown || st.shownLevel != level || tick - st.lastHudTick >= settings.refreshTicks) {
                        hud.showCrosshair(p, level);
                        st.hudShown = true;
                        st.shownLevel = level;
                        st.shownSword = null;
                        st.shownShield = null;
                        st.lastHudTick = tick;
                    }
                } else if (tick - st.lastHudTick >= settings.refreshTicks) {
                    msg(p, Component.text(level == 0 ? "Спис виставлено" : "Спис перезаряджається",
                            level == 0 ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                    st.lastHudTick = tick;
                }
                continue;
            }

            // під час перезарядки щита його стрілка ховається
            boolean hasShield = off == Material.SHIELD && !(heldType != null && heldType.twoHanded)
                    && tick >= st.shieldReadyTick
                    && tick >= st.shieldBrokenUntil;
            Direction sword = st.direction();
            Direction shield = hasShield ? sword.opposite() : null;

            if (tick - st.enemyCheckTick >= 2) {
                st.enemyCheckTick = tick;
                st.lastEnemy = settings.useFont ? enemyDirection(p) : null;
            }
            Direction enemy = st.lastEnemy;

            boolean changed = !st.hudShown || st.shownSword != sword || st.shownShield != shield
                    || st.shownEnemy != enemy;
            if (changed || tick - st.lastHudTick >= settings.refreshTicks) {
                hud.show(p, sword, shield, enemy);
                st.hudShown = true;
                st.shownSword = sword;
                st.shownShield = shield;
                st.shownEnemy = enemy;
                st.shownLevel = -1;
                st.lastHudTick = tick;
            }
        }

        // коні без вершника: прибираємо модифікатор ходу
        if (!horses.isEmpty()) {
            for (UUID id : new ArrayList<>(horses.keySet())) {
                if (!riddenNow.contains(id)) releaseHorse(id);
            }
        }
    }

    /**
     * Удар розбігу: зброя виставлена (ПКМ утримується), гравець (або кінь під ним) біжить на ворога,
     * на відстані до braceRange блоків ворога протикає. Шкода росте зі швидкістю, потім перезарядка.
     */
    private void tickBrace(Player p, AimState st, WeaponType w) {
        if (tick - st.braceUseTick > settings.braceHoldTicks) return;   // ПКМ не утримується
        if (tick < st.braceReadyTick) return;
        if (settings.twoHandedRequireFree && w.twoHanded && !p.getInventory().getItemInOffHand().getType().isAir()) return;

        double speed = st.speed();
        if (speed < settings.braceMinSpeed) return;
        double[] mv = st.moveDir();

        boolean mounted = p.getVehicle() instanceof AbstractHorse;
        double range = settings.braceRange + (mounted ? settings.braceMountedRangeBonus : 0.0);

        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection();
        // рухаємось у бік погляду, а не боком чи назад
        double lh = Math.hypot(look.getX(), look.getZ());
        if (lh < 1.0e-6) return;
        double align = (mv[0] * look.getX() + mv[1] * look.getZ()) / lh;
        if (align < 0.6) return;

        RayTraceResult blk = p.getWorld().rayTraceBlocks(eye, look, range, FluidCollisionMode.NEVER, true);
        double max = blk != null && blk.getHitPosition() != null
                ? Math.min(range, blk.getHitPosition().distance(eye.toVector())) : range;
        RayTraceResult hit = p.getWorld().rayTraceEntities(eye, look, max, 0.3, e ->
                e != p && !e.equals(p.getVehicle()) && e instanceof LivingEntity le && !le.isDead()
                        && !le.isInvulnerable() && !p.getPassengers().contains(e)
                        && !(e instanceof Player pl && pl.getGameMode() == GameMode.SPECTATOR));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity target)) return;

        double base = p.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE) == null ? 1.0
                : p.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE).getValue();
        double speedMult = Math.min(settings.braceMaxMultiplier, 1.0 + speed * settings.braceSpeedScale);
        double damage = base * w.damage * w.braceDamage * speedMult
                * (mounted ? settings.braceMountedMultiplier : 1.0);

        if (target instanceof AbstractHorse) damage *= settings.horseChargeVsHorse;

        st.braceReadyTick = tick + w.braceCooldown;
        st.chargeHit = true;
        try {
            target.damage(damage, p);
        } finally {
            st.chargeHit = false;
        }

        // удар по коню або вершнику може збити вершника з сідла
        if (settings.horseKnockdown) {
            Entity rider = target instanceof AbstractHorse hh && !hh.getPassengers().isEmpty()
                    ? hh.getPassengers().get(0) : (target.getVehicle() instanceof AbstractHorse ? target : null);
            if (rider instanceof Player rp && ThreadLocalRandom.current().nextDouble() < settings.horseChargeUnseat) {
                unseat(rp);
            }
        }

        // додатковий поштовх уздовж руху
        Vector push = new Vector(mv[0], 0, mv[1]).multiply(settings.braceKnockback * Math.min(2.0, 0.5 + speed * 3.0)).setY(0.15);
        target.setVelocity(target.getVelocity().add(push));

        Location at = target.getLocation().add(0, target.getHeight() * 0.6, 0);
        p.getWorld().spawnParticle(Particle.CRIT, at, 18, 0.2, 0.2, 0.2, 0.4);
        p.getWorld().playSound(at, Sound.ITEM_TRIDENT_HIT, SoundCategory.PLAYERS, settings.soundVolume, 0.7f);
        p.getWorld().playSound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, SoundCategory.PLAYERS, settings.soundVolume, 0.9f);
        if (settings.braceMessage) {
            msg(p, Component.text(mounted ? "Удар списом з коня!" : "Удар розбігу!", NamedTextColor.GOLD));
        }
    }

    /**
     * Звідки прийде удар найближчого ворога, що цілиться в нас, з погляду гравця.
     * Це напрямок, у який треба замахнутися мечем, щоб спарирувати.
     */
    private Direction enemyDirection(Player p) {
        if (!settings.enemyArrowEnabled || !data.enemyArrow(settings.enemyArrowEnabled)) return null;
        double range = settings.enemyArrowRange;
        Location mine = p.getEyeLocation();
        Player best = null;
        double bestDist = range;
        for (Entity e : p.getNearbyEntities(range, range, range)) {
            if (!(e instanceof Player o) || o.isDead() || o.getGameMode() == GameMode.SPECTATOR || !isActive(o)) continue;
            if (!isWeapon(o.getInventory().getItemInMainHand())) continue;
            Location theirs = o.getEyeLocation();
            Vector to = mine.toVector().subtract(theirs.toVector());
            double dist = to.length();
            if (dist < 0.1 || dist >= bestDist) continue;
            if (theirs.getDirection().dot(to.multiply(1.0 / dist)) < settings.enemyArrowCos) continue;
            best = o;
            bestDist = dist;
        }
        if (best == null) return null;
        Direction d = state(best).direction();
        return settings.parryMirror ? d.mirrorHorizontal() : d;
    }

    private void hideHud(Player p, AimState st) {
        if (st.hudShown) {
            hud.hide(p);
            st.hudShown = false;
            st.shownSword = null;
            st.shownShield = null;
            st.shownEnemy = null;
            st.shownLevel = -1;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("§e/mbcombat <toggle|sensitivity|weapon|weapons|enemyarrow|reload>");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "toggle" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("Тільки для гравців.");
                    return true;
                }
                UUID id = p.getUniqueId();
                boolean nowDisabled = !data.isDisabled(id);
                data.setDisabled(id, nowDisabled); // зберігається і після перезапуску сервера
                if (nowDisabled) {
                    hideHud(p, state(p));
                    p.sendMessage("§cMbCombat вимкнено.");
                } else {
                    p.sendMessage("§aMbCombat увімкнено.");
                }
            }
            case "sensitivity" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("Тільки для гравців.");
                    return true;
                }
                handleSensitivity(p, args);
            }
            case "weapon" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("Тільки для гравців.");
                    return true;
                }
                handleWeapon(p, args);
            }
            case "enemyarrow" -> {
                if (!sender.hasPermission("mbcombat.admin")) {
                    sender.sendMessage("§cНемає прав.");
                    return true;
                }
                if (args.length >= 2 && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
                    boolean on = args[1].equalsIgnoreCase("on");
                    data.setEnemyArrow(on);
                    sender.sendMessage(on ? "§aСтрілку напрямку удару ворога увімкнено для всіх."
                            : "§eСтрілку напрямку удару ворога вимкнено для всіх.");
                } else {
                    sender.sendMessage("§7Стрілка напрямку удару ворога: "
                            + (data.enemyArrow(settings.enemyArrowEnabled) ? "§aувімкнена" : "§cвимкнена")
                            + "§7. Змінити: §f/mbcombat enemyarrow <on|off>");
                }
            }
            case "weapons" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("Тільки для гравців.");
                    return true;
                }
                if (!p.hasPermission("mbcombat.admin")) {
                    p.sendMessage("§cНемає прав.");
                    return true;
                }
                WeaponMenu.open(this, p);
            }
            case "reload" -> {
                if (!sender.hasPermission("mbcombat.admin")) {
                    sender.sendMessage("§cНемає прав.");
                    return true;
                }
                reloadConfig();
                settings = new Settings(getConfig());
                sender.sendMessage("§aКонфіг перезавантажено.");
            }
            default -> sender.sendMessage("§e/mbcombat <toggle|sensitivity|weapon|weapons|enemyarrow|reload>");
        }
        return true;
    }

    private static final String LORE_PREFIX = "§7Тип зброї: ";

    /** /mbcombat weapon <тип|none|list>: видає тип зброї предмету в руці. */
    private void handleWeapon(Player p, String[] args) {
        if (!p.hasPermission("mbcombat.admin")) {
            p.sendMessage("§cНемає прав.");
            return;
        }
        if (args.length < 2 || args[1].equalsIgnoreCase("list")) {
            p.sendMessage("§eТипи зброї (/mbcombat weapon <тип>, потримавши предмет у руці):");
            for (WeaponType w : settings.weapons.values()) {
                p.sendMessage("§7- §f" + w.id + " §7(" + w.name + "): шкода x" + fmt(w.damage)
                        + ", дальність " + fmt(w.reach)
                        + (w.twoHanded ? ", дві руки" : "") + (w.throwable ? ", метальна" : ""));
            }
            p.sendMessage("§7/mbcombat weapon none: прибрати тип зброї з предмета");
            return;
        }

        ItemStack item = p.getInventory().getItemInMainHand();
        if (item.getType().isAir()) {
            p.sendMessage("§cВізьміть предмет у руку.");
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            p.sendMessage("§cЦьому предмету не можна видати тип зброї.");
            return;
        }

        String arg = args[1].toLowerCase();
        List<String> lore = meta.getLore() == null ? new ArrayList<>() : new ArrayList<>(meta.getLore());
        lore.removeIf(l -> l.startsWith(LORE_PREFIX));

        if (arg.equals("none") || arg.equals("remove") || arg.equals("clear")) {
            meta.getPersistentDataContainer().remove(weaponKey);
            meta.setLore(lore.isEmpty() ? null : lore);
            item.setItemMeta(meta);
            p.sendMessage("§aТип зброї прибрано з предмета.");
            return;
        }

        WeaponType w = settings.weapons.get(arg);
        if (w == null) {
            p.sendMessage("§cНевідомий тип §f" + arg + "§c. Список: §f/mbcombat weapon list");
            return;
        }
        meta.getPersistentDataContainer().set(weaponKey, PersistentDataType.STRING, w.id);
        makeUnique(meta);
        lore.add(0, LORE_PREFIX + "§f" + w.name);
        meta.setLore(lore);
        if (!meta.hasDisplayName()) {
            meta.displayName(Component.text(w.name).decoration(TextDecoration.ITALIC, false));
        }
        item.setItemMeta(meta);
        p.sendMessage("§aПредмет тепер: §f" + w.name);
    }

    private void handleSensitivity(Player p, String[] args) {
        UUID id = p.getUniqueId();
        AimState st = state(p);
        double def = settings.sensitivity;

        if (args.length < 2) {
            Double own = data.sensitivity(id);
            p.sendMessage("§eЧутливість стрілки: §f" + fmt(own != null ? own : def)
                    + (own == null ? " §7(стандартна)" : " §7(стандартна: " + fmt(def) + ")"));
            p.sendMessage("§7Більше число = стрілка реагує на менші рухи камери. Діапазон "
                    + fmt(MIN_SENSITIVITY) + "–" + fmt(MAX_SENSITIVITY) + ".");
            p.sendMessage("§7/mbcombat sensitivity <число>  або  /mbcombat sensitivity reset");
            return;
        }

        String arg = args[1].toLowerCase();
        if (arg.equals("reset") || arg.equals("default")) {
            data.setSensitivity(id, null);
            st.sensitivityOverride = null;
            p.sendMessage("§aЧутливість скинуто до стандартної: §f" + fmt(def));
            return;
        }

        double value;
        try {
            value = Double.parseDouble(arg.replace(',', '.'));
        } catch (NumberFormatException ex) {
            p.sendMessage("§cВкажіть число, наприклад §f/mbcombat sensitivity 0.08§c, або §freset§c.");
            return;
        }
        if (!Double.isFinite(value) || value < MIN_SENSITIVITY || value > MAX_SENSITIVITY) {
            p.sendMessage("§cЧутливість має бути від " + fmt(MIN_SENSITIVITY) + " до " + fmt(MAX_SENSITIVITY) + ".");
            return;
        }
        data.setSensitivity(id, value);
        st.sensitivityOverride = value;
        p.sendMessage("§aЧутливість стрілки встановлено: §f" + fmt(value));
    }

    private static String fmt(double v) {
        return String.valueOf(Math.round(v * 1000.0) / 1000.0);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) return List.of("toggle", "sensitivity", "weapon", "weapons", "enemyarrow", "reload");
        if (args.length == 2 && args[0].equalsIgnoreCase("enemyarrow")) return List.of("on", "off");
        if (args.length == 2 && args[0].equalsIgnoreCase("weapon")) {
            List<String> ids = new ArrayList<>(settings.weapons.keySet());
            ids.add("list");
            ids.add("none");
            return ids;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("sensitivity")) {
            return List.of("reset", "0.03", "0.06", "0.10", "0.15");
        }
        return List.of();
    }
}
