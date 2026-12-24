package dev.mbcombat;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Settings {
    // aim
    public final double sensitivity;
    public final double switchThreshold;
    public final double hysteresis;
    public final double maxMagnitude;
    public final double maxDeltaPerTick;

    // hud
    public final int refreshTicks;
    public final int stayMs;
    public final int spreadSpaces;
    public final int glyphSpaces;
    public final boolean bold;
    public final boolean useFont;
    public final String fontKey;
    public final boolean sendPack;
    public final String packUrl;
    public final String packSha1;
    public final TextColor swordColor;
    public final TextColor shieldColor;
    public final String glyphUp;
    public final String glyphDown;
    public final String glyphLeft;
    public final String glyphRight;

    // shield
    public final double shieldReduction;
    public final int shieldCooldownTicks;
    public final boolean mirrorHorizontal;
    public final boolean affectMobs;
    public final boolean blockSound;
    public final boolean shieldDisableVanilla;
    public final double shieldMaxHp;
    public final double shieldRegen;
    public final int shieldRegenDelay;
    public final int shieldBreakTicks;
    public final double shieldRestoreFraction;
    public final boolean shieldShowHp;
    public final boolean shieldBreakMessage;

    // зброя
    public final Map<String, WeaponType> weapons;
    public final boolean twoHandedRequireFree;
    public final boolean twoHandedMessage;

    // кінь
    public final boolean windupEnabled;
    public final boolean durHud;
    public final boolean braceRequireMounted;
    public final boolean throwDisplay;
    public final double throwScale;
    public final int throwStayTicks;
    public final double throwBackShift;
    public final double throwOffsetY;
    public final int durHudShift;
    public final int windupTicks;
    public final boolean windupMobs;
    public final boolean windupInterrupt;
    public final boolean horseEnabled;
    public final boolean trampleEnabled;
    public final double trampleMinSpeed;
    public final double trampleBase;
    public final double tramplePerSpeed;
    public final int trampleCooldown;
    public final double trampleKnockback;
    public final boolean trampleAffectsPlayers;
    public final boolean trampleAffectsMobs;
    public final boolean trampleSound;

    // стрілка напрямку удару ворога
    public final boolean enemyArrowEnabled;
    public final double enemyArrowRange;
    public final double enemyArrowCos;
    public final boolean horseGaitEnabled;
    public final int horseAccelTicks;
    public final double horseStartFraction;
    public final double horseMeleeScale;
    public final double horseMeleeMax;
    public final double horseMountedSpread;
    public final double horseChargeVsHorse;
    public final boolean horseKnockdown;
    public final double horseKnockdownDamage;
    public final double horseKnockdownChance;
    public final double horseChargeUnseat;
    public final int horseRemountTicks;
    public final double weightPenaltyPerPoint;
    public final double weightMaxPenalty;
    public final double axeShieldDamage;
    public final Material weaponBaseMaterial;

    // удар розбігу виставленою зброєю
    public final int braceHoldTicks;
    public final double braceMinSpeed;
    public final double braceRange;
    public final double braceSpeedScale;
    public final double braceMaxMultiplier;
    public final double braceMountedMultiplier;
    public final double braceMountedRangeBonus;
    public final double braceKnockback;
    public final boolean braceMessage;
    public final boolean braceIndicator;

    // вимога повного відновлення удару
    public final boolean cdRequire;
    public final double cdMinimum;
    public final double cdToleranceTicks;
    public final boolean cdMissReset;

    // parry (парирування мечем)
    public final boolean parryEnabled;
    public final int parryWindow;
    public final boolean parryMirror;
    public final double parryKnockback;
    public final boolean parrySound;
    public final boolean parrySparks;
    public final boolean parryMessage;

    // animation
    public final boolean animEnabled;
    public final int animTicks;
    public final int animCooldown;
    public final int pointsPerTick;
    public final double radius;
    public final double halfAngle;
    public final boolean sparks;
    public final double spriteScale;
    public final double vHalfAngle;
    public final double vRadius;
    public final double vSpriteScale;
    public final int vPointsPerTick;
    public final double vSideOffset;

    // sounds
    public final boolean swingSound;
    public final boolean hitSound;
    public final float soundVolume;

    // direction-based melee (M&B: вгору = випад, вниз = удар зверху, вбік = рубання)
    public final boolean dirEnabled;
    private final double[] dirMultiplier = new double[Direction.values().length];
    private final double[] dirPierce = new double[Direction.values().length];

    // headshots
    public final boolean hsEnabled;
    public final boolean hsMelee;
    public final boolean hsArrows;
    public final boolean hsMobs;
    public final boolean hsSound;
    public final boolean hsParticles;
    public final double hsMultiplier;
    public final double hsZone;

    // archery
    public static final int CROSSHAIR_LEVELS = 8;
    public final boolean archEnabled;
    public final boolean archCrosshair;
    public final double archMax;
    public final double archMin;
    public final double archMoving;
    public final int archFullTicks;
    public final int archFatigueStart;
    public final int archFatigueDuration;
    public final double archFatigueSpread;

    private final List<String> weaponSuffixes;

    public Settings(FileConfiguration c) {
        sensitivity = c.getDouble("aim.sensitivity", 0.06);
        switchThreshold = c.getDouble("aim.switch-threshold", 0.30);
        hysteresis = c.getDouble("aim.hysteresis", 0.15);
        maxMagnitude = c.getDouble("aim.max-magnitude", 0.85);
        maxDeltaPerTick = c.getDouble("aim.max-delta-per-tick", 45.0);

        refreshTicks = Math.max(1, c.getInt("hud.refresh-ticks", 8));
        stayMs = Math.max(100, c.getInt("hud.stay-ms", 600));
        spreadSpaces = Math.max(0, c.getInt("hud.spread-spaces", 4));
        glyphSpaces = Math.max(0, c.getInt("hud.glyph-spaces", 2));
        bold = c.getBoolean("hud.bold", true);
        useFont = c.getBoolean("hud.use-font", true);
        fontKey = c.getString("hud.font-key", "mbcombat:hud");
        sendPack = c.getBoolean("hud.resource-pack.send", false);
        packUrl = c.getString("hud.resource-pack.url", "");
        packSha1 = c.getString("hud.resource-pack.sha1", "");
        swordColor = color(c.getString("hud.sword-color", "#FFFFFF"), NamedTextColor.WHITE);
        shieldColor = color(c.getString("hud.shield-color", "#555555"), NamedTextColor.DARK_GRAY);
        glyphUp = c.getString("hud.glyph-up", "^");
        glyphDown = c.getString("hud.glyph-down", "\u2193");
        glyphLeft = c.getString("hud.glyph-left", "\u2190");
        glyphRight = c.getString("hud.glyph-right", "\u2192");

        shieldReduction = clamp01(c.getDouble("shield.damage-reduction", 0.15));
        shieldCooldownTicks = Math.max(0, c.getInt("shield.cooldown-ticks", 60));
        mirrorHorizontal = c.getBoolean("shield.mirror-horizontal", true);
        affectMobs = c.getBoolean("shield.affect-mobs", true);
        blockSound = c.getBoolean("shield.sound", true);
        shieldDisableVanilla = c.getBoolean("shield.disable-vanilla", true);
        shieldMaxHp = Math.max(0.0, c.getDouble("shield.hp", 30.0));
        shieldRegen = Math.max(0.0, c.getDouble("shield.hp-regen-per-second", 1.5));
        shieldRegenDelay = Math.max(0, c.getInt("shield.hp-regen-delay-ticks", 100));
        shieldBreakTicks = Math.max(1, c.getInt("shield.break-ticks", 160));
        shieldRestoreFraction = clamp01(c.getDouble("shield.break-restore-fraction", 0.5));
        shieldShowHp = c.getBoolean("shield.show-hp", true);
        shieldBreakMessage = c.getBoolean("shield.break-message", true);

        parryEnabled = c.getBoolean("parry.enabled", true);
        parryWindow = Math.max(1, c.getInt("parry.window-ticks", 8));
        parryMirror = c.getBoolean("parry.mirror-horizontal", true);
        parryKnockback = Math.max(0.0, c.getDouble("parry.knockback", 0.25));
        parrySound = c.getBoolean("parry.sound", true);
        parrySparks = c.getBoolean("parry.sparks", true);
        parryMessage = c.getBoolean("parry.message", true);

        animEnabled = c.getBoolean("animation.enabled", true);
        animTicks = Math.max(1, c.getInt("animation.duration-ticks", 5));
        animCooldown = Math.max(0, c.getInt("animation.cooldown-ticks", 6));
        pointsPerTick = Math.max(1, c.getInt("animation.points-per-tick", 3));
        radius = c.getDouble("animation.radius", 2.2);
        halfAngle = c.getDouble("animation.half-angle-degrees", 65.0);
        sparks = c.getBoolean("animation.sparks", true);
        spriteScale = c.getDouble("animation.sprite-scale", 0.0);
        vHalfAngle = c.getDouble("animation.vertical.half-angle-degrees", 42.0);
        vRadius = c.getDouble("animation.vertical.radius", 2.0);
        vSpriteScale = c.getDouble("animation.vertical.sprite-scale", 0.9);
        vPointsPerTick = Math.max(1, c.getInt("animation.vertical.points-per-tick", 2));
        vSideOffset = c.getDouble("animation.vertical.side-offset", 0.55);

        swingSound = c.getBoolean("sounds.swing", true);
        hitSound = c.getBoolean("sounds.hit", true);
        soundVolume = (float) Math.max(0.0, c.getDouble("sounds.volume", 0.8));

        dirEnabled = c.getBoolean("directions.enabled", true);
        dirMultiplier[Direction.UP.ordinal()] = Math.max(0.0, c.getDouble("directions.up.damage-multiplier", 0.9));
        dirPierce[Direction.UP.ordinal()] = clamp01(c.getDouble("directions.up.armor-pierce", 0.35));
        dirMultiplier[Direction.DOWN.ordinal()] = Math.max(0.0, c.getDouble("directions.down.damage-multiplier", 1.25));
        dirPierce[Direction.DOWN.ordinal()] = clamp01(c.getDouble("directions.down.armor-pierce", 0.0));
        dirMultiplier[Direction.LEFT.ordinal()] = Math.max(0.0, c.getDouble("directions.left.damage-multiplier", 1.0));
        dirPierce[Direction.LEFT.ordinal()] = clamp01(c.getDouble("directions.left.armor-pierce", 0.0));
        dirMultiplier[Direction.RIGHT.ordinal()] = Math.max(0.0, c.getDouble("directions.right.damage-multiplier", 1.0));
        dirPierce[Direction.RIGHT.ordinal()] = clamp01(c.getDouble("directions.right.armor-pierce", 0.0));

        hsEnabled = c.getBoolean("headshot.enabled", true);
        hsMelee = c.getBoolean("headshot.melee", true);
        hsArrows = c.getBoolean("headshot.arrows", true);
        hsMobs = c.getBoolean("headshot.mobs", true);
        hsSound = c.getBoolean("headshot.sound", true);
        hsParticles = c.getBoolean("headshot.particles", true);
        hsMultiplier = Math.max(1.0, c.getDouble("headshot.multiplier", 1.5));
        hsZone = Math.max(0.05, c.getDouble("headshot.head-zone", 0.25));

        archEnabled = c.getBoolean("archery.enabled", true);
        archCrosshair = c.getBoolean("archery.crosshair", true);
        archMax = Math.max(0.0, c.getDouble("archery.max-spread-degrees", 6.0));
        archMin = Math.max(0.0, c.getDouble("archery.min-spread-degrees", 0.0));
        archMoving = Math.max(0.0, c.getDouble("archery.moving-spread-degrees", 3.0));
        archFullTicks = Math.max(1, c.getInt("archery.full-draw-ticks", 20));
        archFatigueStart = Math.max(0, c.getInt("archery.fatigue.start-ticks", 50));
        archFatigueDuration = Math.max(1, c.getInt("archery.fatigue.duration-ticks", 60));
        archFatigueSpread = Math.max(0.0, c.getDouble("archery.fatigue.extra-spread-degrees", 4.0));

        Map<String, WeaponType> map = new LinkedHashMap<>();
        ConfigurationSection ws = c.getConfigurationSection("weapons");
        if (ws != null) {
            for (String key : ws.getKeys(false)) {
                ConfigurationSection w = ws.getConfigurationSection(key);
                if (w == null) continue;
                String id = key.toLowerCase();
                map.put(id, new WeaponType(id, w.getString("name", key),
                        Math.max(0.0, w.getDouble("damage", 1.0)),
                        Math.max(1.0, w.getDouble("reach", 3.0)),
                        clamp01(w.getDouble("pierce", 0.0)),
                        w.getBoolean("two-handed", false),
                        w.getBoolean("sweep", true),
                        w.getBoolean("throwable", false),
                        Math.max(0.0, w.getDouble("throw-damage", 8.0)),
                        Math.max(0.5, w.getDouble("throw-speed", 2.5)),
                        Math.max(0, w.getInt("throw-cooldown-ticks", 30)),
                        w.getBoolean("brace", false),
                        Math.max(0.0, w.getDouble("brace-damage", 1.8)),
                        Math.max(0, w.getInt("brace-cooldown-ticks", 60)),
                        Math.max(0.0, w.getDouble("shield-damage", 1.0)),
                        Math.max(0.0, w.getDouble("weight", 0.0)),
                        w.getString("swing-sound", WeaponSpec.SOUND_TYPE_SWING[WeaponSpec.soundTypeIndex(w.getString("sound-type", "normal"))]),
                        w.getString("hit-sound", WeaponSpec.SOUND_TYPE_HIT[WeaponSpec.soundTypeIndex(w.getString("sound-type", "normal"))]),
                        Math.max(0.1, w.getDouble("sound-pitch", WeaponSpec.SOUND_TYPE_PITCH[WeaponSpec.soundTypeIndex(w.getString("sound-type", "normal"))])),
                        w.getInt("windup-ticks", -1)));
            }
        }
        weapons = Collections.unmodifiableMap(map);
        Material base = Material.matchMaterial(c.getString("weapon-base-material", "STICK"));
        weaponBaseMaterial = base == null || base.isAir() ? Material.STICK : base;
        weightPenaltyPerPoint = Math.max(0.0, c.getDouble("weight.speed-penalty-per-point", 0.02));
        weightMaxPenalty = clamp01(c.getDouble("weight.max-penalty", 0.35));
        axeShieldDamage = Math.max(0.0, c.getDouble("shield.axe-damage-multiplier", 1.5));
        windupEnabled = c.getBoolean("windup.enabled", true);
        durHud = c.getBoolean("durability.show-hud", true);
        braceRequireMounted = c.getBoolean("brace.require-mounted", true);
        throwDisplay = c.getBoolean("throw-display.enabled", true);
        throwStayTicks = Math.max(0, c.getInt("throw-display.stay-ticks", 400));
        throwScale = Math.max(0.2, Math.min(5.0, c.getDouble("throw-display.scale", 1.5)));
        throwBackShift = Math.max(-2.0, Math.min(2.0, c.getDouble("throw-display.back-shift", 0.5)));
        throwOffsetY = Math.max(-2.0, Math.min(2.0, c.getDouble("throw-display.offset-y", -0.375)));
        durHudShift = Math.max(0, Math.min(8, c.getInt("durability.hud-shift", 3)));
        windupTicks = Math.max(0, c.getInt("windup.ticks", 10));
        windupMobs = c.getBoolean("windup.affects-mobs", true);
        windupInterrupt = c.getBoolean("windup.interrupt-on-damage", false);
        horseEnabled = c.getBoolean("horse.enabled", true);
        trampleEnabled = c.getBoolean("horse.trample.enabled", true);
        trampleMinSpeed = Math.max(0.05, c.getDouble("horse.trample.min-speed", 0.28));
        trampleBase = Math.max(0.0, c.getDouble("horse.trample.damage-base", 3.0));
        tramplePerSpeed = Math.max(0.0, c.getDouble("horse.trample.damage-per-speed", 12.0));
        trampleCooldown = Math.max(1, c.getInt("horse.trample.cooldown-ticks", 20));
        trampleKnockback = Math.max(0.0, c.getDouble("horse.trample.knockback", 0.7));
        trampleAffectsPlayers = c.getBoolean("horse.trample.affects-players", true);
        trampleAffectsMobs = c.getBoolean("horse.trample.affects-mobs", true);
        trampleSound = c.getBoolean("horse.trample.sound", true);

        enemyArrowEnabled = c.getBoolean("enemy-arrow.enabled", true);
        enemyArrowRange = Math.max(2.0, c.getDouble("enemy-arrow.range", 6.0));
        enemyArrowCos = Math.cos(Math.toRadians(Math.max(5.0, Math.min(90.0, c.getDouble("enemy-arrow.view-angle", 35.0)))));
        horseGaitEnabled = c.getBoolean("horse.gait.enabled", true);
        horseAccelTicks = Math.max(1, (int) Math.round(c.getDouble("horse.gait.accel-seconds", 3.0) * 20.0));
        horseStartFraction = clamp01(c.getDouble("horse.gait.start-fraction", 0.4));
        horseMeleeScale = Math.max(0.0, c.getDouble("horse.melee.speed-scale", 1.5));
        horseMeleeMax = Math.max(0.0, c.getDouble("horse.melee.max-bonus", 0.6));
        horseMountedSpread = Math.max(0.0, c.getDouble("horse.mounted-spread-degrees", 3.0));
        horseChargeVsHorse = Math.max(0.0, c.getDouble("horse.charge-vs-horse-multiplier", 1.5));
        horseKnockdown = c.getBoolean("horse.knockdown.enabled", true);
        horseKnockdownDamage = Math.max(0.0, c.getDouble("horse.knockdown.damage-threshold", 8.0));
        horseKnockdownChance = clamp01(c.getDouble("horse.knockdown.chance", 0.35));
        horseChargeUnseat = clamp01(c.getDouble("horse.knockdown.charge-chance", 0.7));
        horseRemountTicks = Math.max(0, c.getInt("horse.knockdown.remount-block-ticks", 40));
        twoHandedRequireFree = c.getBoolean("two-handed.require-free-offhand", true);
        twoHandedMessage = c.getBoolean("two-handed.message", true);

        braceHoldTicks = Math.max(1, c.getInt("brace.hold-ticks", 6));
        braceMinSpeed = Math.max(0.0, c.getDouble("brace.min-speed", 0.12));
        braceRange = Math.max(1.0, c.getDouble("brace.range", 3.0));
        braceSpeedScale = Math.max(0.0, c.getDouble("brace.speed-scale", 4.0));
        braceMaxMultiplier = Math.max(1.0, c.getDouble("brace.max-multiplier", 4.0));
        braceMountedMultiplier = Math.max(0.0, c.getDouble("brace.mounted-multiplier", 1.5));
        braceMountedRangeBonus = Math.max(0.0, c.getDouble("brace.mounted-range-bonus", 0.5));
        braceKnockback = Math.max(0.0, c.getDouble("brace.knockback", 0.8));
        braceMessage = c.getBoolean("brace.message", true);
        braceIndicator = c.getBoolean("brace.indicator", true);

        cdRequire = c.getBoolean("attack-cooldown.require-full", true);
        cdMinimum = clamp01(c.getDouble("attack-cooldown.minimum", 0.95));
        cdToleranceTicks = Math.max(0.0, c.getDouble("attack-cooldown.tolerance-ticks", 1.0));
        cdMissReset = c.getBoolean("attack-cooldown.reset-on-miss", true);

        List<String> suffixes = c.getStringList("weapon-suffixes");
        weaponSuffixes = suffixes.isEmpty() ? List.of("_SWORD") : suffixes;
    }

    public double dirMultiplier(Direction d) {
        return dirMultiplier[d.ordinal()];
    }

    public double dirPierce(Direction d) {
        return dirPierce[d.ordinal()];
    }

    public boolean isWeapon(Material m) {
        String n = m.name();
        for (String suffix : weaponSuffixes) {
            if (n.endsWith(suffix.toUpperCase())) return true;
        }
        return false;
    }

    private static TextColor color(String hex, TextColor fallback) {
        TextColor parsed = hex == null ? null : TextColor.fromHexString(hex);
        return parsed != null ? parsed : fallback;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
