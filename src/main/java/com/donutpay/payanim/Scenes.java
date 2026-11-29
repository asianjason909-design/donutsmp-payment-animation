package com.donutpay.payanim;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;

import java.util.Random;

/** One static method per animation. Each is called once per client tick with c.age = 0,1,2,... */
final class Scenes {
    static final double TAU = Math.PI * 2;

    private Scenes() {}

    // ---- Tier 0: $0 - $9.99 -------------------------------------------------
    static void coinPop(Ctx c) {
        if (c.age == 0) {
            c.sound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
            for (int i = 0; i < c.n(14); i++) {
                c.p(ParticleTypes.HAPPY_VILLAGER, c.x + c.r(0.6), c.y + 1 + c.r(0.8), c.z + c.r(0.6), 0, 0.05, 0);
            }
        }
        if (c.age < 20) {
            for (int i = 0; i < c.n(3); i++) {
                c.dust(0xFFD700, c.x + c.r(0.5), c.y + 0.3 + c.age * 0.1, c.z + c.r(0.5), 0.8f);
            }
        }
    }

    // ---- Tier 1: $10+ -------------------------------------------------------
    static void confetti(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.FIREWORK_ROCKET_BLAST, 1f, 1f);
        if (c.age == 6) c.sound(SoundEvents.FIREWORK_ROCKET_TWINKLE, 1f, 1.2f);
        if (c.age < 25) {
            for (int i = 0; i < c.n(6); i++) {
                double a = c.rng.nextDouble() * TAU;
                double s = 0.05 + c.rng.nextDouble() * 0.15;
                c.p(ParticleTypes.FIREWORK, c.x, c.y + 1.2, c.z,
                    Math.cos(a) * s, 0.25 + c.rng.nextDouble() * 0.2, Math.sin(a) * s);
                c.dust(c.color(i), c.x + c.r(1.5), c.y + 1 + c.r(1.5), c.z + c.r(1.5), 1f);
            }
        }
    }

    // ---- Tier 2: $100+ ------------------------------------------------------
    static void fountain(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.PLAYER_LEVELUP, 1f, 1f);
        if (c.age > 50) return;
        int streams = 5 + (int) (c.progress * 3);
        for (int s = 0; s < streams; s++) {
            double a = s * TAU / streams + c.age * 0.12;
            for (int j = 0; j <= 8; j++) {
                double t = j / 8.0;
                double rad = t * 2.6;
                double h = 4.0 * t * (1 - t) * 3.2;
                c.dust(0xFFD700, c.x + Math.cos(a) * rad, c.y + 0.3 + h, c.z + Math.sin(a) * rad, 0.9f);
            }
        }
        c.p(ParticleTypes.END_ROD, c.x, c.y + 3.5, c.z, c.r(0.1), 0.05, c.r(0.1));
    }

    // ---- Tier 3: $1K+ -------------------------------------------------------
    static void goldenRings(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        int rings = 2 + (int) (c.progress * 2);
        for (int k = 0; k < rings; k++) {
            ringPulse(c, k * 10, 45, 6.5, 0.15 + k * 0.6, 0xFFC800, true);
        }
    }

    // ---- Tier 4: $10K+ ------------------------------------------------------
    static void helix(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.AMETHYST_BLOCK_CHIME, 1f, 0.8f);
        if (c.age % 10 == 0 && c.age <= 70) c.sound(SoundEvents.AMETHYST_BLOCK_CHIME, 0.8f, 1f + c.age / 80f);
        if (c.age > 75) return;
        double top = Math.min(4.5, c.age * 0.12);
        for (int s = 0; s < 2; s++) {
            for (double h = 0; h < top; h += 0.2) {
                double an = h * 2.8 + c.age * 0.22 + s * Math.PI;
                double px = c.x + Math.cos(an) * 1.2;
                double pz = c.z + Math.sin(an) * 1.2;
                c.dust(c.color(s), px, c.y + h, pz, 1f);
                if (((int) (h * 5)) % 4 == 0) c.p(ParticleTypes.ENCHANT, px, c.y + h + 0.3, pz, 0, -0.05, 0);
            }
        }
    }

    // ---- Tier 5: $100K+ -----------------------------------------------------
    static void moneyRain(Ctx c) {
        if (c.age < 90) {
            for (int i = 0; i < c.n(10); i++) {
                double px = c.x + c.r(6);
                double pz = c.z + c.r(6);
                c.p(ParticleTypes.CHERRY_LEAVES, px, c.y + 7 + c.rng.nextDouble() * 2, pz, 0, -0.1, 0);
                c.dust(0xFFD700, px, c.y + c.rng.nextDouble() * 7, pz, 1f);
            }
        }
        if (c.age < 80 && c.age % 4 == 0) {
            c.sound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6f, 0.8f + c.rng.nextFloat() * 0.8f);
        }
    }

    // ---- Tier 6: $1M+ -------------------------------------------------------
    static void fireworkShow(Ctx c) {
        fireworks(c, 10, 110, 6, 12, 12);
    }

    // ---- Tier 7: $10M+ ------------------------------------------------------
    static void lightningCrown(Ctx c) {
        if (c.age == 0 || c.age == 40) c.sound(SoundEvents.LIGHTNING_BOLT_THUNDER, 1f, 1.2f);
        if (c.age > 85) return;
        double top = c.y + 2.4 + Math.sin(c.age * 0.2) * 0.1;
        for (int i = 0; i < 24; i++) {
            double an = i * TAU / 24 + c.age * 0.1;
            boolean spike = i % 2 == 0;
            double h = spike ? 0.55 : 0.1;
            double px = c.x + Math.cos(an) * 0.8;
            double pz = c.z + Math.sin(an) * 0.8;
            for (double u = 0; u <= h; u += 0.18) c.dust(0xFFD700, px, top + u, pz, 1f);
            if (spike) c.p(ParticleTypes.FLAME, px, top + h, pz, 0, 0.02, 0);
        }
        for (int i = 0; i < c.n(4); i++) {
            c.p(ParticleTypes.ELECTRIC_SPARK, c.x + c.r(3), c.y + c.rng.nextDouble() * 4, c.z + c.r(3),
                c.r(0.3), c.r(0.3), c.r(0.3));
        }
    }

    // ---- Tier 8: $100M+ -----------------------------------------------------
    static void portalVortex(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.ENDER_DRAGON_GROWL, 0.8f, 1.3f);
        if (c.age > 100) return;
        double grow = Math.min(1.0, c.age / 20.0);
        double fade = c.age > 80 ? (100 - c.age) / 20.0 : 1.0;
        for (double h = 0; h < 6 * grow; h += 0.25) {
            double rad = (0.4 + h * 0.55) * fade;
            for (int arm = 0; arm < 3; arm++) {
                double an = h * 1.8 + c.age * 0.35 + arm * TAU / 3;
                double px = c.x + Math.cos(an) * rad;
                double pz = c.z + Math.sin(an) * rad;
                c.p(ParticleTypes.REVERSE_PORTAL, px, c.y + h, pz, -Math.cos(an) * 0.05, 0.02, -Math.sin(an) * 0.05);
                c.dust(c.color(arm), px, c.y + h, pz, 1f);
            }
        }
    }

    // ---- Tier 9: $1B+ -------------------------------------------------------
    static void supernova(Ctx c) {
        double cy = c.y + 3;
        if (c.age == 0) c.sound(SoundEvents.BEACON_ACTIVATE, 1f, 0.7f);
        if (c.age < 60) {
            double r = 6.0 * (1 - c.age / 60.0) + 0.4;
            int n = c.n(30);
            for (int i = 0; i < n; i++) {
                double yy = 1 - 2 * (i + 0.5) / n;
                double rad = Math.sqrt(1 - yy * yy);
                double th = i * 2.3999632 + c.age * 0.3;
                c.p(ParticleTypes.END_ROD, c.x + Math.cos(th) * rad * r, cy + yy * r, c.z + Math.sin(th) * rad * r, 0, 0, 0);
            }
        } else if (c.age == 60) {
            c.sound(SoundEvents.LIGHTNING_BOLT_THUNDER, 1f, 0.8f);
            c.sound(SoundEvents.ENDER_DRAGON_GROWL, 1f, 0.7f);
            c.p(ParticleTypes.EXPLOSION_EMITTER, c.x, cy, c.z, 0, 0, 0);
            c.burst(ParticleTypes.FIREWORK, c.x, cy, c.z, c.n(220), 0.9, 4.0, true);
        }
        ringPulse(c, 60, 55, 16, 0.2, 0xFFF2B0, false);
        if (c.age > 60 && c.age <= 115) {
            double r = (c.age - 60) * 0.3;
            for (int i = 0; i < 24; i++) {
                double an = i * TAU / 24;
                c.p(ParticleTypes.CLOUD, c.x + Math.cos(an) * r, c.y + 0.2, c.z + Math.sin(an) * r, 0, 0.01, 0);
            }
        }
    }

    // ---- Tier 10: $10B+ -----------------------------------------------------
    static void galaxyScene(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.BEACON_ACTIVATE, 1f, 1.2f);
        galaxy(c, 5, 0, 155);
    }

    // ---- Tier 11: $100B+ ----------------------------------------------------
    static void phoenix(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.TOTEM_USE, 1f, 0.8f);
        if (c.age % 16 == 0 && c.age < 110) c.sound(SoundEvents.ENDER_DRAGON_FLAP, 1f, 1.1f);
        if (c.age < 110) {
            double yaw = Math.toRadians(c.yaw);
            double fx = -Math.sin(yaw), fz = Math.cos(yaw);
            double sx = Math.cos(yaw), sz = Math.sin(yaw);
            double flap = Math.sin(c.age * 0.22);
            double rise = Math.min(c.age * 0.02, 1.5);
            for (int side = -1; side <= 1; side += 2) {
                for (double t = 0; t <= 1.0; t += 0.04) {
                    double d = 0.4 + t * 5.0;
                    double h = 1.2 + Math.sin(t * Math.PI * 0.9) * 2.0 + flap * t * 2.2 + rise;
                    for (int f = 0; f < 3; f++) {
                        double back = 0.5 + t * 1.2 + f * 0.4;
                        double px = c.x + sx * d * side - fx * back;
                        double pz = c.z + sz * d * side - fz * back;
                        double py = c.y + h - f * 0.5 * (0.5 + t);
                        if (f == 0) c.p(ParticleTypes.FLAME, px, py, pz, 0, 0.01, 0);
                        else c.dust(f == 1 ? 0xFF6A00 : 0xFFD000, px, py, pz, 1.1f);
                    }
                }
            }
        } else if (c.age == 110) {
            c.sound(SoundEvents.ENDER_DRAGON_GROWL, 1f, 1.0f);
            c.burst(ParticleTypes.TOTEM_OF_UNDYING, c.x, c.y + 3, c.z, c.n(150), 0.8, 0, false);
        }
    }

    // ---- Tier 12: exactly the top ($1T) ------------------------------------
    static void bigBang(Ctx c) {
        if (c.age == 0) c.sound(SoundEvents.WITHER_SPAWN, 1f, 0.6f);
        if (c.age < 260) {
            double w = Math.min(1.0, c.age / 30.0);
            for (double h = 0; h < 70; h += 1.5) {
                double an = h * 0.5 + c.age * 0.3;
                c.p(ParticleTypes.END_ROD, c.x + Math.cos(an) * 0.6 * w, c.y + h * w, c.z + Math.sin(an) * 0.6 * w, 0, 0.1, 0);
            }
        }
        for (int k = 0; k < 6; k++) ringPulse(c, k * 45, 40, 10, 0.2, c.color(k), true);
        galaxy(c, 9, 40, 300);
        if (c.age >= 40) fireworks(c, 12, 270, 6, 16, 14);
        if (c.age == 280) {
            c.sound(SoundEvents.ENDER_DRAGON_DEATH, 1f, 1f);
            c.sound(SoundEvents.TOTEM_USE, 1f, 0.7f);
            c.sound(SoundEvents.LIGHTNING_BOLT_THUNDER, 1f, 0.7f);
            c.burst(ParticleTypes.TOTEM_OF_UNDYING, c.x, c.y + 10, c.z, 300, 1.2, 0, false);
            c.burst(ParticleTypes.FIREWORK, c.x, c.y + 10, c.z, 300, 1.0, 8, true);
            c.p(ParticleTypes.EXPLOSION_EMITTER, c.x, c.y + 10, c.z, 0, 0, 0);
        }
    }

    // ===== shared building blocks =========================================

    /** An expanding ring on the ground. */
    static void ringPulse(Ctx c, int start, int len, double maxR, double yOff, int color, boolean sparkle) {
        int a = c.age - start;
        if (a < 0 || a > len) return;
        double r = maxR * a / len;
        int pts = (int) (20 + r * 8);
        for (int i = 0; i < pts; i++) {
            double an = i * TAU / pts + a * 0.1;
            double px = c.x + Math.cos(an) * r;
            double pz = c.z + Math.sin(an) * r;
            c.dust(color, px, c.y + yOff, pz, 1.2f);
            if (sparkle && i % 3 == 0) c.p(ParticleTypes.END_ROD, px, c.y + yOff, pz, 0, 0.02, 0);
        }
    }

    /** Rocket + burst, one every `every` ticks. Positions come from a per-burst seeded Random. */
    static void fireworks(Ctx c, int every, int until, double minR, double maxR, double height) {
        if (c.age % every != 0 || c.age > until) return;
        int b = c.age / every;
        Random r = new Random(c.seed + b * 7919L);
        double an = r.nextDouble() * TAU;
        double d = minR + r.nextDouble() * (maxR - minR);
        double bx = c.x + Math.cos(an) * d;
        double bz = c.z + Math.sin(an) * d;
        double by = c.y + height * (0.7 + r.nextDouble() * 0.5);
        for (double yy = c.y; yy < by; yy += 0.8) c.p(ParticleTypes.END_ROD, bx, yy, bz, 0, 0.02, 0);
        c.burst(ParticleTypes.FIREWORK, bx, by, bz, c.n(70), 0.5, 3.0, true);
        c.soundAt(bx, by, bz, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1f, 0.9f + r.nextFloat() * 0.3f);
        c.soundAt(bx, by, bz, SoundEvents.FIREWORK_ROCKET_TWINKLE, 1f, 1f);
    }

    /** Rotating spiral galaxy overhead from tick `from` to tick `until`. */
    static void galaxy(Ctx c, double height, int from, int until) {
        int a = c.age - from;
        if (a < 0 || c.age > until) return;
        double fade = Math.min(1.0, a / 20.0) * Math.min(1.0, (until - c.age) / 20.0);
        double cy = c.y + height;
        double maxR = 1.5 + 5.0 * fade;
        int arms = 4;
        for (int arm = 0; arm < arms; arm++) {
            for (double r = 0.3; r < maxR; r += 0.45) {
                double an = arm * TAU / arms + r * 0.7 + a * 0.06;
                double px = c.x + Math.cos(an) * r;
                double pz = c.z + Math.sin(an) * r;
                double py = cy + Math.sin(r * 2 + a * 0.1) * 0.25;
                c.dust(c.color(arm), px, py, pz, 1.2f);
                if (c.rng.nextInt(6) == 0) c.p(ParticleTypes.END_ROD, px, py, pz, 0, 0, 0);
            }
        }
        c.p(ParticleTypes.END_ROD, c.x + c.r(0.3), cy + c.r(0.3), c.z + c.r(0.3), 0, 0, 0);
        if (a % 8 == 0) c.sound(SoundEvents.AMETHYST_BLOCK_CHIME, 0.7f, 0.6f + c.rng.nextFloat());
    }
}
