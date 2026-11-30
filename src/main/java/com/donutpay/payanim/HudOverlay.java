package com.donutpay.payanim;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.joml.Matrix3x2fStack;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

/**
 * Full-screen "donation" style overlay drawn on your HUD (only you see it).
 * 7 levels: $1M, $10M, $100M, $1B, $10B, $100B, $1T. Each level adds more effects.
 */
final class HudOverlay {
    static final int FIRST_TIER = 6; // tier 6 = $1M

    private static final String STAR = "\u2605";
    private static final String[] HEAD = {
        "BIG PAYMENT", "HUGE PAYMENT", "MASSIVE PAYMENT", "OUT OF THIS WORLD",
        "LEGENDARY PAYMENT", "MYTHIC PAYMENT", "ULTIMATE PAYMENT"
    };
    private static final int[] COLOR = {
        0x55FF55, 0x55FFFF, 0xB066FF, 0xFF66CC, 0xFFD700, 0xFF7A1A, 0xFFFFFF
    };
    private static final long[] DURATION = {4000, 4500, 5000, 6000, 7000, 8000, 10000};
    private static final String[][] WORDS = {
        null, null,
        {"WHEEL", "OF", "MONEY!"},
        {"SPIN", "TO", "WIN!"},
        {"ROYAL", "PAYOUT"},
        {"UNREAL", "BAG", "SECURED"},
        {"THE", "ULTIMATE", "PAYOUT"}
    };

    private record Cue(long at, SoundEvent sound, float pitch) {}

    private static final class Show {
        final String player;
        final double amount;
        final int level;
        final long seed;
        final Cue[] cues;
        long start;
        int nextCue;

        Show(String player, double amount, int level) {
            this.player = player;
            this.amount = amount;
            this.level = level;
            this.seed = Double.doubleToLongBits(amount) * 0x9E3779B97F4A7C15L + 99L;
            this.cues = cues(level);
        }
    }

    private static final Deque<Show> QUEUE = new ArrayDeque<>();
    private static Show active;

    private HudOverlay() {}

    static void register() {
        HudElementRegistry.attachElementBefore(
            VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath("payanim", "overlay"),
            (graphics, tickCounter) -> render(graphics));
    }

