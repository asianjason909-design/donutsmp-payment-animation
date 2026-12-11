package com.realphone;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import static com.realphone.PhoneRenderer.*;

/**
 * YouTube app: the real YouTube website, running in a Chromium browser inside the phone screen.
 * Needs the free "MCEF Modern" mod. This class never touches MCEF directly (so the phone works without it).
 */
final class YouTubeApp {
    static final int PX_W = 360, PX_H = 650;                    // browser size in pixels (phone-shaped)
    static final int AX = SX, AY = SY + 12, AW = SW, AH = 148;   // where it sits on the phone screen (phone units)
    static boolean open;                                         // a browser currently exists

    private YouTubeApp() {}

    static boolean installed() { return FabricLoader.getInstance().isModLoaded("mcef-modern"); }

    static void draw(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        if (!installed()) {
            text(g, "YouTube needs a free mod", 0, SY + 52, 0xFFFFFFFF, 0.65f, true, SW - 8);
            text(g, "MCEF Modern", 0, SY + 66, 0xFFFF6B5E, 0.95f, true, SW - 8);
            text(g, "Download it on Modrinth,", 0, SY + 84, 0xFF8E8E93, 0.5f, true, SW - 8);
            text(g, "put it in your mods folder", 0, SY + 92, 0xFF8E8E93, 0.5f, true, SW - 8);
            text(g, "and restart the game.", 0, SY + 100, 0xFF8E8E93, 0.5f, true, SW - 8);
        } else {
            String status = YouTubeBridge.draw(g, AX, AY, AW, AH);
            open = YouTubeBridge.isOpen();
            if (status != null) {
                String[] p = status.split("\\|", 2);
                text(g, p[0], 0, SY + 70, 0xFFFFFFFF, 0.8f, true, SW - 8);
                if (p.length > 1) text(g, p[1], 0, SY + 82, 0xFF8E8E93, 0.6f, true, SW - 8);
                int dots = (Phone.pageTicks / 8) % 4;
                text(g, ".".repeat(dots), 0, SY + 92, 0xFF8E8E93, 0.8f, true, 20);
            }
        }
        if (installed() && open) toolbar(g);
        Wallpaper.maskCorners(g, SX, SY, SW, SH, SR, 0xFF0B0B0D);
    }

    /** Back / Reload / PC site / Volume buttons under the web page. */
    private static void toolbar(GuiGraphicsExtractor g) {
        int ty = SY + 160;
        g.fill(SX, ty, SX + SW, ty + 12, 0xFF151517);
        int bw = 15, gap = 1, x0 = SX + 1;
        String[] lbl = {"Back", "Redo", YouTubeBridge.desktop ? "Phone" : "PC", "Vol-", "Vol+"};
        String[] ids = {"yt:back", "yt:reload", "yt:pc", "yt:vdown", "yt:vup"};
        for (int i = 0; i < 5; i++) {
            float bx = x0 + i * (bw + gap);
            boolean on = i == 2 && YouTubeBridge.desktop;
            rrect(g, bx, ty + 1.5f, bw, 9, 4, on ? 0xFF0A84FF : 0xFF3A3A3E, on ? 0xFF0A6FDB : 0xFF2A2A2D);
            text(g, lbl[i], bx + bw / 2f, ty + 3.4f, 0xFFFFFFFF, 0.4f, true, bw - 2);
            hit(ids[i], bx, ty, bw, 12);
        }
    }

    static boolean onHit(String id) {
        switch (id) {
            case "yt:back" -> { if (!YouTubeBridge.goBack()) Phone.toast("Nothing to go back to"); else Sfx.play("tap"); return true; }
            case "yt:reload" -> { Sfx.play("tap"); YouTubeBridge.reload(); return true; }
            case "yt:pc" -> {
                Sfx.play("tap");
                YouTubeBridge.toggleDesktop();
                Phone.toast(YouTubeBridge.desktop ? "Computer site (try this for LIVE)" : "Phone site");
                return true;
            }
            case "yt:vdown" -> { Sfx.play("tap"); YouTubeBridge.setVolume(YouTubeBridge.volume - 1); Phone.toast("Volume " + YouTubeBridge.volume * 10 + "%"); return true; }
            case "yt:vup" -> { Sfx.play("tap"); YouTubeBridge.setVolume(YouTubeBridge.volume + 1); Phone.toast("Volume " + YouTubeBridge.volume * 10 + "%"); return true; }
            default -> { return false; }
        }
    }

    static void closeIfOpen() {
        if (open) {
            if (installed()) YouTubeBridge.close();
            open = false;
        }
    }

    // ---- screen position -> browser pixels (touch mode: the phone is drawn straight, no rotation)
    private static double bx(double mx) { return (((float) mx - lastCx) / lastScale - AX) * PX_W / AW; }

    private static double by(double my) { return (((float) my - lastCy) / lastScale - AY) * PX_H / AH; }

    static boolean inside(double mx, double my) {
        double x = bx(mx), y = by(my);
        return x >= 0 && y >= 0 && x < PX_W && y < PX_H;
    }

    static void mouseMoved(double mx, double my) {
        if (open) YouTubeBridge.mouseMove((int) bx(mx), (int) by(my));
    }

    /** The same mouse event, but at a different position (found by name so it works whatever the exact constructor is). */
    private static MouseButtonEvent moved(MouseButtonEvent e, double x, double y) {
        try {
            Object info = e.getClass().getMethod("buttonInfo").invoke(e);
            for (java.lang.reflect.Constructor<?> c : e.getClass().getConstructors()) {
                Class<?>[] t = c.getParameterTypes();
                if (t.length == 3 && t[0] == double.class && t[1] == double.class && t[2].isInstance(info)) {
                    return (MouseButtonEvent) c.newInstance(x, y, info);
                }
                if (t.length == 4 && t[0] == double.class && t[1] == double.class && t[2] == int.class && t[3] == int.class) {
                    return (MouseButtonEvent) c.newInstance(x, y, e.button(), e.modifiers());
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return null;
    }

    static void mouseClicked(MouseButtonEvent e, boolean doubled) {
        if (!open || !inside(e.x(), e.y())) return;
        YouTubeBridge.mouseMove((int) bx(e.x()), (int) by(e.y()));
        MouseButtonEvent m = moved(e, bx(e.x()), by(e.y()));
        if (m != null) YouTubeBridge.mouseClick(m, doubled);
    }

    static void mouseReleased(MouseButtonEvent e) {
        if (!open) return;
        MouseButtonEvent m = moved(e, bx(e.x()), by(e.y()));
        if (m != null) YouTubeBridge.mouseRelease(m);
    }

    static void scrolled(double mx, double my, double amount) {
        if (open && inside(mx, my)) {
            YouTubeBridge.mouseMove((int) bx(mx), (int) by(my));
            YouTubeBridge.scroll((int) bx(mx), (int) by(my), amount);
        }
    }

    static void key(KeyEvent e, boolean down) { if (open) YouTubeBridge.key(e, down); }

    static void chr(CharacterEvent e) { if (open) YouTubeBridge.chr(e); }
}
