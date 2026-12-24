package dev.mbcombat;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Напрямок атаки гравця в стилі Mount &amp; Blade.
 * Рух камери накопичується у векторі (x, y); напрямок міняється лише коли
 * вектор помітно зміщується (поріг + гістерезис), тож стрілка не смикається на кожен піксель.
 */
public final class AimState {
    private double x = 0.6;  // + = вправо
    private double y = 0.0;  // + = вниз
    private Direction direction = Direction.RIGHT;

    private World lastWorld;
    private float lastYaw;
    private float lastPitch;
    private boolean initialized;

    // службові поля HUD / анімації
    boolean hudShown;
    long msgUntil;          // до якого тіка на екрані чуже повідомлення
    int durShown = -2;      // що зараз показано як міцність (-2 = нічого)
    Direction shownSword;
    Direction shownShield;
    long lastHudTick;
    long lastSwingTick = -1000;
    long shieldReadyTick = 0;

    // міцність щита: -1 = ще не ініціалізовано (повна), shieldBrokenUntil = до якого тіка щит зламаний
    double shieldHp = -1;
    long shieldHpTick = 0;
    long shieldBrokenUntil = 0;

    // парирування: вікно відкривається змахом, parryDir = напрямок меча в момент змаху
    long parryOpenTick = -1000;
    Direction parryDir = Direction.RIGHT;
    long lastHitTick = -1000;

    // власна чутливість гравця (null = стандартна з config.yml)
    Double sensitivityOverride;

    // лук: скільки тіків натягнуто, який рівень прицілу зараз показано
    int drawTicks;
    int shownLevel = -1;

    // горизонтальна швидкість гравця (блоків за тік, згладжена)
    private double lastX;
    private double lastZ;
    private boolean hasLastPos;
    private double speed;
    private double moveDx;
    private double moveDz;

    // виставлена зброя (спис, піка): останній тік утримання ПКМ, готовність атаки, прапор "зараз удар розбігу"
    long braceUseTick = -1000;
    long braceReadyTick = 0;
    boolean chargeHit;
    boolean reachHit;
    double weightPenalty;
    long remountBlockedUntil = 0;
    Direction shownEnemy;
    Direction lastEnemy;
    long enemyCheckTick = -1000;
    // рівень відновлення удару (0..1), знятий на початку тіка, до того як сервер скине його ударом
    double cdSample = 1.0;

    /** Під час замаху напрямок удару зафіксований (forcedDir), як у M&B. */
    Direction forcedDir;
    boolean delayedHit;

    public Direction direction() {
        return forcedDir != null ? forcedDir : direction;
    }

    public void trackMotion(Player player) {
        Location loc = player.getLocation();
        double px = loc.getX();
        double pz = loc.getZ();
        if (hasLastPos) {
            double dx = px - lastX;
            double dz = pz - lastZ;
            double d = Math.hypot(dx, dz);
            if (d > 3.0) { // телепорт
                d = 0.0;
                dx = 0.0;
                dz = 0.0;
            }
            speed = speed * 0.5 + d * 0.5;
            moveDx = moveDx * 0.5 + dx * 0.5;
            moveDz = moveDz * 0.5 + dz * 0.5;
        }
        lastX = px;
        lastZ = pz;
        hasLastPos = true;
    }

    /** Горизонтальна швидкість у блоках за тік (згладжена). */
    public double speed() {
        return speed;
    }

    /** Одиничний напрямок руху (0,0, якщо стоїть). */
    public double[] moveDir() {
        double len = Math.hypot(moveDx, moveDz);
        return len < 1.0e-6 ? new double[] {0.0, 0.0} : new double[] {moveDx / len, moveDz / len};
    }

    /** 0 = стоїть, 1 = біжить або в повітрі. */
    public double moveFactor(Player player) {
        double f = Math.min(1.0, speed / 0.22);
        if (!player.isOnGround()) f = 1.0;
        return f;
    }

    public void update(Player player, Settings s) {
        Location loc = player.getLocation();
        float yaw = loc.getYaw();
        float pitch = loc.getPitch();

        if (!initialized || loc.getWorld() != lastWorld) {
            initialized = true;
            lastWorld = loc.getWorld();
            lastYaw = yaw;
            lastPitch = pitch;
            return;
        }

        double dYaw = wrap(yaw - lastYaw);
        double dPitch = pitch - lastPitch;
        lastYaw = yaw;
        lastPitch = pitch;

        // телепорт, відкидання тощо — не рахуємо як рух мишкою
        if (Math.abs(dYaw) > s.maxDeltaPerTick || Math.abs(dPitch) > s.maxDeltaPerTick) return;
        if (dYaw == 0.0 && dPitch == 0.0) return;

        // на екрані горизонтальний рух стискається, коли дивишся вгору/вниз
        double horizontal = dYaw * Math.cos(Math.toRadians(pitch));
        double sens = sensitivityOverride != null ? sensitivityOverride : s.sensitivity;
        x += horizontal * sens;
        y += dPitch * sens;

        double len = Math.hypot(x, y);
        if (len > s.maxMagnitude) {
            x = x / len * s.maxMagnitude;
            y = y / len * s.maxMagnitude;
        }
        pickDirection(s);
    }

    private void pickDirection(Settings s) {
        Direction candidate;
        if (Math.abs(x) >= Math.abs(y)) {
            candidate = x >= 0 ? Direction.RIGHT : Direction.LEFT;
        } else {
            candidate = y >= 0 ? Direction.DOWN : Direction.UP;
        }
        if (candidate == direction) return;

        double cand = component(candidate);
        double cur = component(direction);
        if (cand >= s.switchThreshold && cand > cur + s.hysteresis) {
            direction = candidate;
        }
    }

    /** Наскільки вектор прицілу "дивиться" в бік d. */
    private double component(Direction d) {
        return switch (d) {
            case RIGHT -> x;
            case LEFT -> -x;
            case DOWN -> y;
            case UP -> -y;
        };
    }

    private static double wrap(double d) {
        d = d % 360.0;
        if (d > 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }
}
