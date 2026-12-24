package dev.mbcombat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.spigotmc.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;

public final class CombatListener implements Listener {
    private final MbCombat plugin;
    private final SwingAnimator animator;

    public CombatListener(MbCombat plugin) {
        this.plugin = plugin;
        this.animator = new SwingAnimator(plugin);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Settings s = plugin.settings();
        if (!s.useFont || !s.sendPack || s.packUrl.isEmpty()) return;
        try {
            byte[] hash = s.packSha1.isEmpty() ? null : HexFormat.of().parseHex(s.packSha1.trim());
            if (hash != null) {
                event.getPlayer().setResourcePack(s.packUrl, hash);
            } else {
                event.getPlayer().setResourcePack(s.packUrl);
            }
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("hud.resource-pack.sha1 має бути hex-рядком з 40 символів");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.forget(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) return;

        Settings s = plugin.settings();

        Player player = event.getPlayer();
        if (!plugin.isActive(player)) return;
        if (!plugin.isWeapon(player.getInventory().getItemInMainHand())) return;

        AimState state = plugin.state(player);
        long now = plugin.currentTick();

        WeaponType weapon = plugin.weaponOf(player.getInventory().getItemInMainHand());
        if (weapon != null && weapon.reach > 3.1) reachAttack(player, state, weapon, now);

        // Змах відкриває вікно парирування. Змах, яким ви щойно влучили або почали замах удару,
        // вікно не відкриває, інакше удар одразу парирував би відповідний удар.
        boolean winding = plugin.hasPending(player);
        if (s.parryEnabled && state.lastHitTick != now && !winding) {
            state.parryOpenTick = now;
            state.parryDir = state.direction();
            parryIncoming(player, state, s);
        }

        // Клієнт після промаху скидає шкалу удару, а сервер про це не знає. Повторюємо те саме,
        // інакше можна було б махнути повітрям і одразу вдарити на повну силу.
        if (s.cdRequire && s.cdMissReset && state.lastHitTick != now && !winding && !isMining(player)) {
            player.resetCooldown();
        }

        if (!s.animEnabled) return;
        if (now - state.lastSwingTick < s.animCooldown) return;
        if (isMining(player)) return;

        state.lastSwingTick = now;
        if (weapon != null && !weapon.sweep) {
            thrustEffect(player, weapon);
        } else {
            animator.play(player, state.direction(), weapon);
        }
    }

    /** Довга зброя (спис, піка): ванільний удар б'є лише на 3 блоки, тому далі б'ємо променем. */
    private void reachAttack(Player player, AimState state, WeaponType w, long now) {
        if (state.lastHitTick == now) return;                 // ванільний удар цього тіка вже влучив
        if (player.getCooledAttackStrength(0.5f) < Math.max(0.9, plugin.settings().cdMinimum)) return;
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();

        RayTraceResult blk = player.getWorld().rayTraceBlocks(eye, dir, w.reach, FluidCollisionMode.NEVER, true);
        double max = w.reach;
        if (blk != null && blk.getHitPosition() != null) {
            max = Math.min(max, blk.getHitPosition().distance(eye.toVector()));
        }
        RayTraceResult hit = player.getWorld().rayTraceEntities(eye, dir, max, 0.15, e ->
                e != player && !e.equals(player.getVehicle()) && e instanceof LivingEntity le
                        && !le.isDead() && !le.isInvulnerable()
                        && !(e instanceof Player pl && pl.getGameMode() == GameMode.SPECTATOR));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity target) || hit.getHitPosition() == null) return;
        if (hit.getHitPosition().distance(eye.toVector()) <= 3.0) return;   // у межах ванільної дальності

