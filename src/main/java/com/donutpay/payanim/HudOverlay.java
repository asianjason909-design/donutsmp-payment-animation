package com.donutpay.payanim;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.joml.Matrix3x2fStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Screen-only effects (nobody else sees them):
 *  - $1M to $99.99M  : small toast in the top-right (name + amount)
 *  - $100M   : prize wheel      - $1B   : coin storm      - $10B : slot machine
 *  - $100B   : rocket + fireworks                           - $1T  : galaxy + lightning
 */
final class HudOverlay {
    static final int FIRST_TIER = 8; // tier 8 = $100M (first full overlay)

    private static final String STAR = "\u2605";
    private static final String[] HEAD = {
        "MASSIVE PAYMENT", "OUT OF THIS WORLD", "LEGENDARY PAYMENT", "MYTHIC PAYMENT", "ULTIMATE PAYMENT"
    };
    private static final int[] COLOR = {0xB066FF, 0x55FFAA, 0xFF66CC, 0xFF7A1A, 0xFFFFFF};
    private static final long[] DURATION = {5000, 7500, 7000, 7000, 10000};
    private static final long TOAST_MS = 4500;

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

    private static final class Toast {
        final String name;
        final double amount;
        final long start;

        Toast(String name, double amount) {
            this.name = name;
            this.amount = amount;
            this.start = System.currentTimeMillis();
        }
    }

    private static final Deque<Show> QUEUE = new ArrayDeque<>();
    private static final List<Toast> TOASTS = new ArrayList<>();
    private static Show active;

    private HudOverlay() {}

    static void register() {
        HudElementRegistry.attachElementBefore(
            VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath("payanim", "overlay"),
            (graphics, tickCounter) -> render(graphics));
    }

    /** Full-screen show. tier = floor(log10(amount)); 8 = $100M ... 12 = $1T */
    static void start(String player, double amount, int tier) {
        int level = Math.max(0, Math.min(4, tier - FIRST_TIER));
        if (QUEUE.size() >= 8) return;
        QUEUE.add(new Show(player, amount, level));
    }

