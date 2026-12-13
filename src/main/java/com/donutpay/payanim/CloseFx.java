package com.donutpay.payanim;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

import java.util.Random;

/**
 * "TV power-off" close animation for the menu screens:
 * the whole menu squishes into a glowing line (with a white flash), the line shrinks into a bright dot,
 * sparks shoot out, and the dot blinks away to reveal the game.
 */
final class CloseFx {
    static final long DURATION = 560;
    private static final double SQUISH = 0.5; // first half: squish, second half: line -> dot

    private CloseFx() {}

    /** p = 0..1 through the close. body draws the normal menu. */
    static void draw(GuiGraphicsExtractor g, int w, int h, double p, Runnable body) {
        double cx = w / 2.0, cy = h / 2.0;
        if (p < SQUISH) {
            double a = p / SQUISH;
            double e = a * a * a;
            double sy = Math.max(0.012, 1 - e);
            double sx = 1 + 0.05 * Math.sin(Math.PI * a);
            Matrix3x2fStack m = g.pose();
            m.pushMatrix();
            m.translate((float) cx, (float) cy);
            m.scale((float) sx, (float) sy);
            m.translate((float) -cx, (float) -cy);
            body.run();
            g.fill(0, 0, w, h, HudOverlay.argb(0xFFFFFF, Math.min(0.9, a * 1.1)));
            m.popMatrix();
            // scanline glow hugging the squished screen
            double half = h * sy / 2;
            g.fill(0, (int) (cy - half) - 1, w, (int) (cy - half) + 1, HudOverlay.argb(0xBFE6FF, 0.6 * a));
            g.fill(0, (int) (cy + half) - 1, w, (int) (cy + half) + 1, HudOverlay.argb(0xBFE6FF, 0.6 * a));
        } else {
            double b = (p - SQUISH) / (1 - SQUISH);
            double e = 1 - Math.pow(1 - b, 3);
            double lw = w * Math.max(0, 1 - e * 1.05);
            if (lw > 2) {
                g.fill((int) (cx - lw / 2), (int) cy - 4, (int) (cx + lw / 2), (int) cy + 4, HudOverlay.argb(0x5AD8FF, 0.18 * (1 - b)));
                g.fill((int) (cx - lw / 2), (int) cy - 2, (int) (cx + lw / 2), (int) cy + 2, HudOverlay.argb(0xBFE6FF, 0.5 * (1 - b)));
                g.fill((int) (cx - lw / 2), (int) cy - 1, (int) (cx + lw / 2), (int) cy + 1, HudOverlay.argb(0xFFFFFF, 1 - b * 0.5));
            }
            // the dot: grows a little as the line arrives, then blinks out
            double dot = b < 0.7 ? 2 + 4 * (b / 0.7) : 6 * (1 - (b - 0.7) / 0.3);
            if (dot > 0.3) {
                HudOverlay.disc(g, cx, cy, dot * 3, 0x5AD8FF, 0.15 * (1 - b));
                HudOverlay.disc(g, cx, cy, dot * 1.8, 0xBFE6FF, 0.4 * (1 - b * 0.5));
                HudOverlay.disc(g, cx, cy, dot, 0xFFFFFF, 1.0);
            }
            // sparks flying out of the dot
            if (b > 0.55) {
                double s = (b - 0.55) / 0.45;
                Random r = new Random(7);
                for (int i = 0; i < 16; i++) {
                    double an = r.nextDouble() * Math.PI * 2;
                    double sp = (40 + r.nextDouble() * 90) * s;
                    int x = (int) (cx + Math.cos(an) * sp), y = (int) (cy + Math.sin(an) * sp * 0.7);
                    int c = i % 3 == 0 ? 0xFFD700 : (i % 3 == 1 ? 0x5AD8FF : 0xFF4FD8);
                    g.fill(x, y, x + 2, y + 2, HudOverlay.argb(c, 1 - s));
                }
            }
        }
    }
}