        double base = player.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE) == null ? 1.0
                : player.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE).getValue();
        float cd = player.getCooledAttackStrength(0.5f);
        base *= 0.2 + cd * cd * 0.8;
        int wind = windupTicks(w);
        if (wind > 0 && !plugin.hasPending(player)) {
            plugin.startStrike(player, target, base, wind);
        } else {
            boolean sprinting = player.isSprinting();
            state.reachHit = true;
            try {
                target.damage(base, player);
            } finally {
                state.reachHit = false;
            }
            if (state.lastHitTick == now) plugin.applyAttackAftermath(player, target, sprinting);
        }
        player.resetCooldown();
    }

    /** Випад списом/пікою: тонкий слід по лінії удару замість дуги. */
    private void thrustEffect(Player player, WeaponType w) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        Vector right = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() > 1.0e-6) right.normalize().multiply(0.25);
        Location start = eye.clone().add(dir.clone().multiply(0.8)).add(right).add(0, -0.25, 0);
        double length = Math.min(w.reach, 4.5) - 0.8;
        for (double d = 0; d <= length; d += 0.4) {
            player.getWorld().spawnParticle(Particle.CRIT, start.clone().add(dir.clone().multiply(d)),
                    1, 0.02, 0.02, 0.02, 0.0);
        }
        if (!w.swingSound.isEmpty()) {
            player.getWorld().playSound(eye, w.swingSound, SoundCategory.PLAYERS,
                    plugin.settings().soundVolume, (float) (1.2 * w.soundPitch));
        } else {
            player.getWorld().playSound(eye, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS,
                    plugin.settings().soundVolume, (float) (1.5 * w.soundPitch));
        }
    }

    /** Збиття з коня: сильний удар по вершнику може скинути його з сідла. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKnockdown(EntityDamageByEntityEvent event) {
        Settings s = plugin.settings();
        if (!s.horseEnabled || !s.horseKnockdown) return;
        if (!(event.getEntity() instanceof Player rider) || !plugin.isActive(rider)) return;
        if (!(rider.getVehicle() instanceof AbstractHorse)) return;
        if (event.getCause() != DamageCause.ENTITY_ATTACK && event.getCause() != DamageCause.PROJECTILE) return;
        if (event.getFinalDamage() < s.horseKnockdownDamage) return;
        if (ThreadLocalRandom.current().nextDouble() < s.horseKnockdownChance) plugin.unseat(rider);
    }

    /** Після збиття з коня кілька секунд не можна сісти назад. */
    @EventHandler(ignoreCancelled = true)
    public void onMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player p && event.getMount() instanceof AbstractHorse
                && plugin.settings().horseKnockdown && plugin.mountBlocked(p)) {
            event.setCancelled(true);
        }
    }

    /** Утримання ПКМ зі списом/пікою = зброя виставлена. Клієнт повторює ПКМ кожні ~4 тіки. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBraceInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        markBrace(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBraceInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        markBrace(event.getPlayer());
    }

    private void markBrace(Player player) {
        WeaponType w = plugin.weaponOf(player.getInventory().getItemInMainHand());
        if (w == null || !w.brace || !plugin.isActive(player)) return;
        if (plugin.settings().braceRequireMounted && !(player.getVehicle() instanceof AbstractHorse)) return;
        plugin.state(player).braceUseTick = plugin.currentTick();
    }

    /** Метальна зброя: права кнопка кидає один предмет як снаряд. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onThrow(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        WeaponType w = plugin.weaponOf(item);
        if (w == null || !w.throwable) return;

        event.setUseItemInHand(Event.Result.DENY);
        if (player.hasCooldown(item.getType())) return;
        player.setCooldown(item.getType(), w.throwCooldown);

        Vector velocity = player.getEyeLocation().getDirection().multiply(w.throwSpeed);
        org.bukkit.entity.Trident arrow = player.launchProjectile(org.bukkit.entity.Trident.class, velocity);
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        plugin.attachThrownDisplay(arrow, item, w.throwDamage);
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ARROW_SHOOT,
                SoundCategory.PLAYERS, 0.8f, 0.7f);
        player.swingMainHand();

        if (player.getGameMode() != GameMode.CREATIVE) {
            if (item.getAmount() <= 1) {
                player.getInventory().setItemInMainHand(null);
            } else {
                item.setAmount(item.getAmount() - 1);
            }
        }
    }

    private int windupTicks(WeaponType w) {
        Settings s = plugin.settings();
        if (!s.windupEnabled) return 0;
        return w != null && w.windup >= 0 ? w.windup : s.windupTicks;
    }

    /**
     * Замах: шкода від удару зброєю завдається не одразу, а через windup тіків (як у M&B).
     * Напрямок удару фіксується в момент кліку. Парирування, навпаки, спрацьовує миттєво.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onWindup(EntityDamageByEntityEvent event) {
        Settings s = plugin.settings();
        if (!s.windupEnabled) return;
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return;
        if (!(event.getDamager() instanceof Player attacker) || !plugin.isActive(attacker)) return;
        ItemStack held = attacker.getInventory().getItemInMainHand();
        if (!plugin.isWeapon(held)) return;
        AimState st = plugin.state(attacker);
        if (st.chargeHit || st.reachHit || st.delayedHit) return;
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        if (!s.windupMobs && !(victim instanceof Player)) return;

        int ticks = windupTicks(plugin.weaponOf(held));
        if (ticks <= 0) return;
        event.setCancelled(true);
        if (plugin.hasPending(attacker)) return;     // удар уже замахнутий
        plugin.startStrike(attacker, victim, event.getDamage(), ticks);
    }

    /** Тризуб-снаряд завдає фіксовану шкоду 8, тому підставляємо шкоду метальної зброї. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onThrownDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof AbstractArrow proj) {
            Double dmg = plugin.thrownDamage(proj);
            if (dmg != null) event.setDamage(dmg);
        }
    }

    /** Влучила в істоту: тризуб і його текстуру прибираємо (у блок вона встромляється). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onThrownHit(org.bukkit.event.entity.ProjectileHitEvent event) {
        if (event.getHitEntity() != null && event.getEntity() instanceof AbstractArrow proj) {
            plugin.removeThrownLater(proj);
        }
    }

    /** Знос власної зброї з міцністю: -1 за кожне влучання. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWear(EntityDamageByEntityEvent event) {
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return;
        if (event.getDamager() instanceof Player attacker && plugin.isActive(attacker)) {
            plugin.wearWeapon(attacker);
        }
    }

    /** Замах переривається, якщо по гравцю влучили (за налаштуванням windup.interrupt-on-damage). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInterrupt(EntityDamageByEntityEvent event) {
        if (!plugin.settings().windupInterrupt) return;
        if (event.getEntity() instanceof Player p && plugin.hasPending(p) && event.getFinalDamage() > 0.0) {
            plugin.cancelStrike(p);
        }
    }

    /** Миттєве парирування: щойно захисник замахнувся в потрібний бік, чужий удар з замахом скасовується. */
    private void parryIncoming(Player defender, AimState defState, Settings s) {
        if (!plugin.isActive(defender)) return;
        for (var en : plugin.pendingStrikes()) {
            MbCombat.Pending pd = en.getValue();
            if (!pd.target.equals(defender.getUniqueId())) continue;
            Player attacker = Bukkit.getPlayer(en.getKey());
            if (attacker == null || !plugin.isActive(attacker)) continue;
            Direction seen = s.parryMirror ? pd.dir.mirrorHorizontal() : pd.dir;
            if (seen != defState.parryDir) continue;
            plugin.cancelStrike(attacker);
            defState.parryOpenTick = -1000;
            doParry(defender, attacker, s);
            return;
        }
    }

    /**
     * Удар зброєю зараховується лише після повного відновлення (той меч під прицілом).
     * Сервер скидає шкалу ще до події, тому беремо значення, зняте на початку тіка.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCooldown(EntityDamageByEntityEvent event) {
        Settings s = plugin.settings();
        if (!s.cdRequire) return;
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return;
        if (!(event.getDamager() instanceof Player attacker) || !plugin.isActive(attacker)) return;
        if (!plugin.isWeapon(attacker.getInventory().getItemInMainHand())) return;

        AimState st = plugin.state(attacker);
        if (st.chargeHit || st.reachHit || st.delayedHit) return;   // ці удари мають власні перезарядки

        var attr = attacker.getAttribute(Attribute.GENERIC_ATTACK_SPEED);
        double speed = attr == null ? 4.0 : Math.max(0.1, attr.getValue());
        double effective = st.cdSample + s.cdToleranceTicks * speed / 20.0;
        if (effective < s.cdMinimum) event.setCancelled(true);
    }

    /** Двуручна зброя не б'є, поки в іншій руці щось тримають. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTwoHanded(EntityDamageByEntityEvent event) {
        Settings s = plugin.settings();
        if (!s.twoHandedRequireFree) return;
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return;
        if (!(event.getDamager() instanceof Player attacker)) return;
        WeaponType w = plugin.weaponOf(attacker.getInventory().getItemInMainHand());
        if (w == null || !w.twoHanded) return;
        if (attacker.getInventory().getItemInOffHand().getType().isAir()) return;
        event.setCancelled(true);
        if (s.twoHandedMessage) {
            plugin.msg(attacker, Component.text("Ця зброя потребує обидві руки", NamedTextColor.RED));
        }
    }

    /** Металевий дзвін при влучанні мечем. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        Settings s = plugin.settings();
        DamageCause cause = event.getCause();
        if (cause != DamageCause.ENTITY_ATTACK && cause != DamageCause.ENTITY_SWEEP_ATTACK) return;
        if (!(event.getDamager() instanceof Player attacker) || !plugin.isActive(attacker)) return;
        if (!plugin.isWeapon(attacker.getInventory().getItemInMainHand())) return;

        // влучання зараховано: цей змах уже не може слугувати парируванням
        AimState attackerState = plugin.state(attacker);
        attackerState.lastHitTick = plugin.currentTick();
        attackerState.parryOpenTick = -1000;

        if (!s.hitSound) return;
        WeaponType hw = plugin.weaponOf(attacker.getInventory().getItemInMainHand());
        if (hw != null && !hw.hitSound.isEmpty()) {
            event.getEntity().getWorld().playSound(event.getEntity().getLocation(), hw.hitSound,
                    SoundCategory.PLAYERS, s.soundVolume * 0.8f, (float) hw.soundPitch);
        } else {
            event.getEntity().getWorld().playSound(event.getEntity().getLocation(),
                    Sound.ITEM_TRIDENT_HIT, SoundCategory.PLAYERS, s.soundVolume * 0.6f,
                    (float) (1.7 * (hw == null ? 1.0 : hw.soundPitch)));
        }
    }

    /**
     * Парирування: якщо захисник замахнувся мечем у той самий бік, звідки йде удар, у короткому
     * вікні перед ударом, удар повністю блокується. Нападника трохи відкидає, лунає дзвін і летять іскри.
     * Виконується раніше за щит і всі множники шкоди.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onParry(EntityDamageByEntityEvent event) {
        Settings s = plugin.settings();
        if (!s.parryEnabled) return;
        if (event.getCause() != DamageCause.ENTITY_ATTACK) return;
        if (!(event.getEntity() instanceof Player defender) || !(event.getDamager() instanceof Player attacker)) return;
        if (!plugin.isActive(defender) || !plugin.isActive(attacker)) return;
        if (!plugin.isWeapon(defender.getInventory().getItemInMainHand())) return;
        if (!plugin.isWeapon(attacker.getInventory().getItemInMainHand())) return;

        AimState defState = plugin.state(defender);
        long now = plugin.currentTick();
        if (defState.parryOpenTick < 0 || now - defState.parryOpenTick > s.parryWindow) return;

        // супротивник стоїть обличчям до нас, тому ліво/право дзеркальні
        Direction attackDir = plugin.state(attacker).direction();
        Direction seen = s.parryMirror ? attackDir.mirrorHorizontal() : attackDir;
        if (seen != defState.parryDir) return;

        // парирувано
        event.setCancelled(true);
        defState.parryOpenTick = -1000;
        doParry(defender, attacker, s);
    }

    /** Наслідки парирування: відкидання нападника, іскри, звук, повідомлення. */
    private void doParry(Player defender, Player attacker, Settings s) {

        Vector away = attacker.getLocation().toVector().subtract(defender.getLocation().toVector());
        away.setY(0);
        boolean hasAway = away.lengthSquared() > 1.0e-6;
        if (hasAway) away.normalize();

        // невелике відкидання нападника
        if (hasAway && s.parryKnockback > 0.0) {
            Vector push = away.clone().multiply(s.parryKnockback).setY(0.08);
            attacker.setVelocity(attacker.getVelocity().add(push));
        }

        Location spark = defender.getLocation().add(0, 1.3, 0);
        if (hasAway) spark.add(away.clone().multiply(0.7));

        if (s.parrySparks) {
            spark.getWorld().spawnParticle(Particle.FIREWORKS_SPARK, spark, 22, 0.12, 0.12, 0.12, 0.18);
            spark.getWorld().spawnParticle(Particle.CRIT, spark, 12, 0.12, 0.12, 0.12, 0.55);
        }
        if (s.parrySound) {
            float v = s.soundVolume;
            spark.getWorld().playSound(spark, Sound.BLOCK_ANVIL_LAND, SoundCategory.PLAYERS, v * 0.45f, 2.0f);
            spark.getWorld().playSound(spark, Sound.ITEM_TRIDENT_HIT, SoundCategory.PLAYERS, v * 0.9f, 1.45f);
            spark.getWorld().playSound(spark, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, v * 0.35f, 1.9f);
        }
        if (s.parryMessage) {
            plugin.msg(defender, Component.text("Парирування!", NamedTextColor.GREEN));
            plugin.msg(attacker, Component.text("Ваш удар парирували", NamedTextColor.RED));
        }
    }

    /** Права кнопка з щитом нічого не піднімає: щит працює лише через напрямок удару. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUseShield(PlayerInteractEvent event) {
        Settings s = plugin.settings();
        if (!s.shieldDisableVanilla) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.SHIELD) return;
        if (!plugin.isActive(event.getPlayer())) return;
        event.setUseItemInHand(Event.Result.DENY);
    }

    /** Запасний захист: якщо щит якось таки піднятий, ванільне блокування шкоди все одно скасовується. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanillaBlock(EntityDamageEvent event) {
        Settings s = plugin.settings();
        if (!s.shieldDisableVanilla) return;
        if (!(event.getEntity() instanceof Player victim) || !plugin.isActive(victim)) return;
        if (event.isApplicable(DamageModifier.BLOCKING) && event.getDamage(DamageModifier.BLOCKING) < 0.0) {
            event.setDamage(DamageModifier.BLOCKING, 0.0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        DamageCause cause = event.getCause();
        if (cause != DamageCause.ENTITY_ATTACK && cause != DamageCause.ENTITY_SWEEP_ATTACK) return;
        if (!plugin.isActive(victim)) return;

        Settings s = plugin.settings();
        if (!plugin.isWeapon(victim.getInventory().getItemInMainHand())) return;
        if (victim.getInventory().getItemInOffHand().getType() != Material.SHIELD) return;

        if (event.getDamager() instanceof AbstractHorse) return;   // топтання щитом не блокується
        WeaponType victimWeapon = plugin.weaponOf(victim.getInventory().getItemInMainHand());
        if (victimWeapon != null && victimWeapon.twoHanded) return;

        AimState victimState = plugin.state(victim);
        long now = plugin.currentTick();
        // щит зламаний або на перезарядці після попереднього спрацювання
        if (now < victimState.shieldBrokenUntil) return;
        if (now < victimState.shieldReadyTick) return;

        // стрілка щита — протилежна до стрілки меча
        Direction shieldDir = victimState.direction().opposite();

        Direction attackDir;
        Entity damager = event.getDamager();
        if (damager instanceof Player attacker && plugin.isActive(attacker)) {
            attackDir = plugin.state(attacker).direction();
        } else if (damager instanceof LivingEntity && s.affectMobs) {
            attackDir = Direction.values()[ThreadLocalRandom.current().nextInt(Direction.values().length)];
        } else {
            return;
        }

        // супротивник стоїть обличчям до нас, тому ліво/право дзеркальні
        Direction seen = s.mirrorHorizontal ? attackDir.mirrorHorizontal() : attackDir;
        if (seen != shieldDir) return;

        double incoming = event.getDamage();
        event.setDamage(incoming * (1.0 - s.shieldReduction));
        victimState.shieldReadyTick = now + s.shieldCooldownTicks;
        if (s.blockSound) {
            victim.getWorld().playSound(victim.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.5f, 1.6f);
        }
        double shieldMult = 1.0;
        if (damager instanceof Player pa) {
            ItemStack held = pa.getInventory().getItemInMainHand();
            WeaponType aw = plugin.weaponOf(held);
            if (aw != null) shieldMult = aw.shieldDamage;
            else if (held.getType().name().endsWith("_AXE")) shieldMult = s.axeShieldDamage;
        }
        damageShield(victim, victimState, incoming * shieldMult, now, s);
    }

    /** Поточна міцність щита з урахуванням повільного відновлення. */
    private double shieldHp(AimState st, long now, Settings s) {
        if (st.shieldHp < 0) return s.shieldMaxHp;
        long since = now - st.shieldHpTick - s.shieldRegenDelay;
        if (since > 0 && s.shieldRegen > 0.0) {
            st.shieldHp = Math.min(s.shieldMaxHp, st.shieldHp + since / 20.0 * s.shieldRegen);
            st.shieldHpTick = now - s.shieldRegenDelay;
        }
        return st.shieldHp;
    }

    /** Кожен заблокований удар забирає міцність щита; на нулі щит ламається на кілька секунд. */
    private void damageShield(Player victim, AimState st, double amount, long now, Settings s) {
        if (s.shieldMaxHp <= 0.0) return;
        double hp = shieldHp(st, now, s) - amount;
        if (hp <= 0.0) {
            st.shieldBrokenUntil = now + s.shieldBreakTicks;
            st.shieldHp = s.shieldMaxHp * s.shieldRestoreFraction;
            st.shieldHpTick = st.shieldBrokenUntil;
            victim.setCooldown(Material.SHIELD, s.shieldBreakTicks);
            victim.getWorld().playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK,
                    SoundCategory.PLAYERS, s.soundVolume, 1.0f);
            if (s.shieldBreakMessage) {
                plugin.msg(victim, Component.text("Щит зламано!", NamedTextColor.RED));
            }
            return;
        }
        st.shieldHp = hp;
        st.shieldHpTick = now;
        if (s.shieldShowHp) {
            plugin.msg(victim, Component.text(
                    "Щит: " + Math.round(hp) + "/" + Math.round(s.shieldMaxHp), NamedTextColor.GRAY));
        }
    }

    /**
     * Шкода залежно від напрямку удару (вгору = випад, вниз = удар зверху, вбік = рубання)
     * і влучання в голову (мечем і стрілами). Виконується останнім, після щита.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        Settings s = plugin.settings();
        Entity damager = event.getDamager();

        double factor = 1.0;
        double pierce = 0.0;
        boolean headshot = false;

        if (event.getCause() == DamageCause.ENTITY_ATTACK && damager instanceof Player attacker
                && plugin.isActive(attacker)
                && plugin.isWeapon(attacker.getInventory().getItemInMainHand())) {
            if (plugin.state(attacker).chargeHit) {
                // удар розбігу: шкоду вже пораховано в MbCombat.tickBrace, тут лише пробиття броні
                WeaponType cw = plugin.weaponOf(attacker.getInventory().getItemInMainHand());
                if (cw != null) pierce = Math.min(0.95, 0.35 + cw.pierce);
            } else if (s.dirEnabled) {
                Direction d = plugin.state(attacker).direction();
                factor *= s.dirMultiplier(d);
                pierce = s.dirPierce(d);
            }
            WeaponType wt = plugin.state(attacker).chargeHit ? null
                    : plugin.weaponOf(attacker.getInventory().getItemInMainHand());
            if (wt != null) {
                factor *= wt.damage;
                pierce = Math.min(0.95, pierce + wt.pierce);
            }
            // верхи удар сильніший, чим швидше кінь
            if (s.horseEnabled && !plugin.state(attacker).chargeHit && attacker.getVehicle() instanceof AbstractHorse) {
                factor *= 1.0 + Math.min(s.horseMeleeMax, plugin.state(attacker).speed() * s.horseMeleeScale);
            }
            if (s.hsEnabled && s.hsMelee && (s.hsMobs || victim instanceof Player)) {
                headshot = isMeleeHeadshot(attacker, victim, s);
            }
        } else if (damager instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player shooter
                && plugin.isActive(shooter)) {
            if (s.hsEnabled && s.hsArrows && (s.hsMobs || victim instanceof Player)) {
                headshot = isHeadHeight(victim, arrow.getLocation().getY(), s);
            }
        } else {
            return;
        }

        if (headshot) factor *= s.hsMultiplier;
        if (factor != 1.0) {
            event.setDamage(event.getDamage() * factor);
        }
        if (pierce > 0.0 && event.isApplicable(DamageModifier.ARMOR)) {
            event.setDamage(DamageModifier.ARMOR, event.getDamage(DamageModifier.ARMOR) * (1.0 - pierce));
        }

        if (headshot) {
            Location head = victim.getEyeLocation();
            if (s.hsSound) {
                victim.getWorld().playSound(head, Sound.ENTITY_ARROW_HIT_PLAYER,
                        SoundCategory.PLAYERS, s.soundVolume, 1.25f);
            }
            if (s.hsParticles) {
                victim.getWorld().spawnParticle(Particle.CRIT, head, 12, 0.2, 0.2, 0.2, 0.3);
            }
        }
    }

    /** Розкид стріл: чим слабший натяг і чим більше рух, тим менш точний постріл. */
    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        Settings s = plugin.settings();
        if (!s.archEnabled) return;
        if (!(event.getEntity() instanceof Player player) || !plugin.isActive(player)) return;

        ItemStack bow = event.getBow();
        if (bow == null || bow.getType() != Material.BOW) return;

        AimState state = plugin.state(player);
        double spread = Archery.spread(s, event.getForce(), state.moveFactor(player), state.drawTicks);
        if (s.horseEnabled && player.getVehicle() instanceof AbstractHorse) {
            spread += s.horseMountedSpread * Math.min(1.0, state.speed() / 0.35);
        }
        if (spread < 0.01) return;

        Entity projectile = event.getProjectile();
        projectile.setVelocity(Archery.deviate(projectile.getVelocity(), spread, ThreadLocalRandom.current()));
    }

    /** Влучання мечем у голову: променем від очей нападника перевіряємо висоту точки влучання. */
    private boolean isMeleeHeadshot(Player attacker, LivingEntity victim, Settings s) {
        Location eye = attacker.getEyeLocation();
        BoundingBox box = victim.getBoundingBox().clone().expand(0.1);
        RayTraceResult hit = box.rayTrace(eye.toVector(), eye.getDirection(), 7.0);
        if (hit == null || hit.getHitPosition() == null) return false;
        return isHeadHeight(victim, hit.getHitPosition().getY(), s);
    }

    private boolean isHeadHeight(LivingEntity victim, double y, Settings s) {
        double headStart = victim.getLocation().getY() + victim.getEyeHeight() - s.hsZone;
        return y >= headStart;
    }

    /** true, якщо гравець б'є по блоку (копає), а не махає мечем по повітрю чи ворогу. */
    private boolean isMining(Player player) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult block = player.getWorld()
                .rayTraceBlocks(eye, dir, 4.5, FluidCollisionMode.NEVER, true);
        if (block == null || block.getHitPosition() == null) return false;

        double blockDist = block.getHitPosition().distance(eye.toVector());
        RayTraceResult entity = player.getWorld().rayTraceEntities(
                eye, dir, blockDist, 0.3, e -> e != player && e instanceof LivingEntity);
        return entity == null;
    }
}
