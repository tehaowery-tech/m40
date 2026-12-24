package dev.mbcombat;

import org.bukkit.util.Vector;

import java.util.Random;

/** Розкид стріл у стилі Mount &amp; Blade: чим слабший натяг і чим більше рух, тим більший розкид. */
public final class Archery {
    private Archery() {
    }

    /** Те саме, що рахує ванільний лук: 0..1 за кількістю тіків натягу. */
    public static double force(int drawTicks, int fullTicks) {
        double f = (double) drawTicks / fullTicks;
        f = (f * f + f * 2.0) / 3.0;
        return Math.min(1.0, f);
    }

    /**
     * Розкид у градусах: залежить від натягу, руху і втоми руки
     * (якщо тримати лук натягнутим надто довго, приціл знову розширюється).
     */
    public static double spread(Settings s, double force, double moveFactor, int drawTicks) {
        double base = s.archMax + (s.archMin - s.archMax) * force;
        double fatigue = 0.0;
        if (s.archFatigueSpread > 0.0 && drawTicks > s.archFatigueStart) {
            double t = (drawTicks - s.archFatigueStart) / (double) s.archFatigueDuration;
            fatigue = Math.min(1.0, t) * s.archFatigueSpread;
        }
        return Math.max(0.0, base + s.archMoving * moveFactor + fatigue);
    }

    /** Рівень прицілу 0..CROSSHAIR_LEVELS-1 (0 = найвужчий). */
    public static int level(Settings s, double spreadDegrees) {
        double maxSpread = Math.max(0.0001, s.archMax + s.archMoving);
        int lvl = (int) Math.round(spreadDegrees / maxSpread * (Settings.CROSSHAIR_LEVELS - 1));
        return Math.max(0, Math.min(Settings.CROSSHAIR_LEVELS - 1, lvl));
    }

    /** Відхиляє вектор швидкості випадково в межах конуса (градуси), зберігаючи швидкість. */
    public static Vector deviate(Vector velocity, double degrees, Random rnd) {
        double speed = velocity.length();
        if (speed < 1.0e-6 || degrees <= 0.0) return velocity;

        Vector dir = velocity.clone().normalize();
        Vector ref = Math.abs(dir.getY()) < 0.99 ? new Vector(0, 1, 0) : new Vector(1, 0, 0);
        Vector u = dir.clone().crossProduct(ref).normalize();
        Vector w = dir.clone().crossProduct(u).normalize();

        double angle = Math.toRadians(degrees) * Math.sqrt(rnd.nextDouble());
        double azimuth = rnd.nextDouble() * Math.PI * 2.0;
        double sinA = Math.sin(angle);

        Vector out = dir.multiply(Math.cos(angle))
                .add(u.multiply(Math.cos(azimuth) * sinA))
                .add(w.multiply(Math.sin(azimuth) * sinA));
        return out.normalize().multiply(speed);
    }
}