    /** Small top-right notification. */
    static void toast(String name, double amount) {
        if (TOASTS.size() >= 6) TOASTS.remove(0);
        TOASTS.add(new Toast(name, amount));
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.player != null) {
            mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                Sfx.get("coin"), SoundSource.PLAYERS, 1f, 1f, false);
        }
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            QUEUE.clear();
            TOASTS.clear();
            active = null;
            return;
        }
        long now = System.currentTimeMillis();
        TOASTS.removeIf(t -> now - t.start >= TOAST_MS);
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

    private static void add(List<Cue> l, long at, String name, float pitch) {
        l.add(new Cue(at, Sfx.get(name), pitch));
    }

    private static void addVanilla(List<Cue> l, long at, SoundEvent ev, float pitch) {
        l.add(new Cue(at, ev, pitch));
    }

    private static Cue[] cues(int level) {
        List<Cue> l = new ArrayList<>();
        switch (level) {
            case 0 -> { // $100M prize wheel: whoosh, horn, then wheel ticks slowing down
                add(l, 0, "whoosh", 1f);
                add(l, 150, "horn", 0.9f);
                add(l, 600, "sparkle", 1f);
                long[] ticks = {900, 1000, 1100, 1230, 1380, 1560, 1780, 2050, 2400, 2850, 3400};
                for (long tk : ticks) add(l, tk, "tick", 0.9f);
                add(l, 3600, "cash", 1f);
            }
            case 1 -> { // $1B rockets
                add(l, 0, "horn", 1f);
                for (int k = 0; k < 6; k++) {
                    add(l, k * 1200L, "rocket", 1f);
                    add(l, k * 1200L + 800, "firework", 1f + (k % 2) * 0.1f);
                }
                add(l, 4000, "sparkle", 1f);
                add(l, 5200, "chime_up", 1f);
            }
            case 2 -> { // $10B slot machine
                add(l, 0, "chime_up", 1f);
                add(l, 300, "slot_spin", 1f);
                add(l, 1500, "slot_spin", 1f);
                add(l, 1800, "slot_stop", 1f);
                add(l, 2500, "slot_stop", 1.15f);
                add(l, 3200, "slot_stop", 1.3f);
                add(l, 3900, "jackpot", 1f);
                add(l, 3900, "horn", 1f);
                for (int i = 0; i < 5; i++) add(l, 4300 + i * 150L, "coin", 0.9f + i * 0.1f);
            }
            case 3 -> { // $100B coin storm
                add(l, 0, "cash", 1f);
                add(l, 100, "whoosh", 0.9f);
                float[] pit = {1f, 1.25f, 0.9f, 1.5f, 1.1f, 1.35f, 0.95f, 1.6f, 1.2f, 1.45f, 1.05f, 1.3f};
                for (int i = 0; i < pit.length; i++) add(l, 300 + i * 260L, "coin", pit[i]);
                add(l, 1200, "crowd", 1f);
                add(l, 3500, "chime_up", 1f);
                add(l, 4500, "sparkle", 1f);
            }
            default -> { // $1T galaxy: boom, riser, choir, a boom on every lightning bolt
                add(l, 0, "boom", 1f);
                add(l, 100, "riser", 1f);
                add(l, 200, "choir", 1f);
                long[] bolts = {1700, 3400, 5100, 6800, 8500};
                for (int i = 0; i < bolts.length; i++) {
                    add(l, bolts[i], "boom", 0.9f + (i % 3) * 0.1f);
                    addVanilla(l, bolts[i], SoundEvents.LIGHTNING_BOLT_THUNDER, 1f);
                }
                add(l, 2500, "sparkle", 1f);
                add(l, 4200, "sparkle", 1.1f);
                add(l, 5900, "sparkle", 1.2f);
                add(l, 3400, "horn", 1f);
                add(l, 8500, "horn", 1.1f);
                add(l, 8800, "jackpot", 1f);
                add(l, 8800, "crowd", 1f);
                addVanilla(l, 8800, SoundEvents.ENDER_DRAGON_DEATH, 1f);
            }
        }
        l.sort(Comparator.comparingLong(Cue::at));
        return l.toArray(new Cue[0]);
    }

    // ================================================================ render

    private static void render(GuiGraphicsExtractor g) {
        if (active != null) renderShow(g, active);
        renderToasts(g);
    }

    private static void renderShow(GuiGraphicsExtractor g, Show s) {
        Minecraft mc = Minecraft.getInstance();
        long dur = DURATION[s.level];
        double t = System.currentTimeMillis() - s.start;
        if (t < 0 || t >= dur) return;

        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        Font font = mc.font;
        int lv = s.level;
        double fade = Math.max(0.0, Math.min(1.0, Math.min(t / 350.0, (dur - t) / 600.0)));
        int accent = lv == 4 ? hsv((float) ((t / 1500.0) % 1.0), 0.55f, 1f) : COLOR[lv];

        g.fill(0, 0, w, h, argb(0x0B0616, (lv == 3 ? 0.50 : 0.60) * fade));

        switch (lv) {
            case 0 -> sceneWheel(g, font, w, h, t, fade, accent, s);
            case 1 -> sceneRocket(g, font, w, h, t, fade, s);
            case 2 -> sceneSlots(g, font, w, h, t, fade, accent);
            case 3 -> sceneCoins(g, font, w, h, t, fade, s);
            default -> sceneGalaxy(g, font, w, h, t, fade, accent, s);
        }

        // small shake at the start of the two biggest levels
        double shakeX = 0, shakeY = 0;
        if (lv >= 3 && t < 1200) {
            double k = (1 - t / 1200.0) * (lv - 1);
            shakeX = Math.sin(t / 37.0) * k;
            shakeY = Math.cos(t / 41.0) * k;
        }

        // header
        double popHead = easeOutBack(clamp01((t - 100) / 450.0));
        if (fade * popHead > 0.05) {
            centered(g, font, STAR + " " + HEAD[lv] + " " + STAR, w / 2.0 + shakeX, h * 0.14 + shakeY,
                (float) (2.4 * popHead), argb(accent, fade));
        }

        // big amount
        String amountText = PayParser.format(s.amount);
        double popAmt = easeOutBack(clamp01((t - 250) / 500.0));
        float amtScale = (float) (Math.min(7.0, (w * 0.5) / Math.max(1, font.width(amountText))) * popAmt);
        int amtColor = lv >= 3 ? hsv((float) ((t / 900.0) % 1.0), 0.5f, 1f) : 0xFFD700;
        if (fade * popAmt > 0.05) {
            centered(g, font, amountText, w / 2.0 + shakeX, h * 0.27 + shakeY, amtScale, argb(amtColor, fade));
        }

        // who paid
        double popFrom = easeOutBack(clamp01((t - 600) / 450.0));
        String from = "from " + s.player;
        float fromScale = (float) (Math.min(3.2, (w * 0.4) / Math.max(1, font.width(from))) * popFrom);
        if (fade * popFrom > 0.05) {
            centered(g, font, from, w / 2.0 + shakeX, h * 0.47 + shakeY, fromScale, argb(0xFFFFFF, fade));
        }
    }

    // ------------------------------------------------ level 0: $100M prize wheel
    private static void sceneWheel(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, int accent, Show s) {
        marquee(g, w, h, t, fade, accent);
        double radius = Math.min(h * 0.24, w * 0.13);
        wheel(g, w * 0.17, h * 0.64, radius, t, fade, 1.0);
        confetti(g, w, h, t, fade, s.seed, 45);
        if (fade > 0.05 && t > 900) {
            String[] words = {"WHEEL", "OF", "MONEY!"};
            for (int i = 0; i < words.length; i++) {
                centered(g, font, words[i], w * 0.84, h * (0.52 + i * 0.11), 2.4f,
                    argb(i % 2 == 0 ? accent : 0xFFFFFF, fade));
            }
        }
    }

    // ------------------------------------------------ level 1: $1B coin storm
    private static void sceneCoins(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        for (int i = 0; i < 12; i++) {
            g.fill(0, h - i * 6 - 6, w, h - i * 6, argb(0xFFB000, fade * 0.045 * (12 - i)));
        }
        Random r = new Random(s.seed);
        for (int i = 0; i < 80; i++) {
            double x0 = r.nextDouble();
            double sp = 0.35 + r.nextDouble() * 0.5;
            double ph = r.nextDouble();
            int sz = 6 + r.nextInt(7);
            double yy = (t / 1000.0 * sp + ph) % 1.0;
            int y = (int) (yy * (h + 30) - 20);
            int x = (int) (x0 * w + Math.sin(t / 300.0 + ph * 6.28) * 10);
            g.fill(x, y, x + sz, y + sz, argb(0xB8860B, fade));
            g.fill(x + 1, y + 1, x + sz - 1, y + sz - 1, argb(0xFFD700, fade));
            g.fill(x + 2, y + 2, x + sz / 2, y + sz / 2, argb(0xFFF3A0, fade * 0.9));
        }
        if (fade > 0.05 && t > 900) {
            double pulse = 3.0 + Math.sin(t / 150.0) * 0.25;
            centered(g, font, "$ MONEY STORM $", w / 2.0, h * 0.84, (float) pulse, argb(0xFFD700, fade));
        }
    }

    // ------------------------------------------------ level 2: $10B slot machine
    private static void sceneSlots(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, int accent) {
        marquee(g, w, h, t, fade, accent);
        int reelW = (int) Math.min(w * 0.10, 64);
        int reelH = (int) (reelW * 1.25);
        int gap = Math.max(4, reelW / 6);
        int total = reelW * 3 + gap * 2;
        int x0 = w / 2 - total / 2;
        int y0 = (int) (h * 0.70) - reelH / 2;
        String[] sym = {"7", "$", STAR, "M", "B"};
        for (int i = 0; i < 3; i++) {
            int rx = x0 + i * (reelW + gap);
            long lock = 1800 + i * 700L;
            boolean locked = t >= lock;
            g.fill(rx - 3, y0 - 3, rx + reelW + 3, y0 + reelH + 3, argb(locked ? 0xFFD700 : accent, fade));
            g.fill(rx, y0, rx + reelW, y0 + reelH, argb(0x120A24, fade));
            String text = locked ? "7" : sym[((int) (t / 70.0) + i * 2) % sym.length];
            centered(g, font, text, rx + reelW / 2.0, y0 + reelH / 2.0, reelW / 16f,
                argb(locked ? 0xFFD700 : 0xFFFFFF, fade));
        }
        if (t > 3900 && fade > 0.05 && ((int) (t / 200.0)) % 2 == 0) {
            centered(g, font, "JACKPOT!!!", w / 2.0, h * 0.91, 3.2f, argb(0xFFD700, fade));
        }
    }

    // ------------------------------------------------ level 3: $100B rocket + fireworks
    private static void sceneRocket(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        for (int k = 0; k < 6; k++) {
            double lt = t - k * 1200.0;
            if (lt < 0) continue;
            Random r = new Random(s.seed + k * 31L);
            double rx = w * (0.10 + 0.80 * r.nextDouble());
            double apexY = h * (0.64 + 0.18 * r.nextDouble());
            int col = hsv(r.nextFloat(), 0.7f, 1f);
            double rise = 800.0;
            if (lt < rise) {
                double p = lt / rise;
                double ry = (h + 10) - ((h + 10) - apexY) * (1 - (1 - p) * (1 - p));
                int x = (int) rx;
                int y = (int) ry;
                for (int j = 0; j < 9; j++) {
                    g.fill(x - 1, y + 16 + j * 5, x + 1, y + 18 + j * 5, argb(0xFFB020, fade * (1 - j / 9.0)));
                }
                g.fill(x - 3, y, x + 3, y + 14, argb(0xFFFFFF, fade));
                g.fill(x - 2, y - 3, x + 2, y, argb(0xFF3030, fade));
                g.fill(x - 1, y - 5, x + 1, y - 3, argb(0xFF3030, fade));
                g.fill(x - 6, y + 8, x - 3, y + 14, argb(0xFF3030, fade));
                g.fill(x + 3, y + 8, x + 6, y + 14, argb(0xFF3030, fade));
                g.fill(x - 1, y + 4, x + 1, y + 7, argb(0x55AAFF, fade));
                int fl = 6 + ((int) (lt / 60.0) % 3) * 3;
                g.fill(x - 2, y + 14, x + 2, y + 14 + fl, argb(0xFF9A1A, fade));
                g.fill(x - 1, y + 14, x + 1, y + 14 + fl / 2, argb(0xFFE060, fade));
            } else {
                double bt = lt - rise;
                if (bt < 1100) {
                    double p = bt / 1100.0;
                    double al = (1 - p) * fade;
                    for (int ring = 0; ring < 2; ring++) {
                        double rad = (ring == 0 ? 1.0 : 0.6) * (10 + 75 * p);
                        int n = ring == 0 ? 32 : 20;
                        for (int i = 0; i < n; i++) {
                            double a = i * Math.PI * 2 / n + ring * 0.3;
                            int x = (int) (rx + Math.cos(a) * rad);
                            int y = (int) (apexY + Math.sin(a) * rad);
                            g.fill(x, y, x + 4, y + 4, argb(ring == 0 ? col : 0xFFFFFF, al));
                        }
                    }
                }
            }
        }
        if (fade > 0.05 && t > 700) {
            centered(g, font, "TO THE MOON!", w / 2.0, h * 0.58, (float) (2.6 + Math.sin(t / 130.0) * 0.2),
                argb(0xFF7A1A, fade));
        }
    }

    // ------------------------------------------------ level 4: $1T galaxy + lightning
    private static void sceneGalaxy(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, int accent, Show s) {
        if (t < 350) g.fill(0, 0, w, h, argb(0xFFFFFF, 0.7 * (1 - t / 350.0)));
        double cx = w / 2.0, cy = h * 0.52;
        double grow = clamp01(t / 1500.0);
        double maxR = Math.hypot(w, h) * 0.5 * grow;
        double spin = t / 2600.0;
        for (int arm = 0; arm < 5; arm++) {
            for (double rr = 8; rr < maxR; rr += 7) {
                for (int j = 0; j < 2; j++) {
                    double a = arm * 2 * Math.PI / 5 + rr * 0.03 + spin + j * 0.07;
                    int x = (int) (cx + Math.cos(a) * rr);
                    int y = (int) (cy + Math.sin(a) * rr * 0.62);
                    int c = hsv((float) (((rr / Math.max(1, maxR)) * 0.8 + t / 3500.0) % 1.0), 0.65f, 1f);
                    g.fill(x, y, x + 3, y + 3, argb(c, fade * 0.9));
                }
            }
        }
        g.fill((int) cx - 8, (int) cy - 8, (int) cx + 8, (int) cy + 8, argb(0xFFFFFF, fade));
        shockwaves(g, w, h, cx, cy, t, fade, accent);
        marquee(g, w, h, t, fade, accent);

        // lightning bolts
        long bolt = (long) (t / 1700.0);
        double bt = t % 1700.0;
        if (t > 600 && bt < 130) {
            Random r = new Random(s.seed + bolt * 17L);
            int x = (int) (w * (0.15 + 0.7 * r.nextDouble()));
            int y = 0;
            while (y < h * 0.5) {
                int nx = x + r.nextInt(31) - 15;
                int ny = y + 18;
                g.fill(Math.min(x, nx), y, Math.max(x, nx) + 3, ny, argb(0xFFFFFF, fade));
                x = nx;
                y = ny;
            }
        }
        if (fade > 0.05 && t > 900) {
            centered(g, font, "THE ULTIMATE PAYOUT", w / 2.0, h * 0.90, 2.8f, argb(accent, fade));
        }
    }

    // ================================================================ top-right toasts

    private static void renderToasts(GuiGraphicsExtractor g) {
        if (TOASTS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int w = mc.getWindow().getGuiScaledWidth();
        long now = System.currentTimeMillis();
        int slot = 0;
        for (Toast ts : TOASTS) {
            double t = now - ts.start;
            if (t < 0 || t >= TOAST_MS) continue;
            double in = easeOutBack(clamp01(t / 300.0));
            double a = clamp01((TOAST_MS - t) / 400.0);
            if (a < 0.05) continue;

            String line1 = ts.name;
            String line2 = "+" + PayParser.format(ts.amount);
            int textW = Math.max(font.width(line1), font.width(line2));
            int boxW = textW + 36;
            int boxH = 24;
            int x = (int) (w - (boxW + 6) * Math.min(1.0, in));
            int y = 8 + slot * (boxH + 4);

            g.fill(x, y, x + boxW, y + boxH, argb(0x101018, 0.85 * a));
            g.fill(x, y, x + 3, y + boxH, argb(0x55FF55, a));
            int avatar = hsv(((ts.name.hashCode() & 0x7fffffff) % 360) / 360f, 0.6f, 0.8f);
            g.fill(x + 6, y + 3, x + 24, y + 21, argb(avatar, a));
            if (!ts.name.isEmpty()) {
                String initial = ts.name.substring(0, 1).toUpperCase(Locale.ROOT);
                g.text(font, initial, x + 15 - font.width(initial) / 2, y + 8, argb(0xFFFFFF, a), true);
            }
            g.text(font, line1, x + 29, y + 3, argb(0xFFFFFF, a), true);
            g.text(font, line2, x + 29, y + 13, argb(0x55FF55, a), true);
            slot++;
        }
    }

    // ================================================================ shared pieces

    private static void shockwaves(GuiGraphicsExtractor g, int w, int h, double cx, double cy, double t, double fade, int accent) {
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

    private static void confetti(GuiGraphicsExtractor g, int w, int h, double t, double fade, long seed, int count) {
        Random r = new Random(seed);
        for (int i = 0; i < count; i++) {
            double x0 = r.nextDouble();
            double sp = 0.15 + r.nextDouble() * 0.35;
            double ph = r.nextDouble();
            int c = hsv(r.nextFloat(), 0.7f, 1f);
            int sz = 3 + r.nextInt(4);
            double yy = (t / 1000.0 * sp + ph) % 1.0;
            int y = (int) (yy * (h + 20) - 10);
            int x = (int) (x0 * w + Math.sin(t / 350.0 + ph * 6.28) * 18);
            g.fill(x, y, x + sz, y + sz + 2, argb(c, fade));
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
        double rad = radius * easeOutBack(Math.min(1.0, t / 500.0));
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

    private static double clamp01(double x) {
        return Math.max(0.0, Math.min(1.0, x));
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
