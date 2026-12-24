package dev.mbcombat;

/** Тип зброї з секції weapons у config.yml. Видається предмету командою /mbcombat weapon. */
public final class WeaponType {
    public final String id;
    public final String name;
    public final double damage;       // множник шкоди
    public final double reach;        // дальність удару (блоки), ванільна = 3
    public final double pierce;       // додаткове пробиття броні (0..1)
    public final boolean twoHanded;
    public final boolean sweep;       // true = дуга змаху, false = випад (спис, піка)
    public final boolean throwable;
    public final double throwDamage;
    public final double throwSpeed;
    public final int throwCooldown;
    public final boolean brace;          // можна виставити перед собою (ПКМ) і протикати розбігом
    public final double braceDamage;     // базовий множник шкоди удару розбігу
    public final int braceCooldown;      // перезарядка удару розбігу (тіки)
    public final double shieldDamage;    // множник шкоди щиту, коли цей удар блокують
    public final double weight;          // вага: сповільнює рух, поки зброя в руці
    public final String swingSound;      // звук змаху ("" = стандартний), id як minecraft:... або з ресурспака
    public final String hitSound;        // звук влучання ("" = стандартний)
    public final double soundPitch;      // тон звуків (1.0 = звичайний)
    public final int windup;             // замах до удару в тіках (-1 = стандартний з config.yml)

    public WeaponType(String id, String name, double damage, double reach, double pierce,
                      boolean twoHanded, boolean sweep, boolean throwable,
                      double throwDamage, double throwSpeed, int throwCooldown,
                      boolean brace, double braceDamage, int braceCooldown,
                      double shieldDamage, double weight, String swingSound, String hitSound, double soundPitch, int windup) {
        this.id = id;
        this.name = name;
        this.damage = damage;
        this.reach = reach;
        this.pierce = pierce;
        this.twoHanded = twoHanded;
        this.sweep = sweep;
        this.throwable = throwable;
        this.throwDamage = throwDamage;
        this.throwSpeed = throwSpeed;
        this.throwCooldown = throwCooldown;
        this.brace = brace;
        this.braceDamage = braceDamage;
        this.braceCooldown = braceCooldown;
        this.shieldDamage = shieldDamage;
        this.weight = weight;
        this.swingSound = swingSound == null ? "" : swingSound;
        this.hitSound = hitSound == null ? "" : hitSound;
        this.soundPitch = soundPitch;
        this.windup = windup;
    }
}
