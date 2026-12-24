package dev.mbcombat;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/** Дуга змаху мечем у бік стрілки: вертикальна або горизонтальна, з легким нахилом. */
public final class SwingAnimator {
    private final MbCombat plugin;

    public SwingAnimator(MbCombat plugin) {
        this.plugin = plugin;
    }

    public void play(Player player, Direction dir, WeaponType weapon) {
        final Settings s = plugin.settings();
        final Location eye = player.getEyeLocation();
        final World world = eye.getWorld();
        if (world == null) return;

        final Vector forward = eye.getDirection().normalize();
        Vector r = forward.clone().crossProduct(new Vector(0, 1, 0));
        if (r.lengthSquared() < 1e-6) {
            double yaw = Math.toRadians(eye.getYaw());
            r = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        }
        final Vector right = r.normalize();
        final Vector up = right.clone().crossProduct(forward).normalize();

        final Vector axis;
        final double from;
        final double to;
        final boolean horizontal;
        if (dir == Direction.RIGHT) {
            axis = right; from = -1; to = 1; horizontal = true;
        } else if (dir == Direction.LEFT) {
            axis = right; from = 1; to = -1; horizontal = true;
        } else if (dir == Direction.UP) {
            axis = up; from = -1; to = 1; horizontal = false;
        } else {
            axis = up; from = 1; to = -1; horizontal = false;
        }

        // вертикальні удари вужчі, менші й зсунуті вбік, щоб не закривати екран
        final double halfRad = Math.toRadians(horizontal ? s.halfAngle : s.vHalfAngle);
        final double radius = horizontal ? s.radius : s.vRadius;
        final int points = horizontal ? s.pointsPerTick : s.vPointsPerTick;
        final double scale = horizontal ? s.spriteScale : s.vSpriteScale;
        final double sideOffset = horizontal ? 0.0 : s.vSideOffset;

        if (s.swingSound) playSwingSound(world, eye, dir, s.soundVolume, weapon);

        new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.isDead()) {
                    cancel();
                    return;
                }
                double t0 = (double) step / s.animTicks;
                double t1 = (double) (step + 1) / s.animTicks;

                for (int i = 0; i < points; i++) {
                    double t = t0 + (t1 - t0) * (i + 0.5) / points;
                    Location p = point(eye, forward, axis, up, right, horizontal, from, to, t,
                            halfRad, radius, sideOffset);
                    // при count = 0 перший офсет — це "розмір" спрайта (більше = менший)
                    world.spawnParticle(Particle.SWEEP_ATTACK, p, 0, scale, 0, 0, 1.0);
                }
                if (s.sparks) {
                    Location head = point(eye, forward, axis, up, right, horizontal, from, to, t1,
                            halfRad, radius, sideOffset);
                    world.spawnParticle(Particle.CRIT, head, 3, 0.06, 0.06, 0.06, 0.08);
                }

                if (++step >= s.animTicks) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private static void playSwingSound(World world, Location at, Direction dir, float volume, WeaponType weapon) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        float jitter = (float) (rnd.nextDouble() * 0.15 - 0.075);
        if (weapon != null && !weapon.swingSound.isEmpty()) {
            float base = dir == Direction.DOWN ? 0.9f : dir == Direction.UP ? 1.2f : 1.0f;
            world.playSound(at, weapon.swingSound, SoundCategory.PLAYERS, volume,
                    (float) (base * weapon.soundPitch) + jitter);
            return;
        }
        float pitchMul = weapon == null ? 1.0f : (float) weapon.soundPitch;
        jitter += (pitchMul - 1.0f) * 0.6f;
        switch (dir) {
            case UP -> world.playSound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, volume, 1.35f + jitter);
            case DOWN -> world.playSound(at, Sound.ENTITY_PLAYER_ATTACK_STRONG, SoundCategory.PLAYERS, volume, 0.85f + jitter);
            default -> world.playSound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, volume, 1.0f + jitter);
        }
    }

    private static Location point(Location eye, Vector forward, Vector axis, Vector up, Vector right,
                                  boolean horizontal, double from, double to, double t,
                                  double halfRad, double radius, double sideOffset) {
        double sweep = from + (to - from) * t;      // -1..1 уздовж дуги
        double theta = sweep * halfRad;

        Vector v = forward.clone().multiply(Math.cos(theta) * radius)
                .add(axis.clone().multiply(Math.sin(theta) * radius));

        if (horizontal) {
            // діагональний розріз: трохи нижче очей і з нахилом
            v.add(up.clone().multiply(-0.2 + 0.3 * sweep));
        } else {
            // вертикальний змах збоку від прицілу, з невеликим нахилом
            v.add(right.clone().multiply(sideOffset + 0.25 * sweep));
        }
        return eye.clone().add(v);
    }
}
