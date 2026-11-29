package com.donutpay.payanim;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import java.util.Random;

/** Everything a scene needs: player position, a seeded RNG (seeded by the exact amount), palette, helpers. */
final class Ctx {
    final Minecraft mc;
    ClientLevel level;
    final Random rng;
    final long seed;
    final int tier;
    final double amount;
    /** 0..1 position inside the tier (bigger payment in the same tier = more intense). */
    final double progress;
    final int[] pal = new int[5];
    double x, y, z;
    float yaw;
    int age;

    Ctx(Minecraft mc, ClientLevel level, int tier, double amount, double progress) {
        this.mc = mc;
        this.level = level;
        this.tier = tier;
        this.amount = amount;
        this.progress = progress;
        this.seed = Double.doubleToLongBits(amount) * 0x9E3779B97F4A7C15L + 12345L;
        this.rng = new Random(seed);
        float h = rng.nextFloat();
        for (int i = 0; i < pal.length; i++) {
            pal[i] = hsv((h + i * 0.16f) % 1f, 0.75f, 1f);
        }
    }

    int color(int i) {
        return pal[Math.floorMod(i, pal.length)];
    }

    /** Scale a base particle count by how far into the tier the amount is. */
    int n(int base) {
        return (int) Math.ceil(base * (1.0 + progress));
    }

    /** Random value in [-s, s]. */
    double r(double s) {
        return (rng.nextDouble() - 0.5) * 2.0 * s;
    }

    void p(ParticleOptions o, double px, double py, double pz, double dx, double dy, double dz) {
        level.addParticle(o, px, py, pz, dx, dy, dz);
    }

    void dust(int rgb, double px, double py, double pz, float size) {
        level.addParticle(new DustParticleOptions(rgb, size), px, py, pz, 0, 0, 0);
    }

    void sound(SoundEvent s, float vol, float pitch) {
        soundAt(x, y, z, s, vol, pitch);
    }

    void soundAt(double sx, double sy, double sz, SoundEvent s, float vol, float pitch) {
        level.playLocalSound(sx, sy, sz, s, SoundSource.PLAYERS, vol, pitch, false);
    }

    /** Sphere of particles flying outward (fibonacci sphere), optionally with a colored dust shell. */
    void burst(ParticleOptions type, double cx, double cy, double cz, int count, double speed,
               double dustRadius, boolean withDust) {
        for (int i = 0; i < count; i++) {
            double yy = 1 - 2 * (i + 0.5) / count;
            double rad = Math.sqrt(1 - yy * yy);
            double th = i * 2.399963229728653;
            double vx = Math.cos(th) * rad;
            double vz = Math.sin(th) * rad;
            p(type, cx, cy, cz, vx * speed, yy * speed, vz * speed);
            if (withDust) {
                dust(color(i), cx + vx * dustRadius, cy + yy * dustRadius, cz + vz * dustRadius, 1.5f);
            }
        }
    }

    static int hsv(float h, float s, float v) {
        int i = (int) (h * 6);
        float f = h * 6 - i;
        float p = v * (1 - s);
        float q = v * (1 - f * s);
        float t = v * (1 - (1 - f) * s);
        float[] rgb = switch (i % 6) {
            case 0 -> new float[]{v, t, p};
            case 1 -> new float[]{q, v, p};
            case 2 -> new float[]{p, v, t};
            case 3 -> new float[]{p, q, v};
            case 4 -> new float[]{t, p, v};
            default -> new float[]{v, p, q};
        };
        return ((int) (rgb[0] * 255) << 16) | ((int) (rgb[1] * 255) << 8) | (int) (rgb[2] * 255);
    }
}