    /** tier = floor(log10(amount)) clamped; 6 = $1M ... 12 = $1T */
    static void start(String player, double amount, int tier) {
        int level = Math.max(0, Math.min(6, tier - FIRST_TIER));
        if (QUEUE.size() >= 8) return;
        QUEUE.add(new Show(player, amount, level));
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            QUEUE.clear();
            active = null;
            return;
        }
        long now = Util.getMillis();
        if (active != null && now - active.start >= DURATION[active.level]) active = null;
        if (active == null && !QUEUE.isEmpty()) {
            active = QUEUE.poll();
            active.start = now;
        }
        if (active != null) {
            long t = now - active.start;
            while (active.nextCue < active.cues.length && active.cues[active.nextCue].at() <= t) {
                Cue c = active.cues[active.nextCue++];
                mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                    c.sound(), SoundSource.PLAYERS, 1f, c.pitch(), false);
            }
        }
    }

    private static Cue[] cues(int level) {
        return switch (level) {
            case 0 -> new Cue[]{
                new Cue(0, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1f)};
            case 1 -> new Cue[]{
                new Cue(0, SoundEvents.PLAYER_LEVELUP, 1f),
                new Cue(600, SoundEvents.AMETHYST_BLOCK_CHIME, 1.4f)};
            case 2 -> new Cue[]{
                new Cue(0, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f),
                new Cue(500, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1f),
                new Cue(1100, SoundEvents.AMETHYST_BLOCK_CHIME, 1.2f)};
            case 3 -> new Cue[]{
                new Cue(0, SoundEvents.BEACON_ACTIVATE, 1f),
                new Cue(600, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.9f),
                new Cue(1300, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1.1f),
                new Cue(2200, SoundEvents.PLAYER_LEVELUP, 1f)};
            case 4 -> new Cue[]{
                new Cue(0, SoundEvents.LIGHTNING_BOLT_THUNDER, 1.2f),
                new Cue(300, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.8f),
                new Cue(1200, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1f),
                new Cue(2400, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.9f),
                new Cue(3600, SoundEvents.PLAYER_LEVELUP, 0.9f)};
            case 5 -> new Cue[]{
                new Cue(0, SoundEvents.WITHER_SPAWN, 1.2f),
                new Cue(500, SoundEvents.TOTEM_USE, 1f),
                new Cue(2000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1f),
                new Cue(4000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.9f),
                new Cue(6000, SoundEvents.PLAYER_LEVELUP, 0.8f)};
            default -> new Cue[]{
                new Cue(0, SoundEvents.WITHER_SPAWN, 0.8f),
                new Cue(400, SoundEvents.ENDER_DRAGON_GROWL, 1f),
                new Cue(2000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1f),
                new Cue(4000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.9f),
                new Cue(6000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1.1f),
                new Cue(8000, SoundEvents.ENDER_DRAGON_DEATH, 1f),
                new Cue(8300, SoundEvents.TOTEM_USE, 0.8f)};
        };
    }

    // ---------------------------------------------------------------- drawing

    private static void render(GuiGraphicsExtractor g) {
        Show s = active;
        if (s == null) return;
        Minecraft mc = Minecraft.getInstance();
        long dur = DURATION[s.level];
        double t = Util.getMillis() - s.start;
        if (t < 0 || t >= dur) return;

        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        Font font = mc.font;
        int lv = s.level;
        double fade = Math.max(0.0, Math.min(1.0, Math.min(t / 350.0, (dur - t) / 600.0)));
        int accent = lv == 6 ? hsv((float) ((t / 1500.0) % 1.0), 0.55f, 1f) : COLOR[lv];

        // dim the screen
        g.fill(0, 0, w, h, argb(0x0B0616, 0.60 * fade));

        // white flash at the start of big payments
        if (lv >= 5 && t < 350) {
            g.fill(0, 0, w, h, argb(0xFFFFFF, 0.7 * (1 - t / 350.0)));
        }

        // expanding shockwave rings
        if (lv >= 4) {
            double cx = w / 2.0, cy = h * 0.45;
            for (int k = 0; k < 4; k++) {
                double tt = t - k * 450.0;
                if (tt < 0) continue;
                double p = (tt % 1800.0) / 1800.0;
                double r = p * Math.max(w, h) * 0.6;
                double al = (1 - p) * fade;
                for (int i = 0; i < 72; i++) {
                    double a = i * Math.PI * 2 / 72;
                    int x = (int) (cx + Math.cos(a) * r);
                    int y = (int) (cy + Math.sin(a) * r);
                    g.fill(x, y, x + 4, y + 4, argb(accent, al));
                }
            }
        }

        // marquee light border
        if (lv >= 1) marquee(g, w, h, t, fade, accent);

        // spinning prize wheel(s)
        if (lv >= 2) {
            double radius = Math.min(h * 0.30, w * 0.17);
            wheel(g, w * 0.20, h * 0.52, radius, t, fade, 1.0);
            if (lv >= 6) wheel(g, w * 0.80, h * 0.52, radius, t, fade, -1.0);
        }

        // confetti
        if (lv >= 3) {
            Random r = new Random(s.seed);
            int count = 40 + lv * 10;
            for (int i = 0; i < count; i++) {
                double x0 = r.nextDouble();
                double sp = 0.15 + r.nextDouble() * 0.35;
                double ph = r.nextDouble();
                int c = hsv(r.nextFloat(), 0.7f, 1f);
                int sz = 3 + r.nextInt(4);
                double yy = ((t / 1000.0 * sp + ph) % 1.0);
                int y = (int) (yy * (h + 20) - 10);
                int x = (int) (x0 * w + Math.sin(t / 350.0 + ph * 6.28) * 18);
                g.fill(x, y, x + sz, y + sz + 2, argb(c, fade));
            }
        }

        // little shake for the biggest payments at the start
        double shakeX = 0, shakeY = 0;
        if (lv >= 4 && t < 1200) {
            double k = (1 - t / 1200.0) * (lv - 2);
            shakeX = Math.sin(t / 37.0) * k;
            shakeY = Math.cos(t / 41.0) * k;
        }

        // header
        double popHead = easeOutBack(Math.min(1.0, Math.max(0.0, (t - 100) / 450.0)));
        String head = STAR + " " + HEAD[lv] + " " + STAR;
        if (fade * popHead > 0.05) {
            centered(g, font, head, w / 2.0 + shakeX, h * 0.17 + shakeY, (float) (2.4 * popHead), argb(accent, fade));
        }

        // big amount
        String amountText = PayParser.format(s.amount);
        double popAmt = easeOutBack(Math.min(1.0, Math.max(0.0, (t - 250) / 500.0)));
        float amtScale = (float) (Math.min(7.0, (w * 0.55) / Math.max(1, font.width(amountText))) * popAmt);
        int amtColor = lv >= 5 ? hsv((float) ((t / 900.0) % 1.0), 0.5f, 1f) : 0xFFD700;
        if (fade * popAmt > 0.05) {
            centered(g, font, amountText, w / 2.0 + shakeX, h * 0.30 + shakeY, amtScale, argb(amtColor, fade));
        }

        // who paid you
        double popFrom = easeOutBack(Math.min(1.0, Math.max(0.0, (t - 600) / 450.0)));
        String from = "from " + s.player;
        float fromScale = (float) (Math.min(3.4, (w * 0.5) / Math.max(1, font.width(from))) * popFrom);
        if (fade * popFrom > 0.05) {
            centered(g, font, from, w / 2.0 + shakeX, h * 0.60 + shakeY, fromScale, argb(0xFFFFFF, fade));
        }

        // extra words
        String[] words = WORDS[lv];
        if (words != null && fade > 0.05 && t > 900) {
            if (lv < 6) {
                for (int i = 0; i < words.length; i++) {
                    int col = (i % 2 == 0) ? accent : 0xFFFFFF;
                    centered(g, font, words[i], w * 0.80, h * (0.34 + i * 0.10), 2.4f, argb(col, fade));
                }
            } else {
                centered(g, font, String.join(" ", words), w / 2.0, h * 0.82, 3f, argb(accent, fade));
            }
        }
    }

    private static void marquee(GuiGraphicsExtractor g, int w, int h, double t, double fade, int accent) {
        int step = 14, size = 4, inset = 6;
        long phase = (long) (t / 110.0);
        int idx = 0;
        for (int x = inset; x < w - inset; x += step, idx++) {
            lamp(g, x, inset, size, idx, phase, fade, accent);
            lamp(g, x, h - inset - size, size, idx, phase, fade, accent);
        }
        for (int y = inset; y < h - inset; y += step, idx++) {
            lamp(g, inset, y, size, idx, phase, fade, accent);
            lamp(g, w - inset - size, y, size, idx, phase, fade, accent);
        }
    }

    private static void lamp(GuiGraphicsExtractor g, int x, int y, int size, int idx, long phase, double fade, int accent) {
        boolean on = ((idx + phase) % 3) == 0;
        g.fill(x, y, x + size, y + size, argb(on ? accent : 0x6B5A1A, fade * (on ? 1.0 : 0.55)));
    }

    private static void wheel(GuiGraphicsExtractor g, double cx, double cy, double radius, double t, double fade, double dir) {
        double p = Math.min(1.0, t / 3500.0);
        double spin = dir * (1 - Math.pow(1 - p, 3)) * Math.PI * 10;
        double grow = easeOutBack(Math.min(1.0, t / 500.0));
        double rad = radius * grow;
        int sectors = 8;
        for (double r = 6; r <= rad; r += 8) {
            int n = Math.max(6, (int) (2 * Math.PI * r / 8));
            for (int i = 0; i < n; i++) {
                double a = i * 2 * Math.PI / n;
                double ang = a + spin;
                int sector = Math.floorMod((int) Math.floor(ang / (2 * Math.PI) * sectors), sectors);
                int rgb = hsv(sector / (float) sectors, 0.85f, 1f);
                int x = (int) (cx + Math.cos(a) * r);
                int y = (int) (cy + Math.sin(a) * r);
                g.fill(x, y, x + 3, y + 3, argb(rgb, fade));
            }
        }
        g.fill((int) cx - 6, (int) cy - 6, (int) cx + 6, (int) cy + 6, argb(0xFFC800, fade));
        int px = (int) cx;
        int py = (int) (cy - radius) - 14;
        for (int row = 0; row < 10; row++) {
            g.fill(px - 10 + row, py + row, px + 10 - row, py + row + 1, argb(0xFFFFFF, fade));
        }
    }

    private static void centered(GuiGraphicsExtractor g, Font font, String text, double cx, double cy, float scale, int argb) {
        if (scale <= 0.01f) return;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) cx, (float) cy);
        m.scale(scale, scale);
        g.text(font, text, -(font.width(text) / 2), -4, argb, true);
        m.popMatrix();
    }

    private static double easeOutBack(double x) {
        double c1 = 1.70158;
        double c3 = c1 + 1;
        return 1 + c3 * Math.pow(x - 1, 3) + c1 * Math.pow(x - 1, 2);
    }

    private static int argb(int rgb, double alpha) {
        int a = (int) Math.max(0, Math.min(255, alpha * 255));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static int hsv(float h, float s, float v) {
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
