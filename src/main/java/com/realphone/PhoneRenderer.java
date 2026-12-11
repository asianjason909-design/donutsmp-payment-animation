package com.realphone;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Draws the phone, the first-person arm and every app screen.
 * Everything is drawn in "phone units" (body 90 x 190) with the GUI pose stack scaled/rotated,
 * and ALL text goes through {@link #text} which shrinks/ellipsizes it to stay inside the screen.
 */
public final class PhoneRenderer {
    // body + screen geometry (phone units, origin = phone centre)
    static final int BW = 90, BH = 190, BR = 13;
    static final int SX = -41, SY = -91, SW = 82, SH = 182, SR = 10;

    record Hit(String id, float x, float y, float w, float h) {}
    private static final List<Hit> hits = new ArrayList<>();
    private static List<PlayerInfo> contactList = new ArrayList<>();

    // last transform, used to map the mouse into phone space in touch mode
    static float lastCx, lastCy, lastScale = 1f;

    // when set, rrect() leaves this rectangle empty (used so the camera viewfinder is see-through)
    private static boolean holeOn;
    private static int holeX0, holeY0, holeX1, holeY1;

    private PhoneRenderer() {}

    // ------------------------------------------------------------------ main entry
    public static void draw(GuiGraphicsExtractor g, int W, int H, float pt, boolean touch) {
        if (Phone.raise < 0.01f && Phone.prevRaise < 0.01f) return;
        if (Phone.hidden()) return;

        float raise = Mth.lerp(pt, Phone.prevRaise, Phone.raise);
        float zoom = Mth.lerp(pt, Phone.prevZoom, Phone.zoom);
        float er = 1f - (float) Math.pow(1f - raise, 3);           // ease-out
        float sx = touch ? 0 : Mth.lerp(pt, Phone.prevSwayX, Phone.swayX);
        float sy = touch ? 0 : Mth.lerp(pt, Phone.prevSwayY, Phone.swayY);

        float scale = H * (0.00326f + zoom * 0.0017f);
        float heldY = H * 0.80f, hiddenY = H * 1.55f;
        float cy = Mth.lerp(er, hiddenY, heldY);
        cy = Mth.lerp(zoom, cy, H * 0.5f) + sy * scale * 0.6f;
        float cx = Mth.lerp(zoom, W * 0.20f, W * 0.5f) + sx * scale * 0.5f;   // held on the LEFT, zoom centres it
        float rot = touch ? 0f : (float) Math.toRadians(sx * 0.9f) + (1f - er) * 0.25f;
        lastCx = cx; lastCy = cy; lastScale = scale;

        Minecraft mc = Minecraft.getInstance();
        hits.clear();

        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(cx, cy);
        pose.rotate(rot);
        pose.scale(scale, scale);

        Identifier skin = mc.player != null ? mc.player.getSkin().body().texturePath() : null;

        // 3D: the phone has real thickness. The edge leans the way you turn / tilt it.
        float dirX = 0.42f + Mth.clamp(sx * 0.03f, -0.5f, 0.6f);
        float dirY = 0.50f + Mth.clamp(sy * 0.03f, -0.4f, 0.5f);
        float depth = 7f;
        if (Phone.page != Phone.Page.CAMERA) shadow(g, -BW / 2f + 3 + dirX * depth, -BH / 2f + 5 + dirY * depth, BW, BH, BR, 7f, 150);
        if (Phone.page == Phone.Page.CAMERA) {
            holeOn = true; holeX0 = SX; holeX1 = SX + SW; holeY0 = SY + 22; holeY1 = SY + 128;
        }
        drawBody(g, dirX, dirY, depth);
        holeOn = false;

        float sl = Mth.lerp(pt, Phone.prevScreenLevel, Phone.screenLevel);
        if (sl < 0.03f) {
            rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF060608);          // screen off: black glass
        } else {
            drawScreen(g, skin);
            if (sl < 0.99f) {                                              // fading in / out
                int a = (int) ((1f - sl) * 255) << 24;
                rrect(g, SX, SY, SW, SH, SR, a, a);
            }
        }

        glassGlare(g, sx, sy);
        pose.popMatrix();
    }

    // ------------------------------------------------------------------ the phone itself
    /** Titanium frame with real depth, antenna bands, buttons and a glass front. */
    private static void drawBody(GuiGraphicsExtractor g, float dirX, float dirY, float depth) {
        float l = -BW / 2f, t = -BH / 2f;
        // side walls (layers stepping back give the thickness)
        int layers = 6;
        for (int k = layers; k >= 1; k--) {
            float f = k / (float) layers;
            int top = lerpColor(0xFFB8B3A8, 0xFF6E6A62, f);
            int bot = lerpColor(0xFF6E6A62, 0xFF35332F, f);
            rrect(g, l + dirX * depth * f, t + dirY * depth * f, BW, BH, BR, top, bot);
        }
        // a lit chamfer where the side meets the front, then the brushed titanium band
        rrect(g, l - 1.6f, t - 1.6f, BW + 3.2f, BH + 3.2f, BR + 1.6f, 0xFFE9E5DC, 0xFF9C978D);
        rrect(g, l - 1.1f, t - 1.1f, BW + 2.2f, BH + 2.2f, BR + 1.1f, 0xFFC9C4B9, 0xFF7F7B72);
        // antenna lines cut through the band
        int ant = 0xFF5E5A53;
        ffill(g, l - 1.6f, t + 18, l - 0.2f, t + 19.2f, ant);
        ffill(g, BW / 2f + 0.2f, t + 18, BW / 2f + 1.6f, t + 19.2f, ant);
        ffill(g, l - 1.6f, -t - 19.2f, l - 0.2f, -t - 18, ant);
        ffill(g, BW / 2f + 0.2f, -t - 19.2f, BW / 2f + 1.6f, -t - 18, ant);
        ffill(g, -12, t - 1.6f, -10.8f, t - 0.2f, ant);
        ffill(g, 10.8f, -t + 0.2f, 12, -t + 1.6f, ant);
        // buttons: action, volume up/down (left), side button (right)
        button(g, l - 2.6f, -62, 11);
        button(g, l - 2.6f, -46, 15);
        button(g, l - 2.6f, -27, 15);
        button(g, BW / 2f + 1.0f, -44, 26);
        // black glass front with a thin lit rim
        rrect(g, l, t, BW, BH, BR, 0xFF202126, 0xFF0A0A0C);
        rrect(g, l + 0.5f, t + 0.5f, BW - 1, BH - 1, BR - 0.5f, 0xFF0E0F12, 0xFF050506);
    }

    private static void button(GuiGraphicsExtractor g, float x, float y, float h) {
        rrect(g, x, y, 1.6f, h, 0.8f, 0xFFDAD5CB, 0xFF8B867D);
        ffill(g, x + 0.25f, y + 0.8f, x + 0.6f, y + h - 0.8f, 0x66FFFFFF);
    }

    /** A soft diagonal reflection that slides across the glass as you move. */
    private static void glassGlare(GuiGraphicsExtractor g, float sx, float sy) {
        float shift = sx * 1.6f + sy * 0.6f;
        for (float x = SX; x < SX + SW; x += 0.5f) {
            float c = x * 0.9f - 25 + shift;                // the band runs diagonally
            float y0 = Math.max(SY + 1.5f, SY + 30 + c - 24), y1 = Math.min(SY + SH - 1.5f, SY + 30 + c + 6);
            if (y1 > y0) ffill(g, x, y0, x + 0.5f, y1, 0x0BFFFFFF);
            float z0 = Math.max(SY + 1.5f, SY + 30 + c + 14), z1 = Math.min(SY + SH - 1.5f, SY + 30 + c + 18);
            if (z1 > z0) ffill(g, x, z0, x + 0.5f, z1, 0x08FFFFFF);
        }
        // the bezel catches light along its top edge
        rrect(g, -BW / 2f + 3, -BH / 2f + 0.6f, BW - 6, 0.6f, 0.3f, 0x30FFFFFF, 0x30FFFFFF);
    }

    // ------------------------------------------------------------------ screens
    private static void drawScreen(GuiGraphicsExtractor g, Identifier skin) {
        Phone.Page p = Phone.page;
        float tr = Phone.transition();          // 0 -> 1 over a quarter second after changing page
        boolean opening = tr < 1f && Phone.prevPage == Phone.Page.HOME && p != Phone.Page.HOME && p != Phone.Page.CAMERA
                && p != Phone.Page.LOCK && p != Phone.Page.PASSCODE;
        boolean closing = tr < 1f && p == Phone.Page.HOME && Phone.prevPage != Phone.Page.HOME && Phone.prevPage != Phone.Page.LOCK
                && Phone.prevPage != Phone.Page.PASSCODE;
        var pose = g.pose();
        if (opening) {
            // the app grows out of its icon, over the home screen
            drawHome(g);
            hits.clear();
            float e = 1f - (float) Math.pow(1f - tr, 3);
            float k = Mth.lerp(e, 0.18f, 1f);
            float ox = Phone.openX * (1f - e), oy = Phone.openY * (1f - e);
            pose.pushMatrix();
            pose.translate(ox, oy);
            pose.scale(k, k);
            pageContent(g, p, skin);
            pose.popMatrix();
            hits.clear();
        } else if (closing) {
            float e = 1f - (float) Math.pow(1f - tr, 3);
            float k = Mth.lerp(e, 1.12f, 1f);
            pose.pushMatrix();
            pose.translate(0, (SY + SH / 2f) * (1f - k));
            pose.scale(k, k);
            drawHome(g);
            pose.popMatrix();
            int a = (int) ((1f - e) * 160);
            rrect(g, SX, SY, SW, SH, SR, a << 24, a << 24);
        } else {
            pageContent(g, p, skin);
        }
        statusBar(g, !lightPage(p));
        if (Phone.toastTicks > 0) {
            int a = Math.min(255, Phone.toastTicks * 12);
            float slide = Math.min(1f, Phone.toastTicks / 6f);
            shadow(g, -34, SY + 13 + slide, 68, 11, 5.5f, 2f, a / 3);
            rrect(g, -34, SY + 13 + slide, 68, 11, 5.5f, alpha(0xF2333338, a / 255f), alpha(0xF2222226, a / 255f));
            text(g, Phone.toastText, 0, SY + 16 + slide, (a << 24) | 0xFFFFFF, 0.5f, true, 62);
        }
        island(g);
        if (p != Phone.Page.INCOMING && p != Phone.Page.LOCK && p != Phone.Page.PASSCODE && p != Phone.Page.RUNNER) {
            int col = lightPage(p) ? 0xDD000000 : 0xDDFFFFFF;
            rrect(g, -14, SY + 176.6f, 28, 1.8f, 0.9f, col, col);
            hit("home", -20, SY + 172, 40, 10);
        }
        // the screen edge is slightly darker, like real glass over a panel
        rrect(g, SX, SY, SW, 1.2f, 0.6f, 0x22000000, 0x00000000);
    }

    /** Pages with a white background get a dark status bar. */
    private static boolean lightPage(Phone.Page p) {
        return false;
    }

    private static void pageContent(GuiGraphicsExtractor g, Phone.Page p, Identifier skin) {
        switch (p) {
            case LOCK -> drawLock(g);
            case HOME -> drawHome(g);
            case CONTACTS -> drawContacts(g, skin);
            case CALLING -> drawCalling(g, skin);
            case INCALL -> drawInCall(g, skin);
            case INCOMING -> drawIncoming(g);
            case CAMERA -> drawCamera(g);
            case PHOTOS -> drawPhotos(g);
            case CLOCK -> drawClock(g);
            case WEATHER -> drawWeather(g);
            case MAPS -> drawMaps(g);
            case SETTINGS -> AppPages.settings(g);
            case MUSIC -> AppPages.music(g);
            case MESSAGES -> AppPages.messages(g);
            case THREAD -> AppPages.thread(g);
            case CHESS -> AppPages.chess(g);
            case CHESSPICK -> AppPages.chessPick(g);
            case PASSCODE -> AppPages.passcode(g);
            case SECURITY -> AppPages.security(g);
            case YOUTUBE -> YouTubeApp.draw(g);
            case RUNNER -> RunnerGame.draw(g, skin);
        }
    }

    /** The pill at the top. It stretches into a live activity while music plays or a call is going. */
    private static void island(GuiGraphicsExtractor g) {
        boolean music = Media.playing >= 0 && !Media.paused || Phone.song >= 0;
        boolean call = Phone.page == Phone.Page.INCALL || Phone.page == Phone.Page.CALLING;
        float target = (music || call) && Phone.page != Phone.Page.LOCK ? 1f : 0f;
        islandOpen += (target - islandOpen) * 0.18f;
        float w = 22 + 26 * islandOpen;
        rrect(g, -w / 2, SY + 2.6f, w, 6.6f, 3.3f, 0xFF000000, 0xFF000000);
        // front camera lens
        circle(g, w / 2 - 6.2f, SY + 4.3f, 3.2f, 0xFF0B0F1A);
        circle(g, w / 2 - 5.4f, SY + 5.0f, 1.0f, 0x664A6CFF);
        if (islandOpen > 0.6f) {
            float a = (islandOpen - 0.6f) / 0.4f;
            if (call) {
                circle(g, -w / 2 + 2.2f, SY + 4.2f, 3.4f, alpha(0xFF30D158, a));
                int s = Phone.callTicks / 20;
                text(g, String.format("%d:%02d", s / 60, s % 60), -w / 2 + 7, SY + 4.4f, alpha(0xFF30D158, a), 0.36f, false, 14);
            } else {
                rrect(g, -w / 2 + 1.6f, SY + 3.6f, 4.6f, 4.6f, 1.2f, alpha(0xFFFF6B8A, a), alpha(0xFFFA2D48, a));
                long tm = System.currentTimeMillis() / 90;
                for (int k = 0; k < 4; k++) {
                    float hgt = 1.2f + (float) Math.abs(Math.sin((tm + k * 3) * 0.7)) * 2.6f;
                    ffill(g, w / 2 - 14.5f + k * 1.2f, SY + 5.9f - hgt / 2, w / 2 - 13.9f + k * 1.2f, SY + 5.9f + hgt / 2, alpha(0xFFFF6B8A, a));
                }
            }
        }
    }

    private static float islandOpen;

    static void wallpaper(GuiGraphicsExtractor g) {
        if (Wallpaper.custom && Wallpaper.hasImage()) { Wallpaper.draw(g); return; }
        int[][] wp = {{0xFF1D2B6E, 0xFFC4487A}, {0xFF0F4C5C, 0xFF5FB49C}, {0xFF3B1F5E, 0xFFE8794A}, {0xFF101018, 0xFF3A3A55}};
        rrect(g, SX, SY, SW, SH, SR, wp[Phone.wallpaper % 4][0], wp[Phone.wallpaper % 4][1]);
        // soft glow
        for (int i = 0; i < 6; i++) {
            int a = 40 - i * 6;
            rrect(g, -30 + i * 4, 10 + i * 3, 60 - i * 8, 60 - i * 8, 28, (a << 24) | 0xFFB347, (a << 24) | 0xFFB347);
        }
    }

    private static void statusBar(GuiGraphicsExtractor g, boolean white) {
        int col = white ? 0xFFFFFFFF : 0xFF000000;
        int dim = white ? 0x55FFFFFF : 0x44000000;
        if (Phone.page != Phone.Page.LOCK)
            text(g, LocalDateTime.now().format(DateTimeFormatter.ofPattern("h:mm")), SX + 10, SY + 3.6f, col, 0.6f, false, 20);
        float rx = SX + SW - 7;
        // battery with level
        int lvl = Phone.battery();
        float bx = rx - 10.5f, by = SY + 3.8f;
        rrect(g, bx, by, 9.5f, 4.8f, 1.4f, dim, dim);
        ffill(g, bx + 9.8f, by + 1.5f, bx + 10.5f, by + 3.3f, dim);
        int fill = lvl <= 20 ? 0xFFFF453A : col;
        rrect(g, bx + 0.7f, by + 0.7f, 8.1f * lvl / 100f, 3.4f, 0.8f, fill, fill);
        // wi-fi
        float wx = bx - 5.5f, wy = SY + 8.3f;
        arc(g, wx, wy, 4.4f, 1.1f, col);
        arc(g, wx, wy, 2.8f, 1.1f, col);
        circle(g, wx - 0.75f, wy - 1.5f, 1.5f, col);
        // signal bars
        float sx0 = wx - 12.5f;
        for (int i = 0; i < 4; i++) {
            float hgt = 1.6f + i * 1.0f;
            rrect(g, sx0 + i * 1.6f, SY + 8.6f - hgt, 1.1f, hgt, 0.4f, col, col);
        }
    }

    private static void drawLock(GuiGraphicsExtractor g) {
        wallpaper(g);
        rrect(g, SX, SY, SW, SH * 0.45f, SR, 0x33000000, 0x00000000);      // keeps the clock readable
        hit("unlock", SX, SY + 60, SW, SH - 60);     // registered first so the buttons on top still work
        AppPages.lockIcon(g);
        LocalDateTime now = LocalDateTime.now();
        shadowText(g, now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")), 0, SY + 28, 0xEEFFFFFF, 0.6f, SW - 8);
        shadowText(g, now.format(DateTimeFormatter.ofPattern("h:mm")), 0, SY + 35, 0xFFFFFFFF, 3.1f, SW - 6);
        // widgets row: battery ring, weather, unread messages
        lockWidgets(g, SY + 66);
        if (Messages.unread > 0) {
            glass(g, SX + 5, SY + 96, SW - 10, 22, 7, 0x55303036);
            icon(g, "messages", SX + 13, SY + 107, 10);
            text(g, "Messages", SX + 21, SY + 100, 0xFFFFFFFF, 0.5f, false, 40);
            text(g, "now", SX + SW - 9, SY + 100, 0x99FFFFFF, 0.42f, false, 10);
            text(g, Messages.unread + (Messages.unread == 1 ? " new message" : " new messages"), SX + 21, SY + 108, 0xCCFFFFFF, 0.45f, false, SW - 30);
        }
        // flashlight + camera
        boolean torch = Phone.torch;
        circle(g, SX + 9, SY + 148, 17, torch ? 0xF2FFFFFF : 0x55303036);
        rrect(g, SX + 15.5f, SY + 152, 4, 3, 1, torch ? 0xFF000000 : 0xFFFFFFFF, torch ? 0xFF000000 : 0xFFFFFFFF);
        ffill(g, SX + 16.3f, SY + 155, SX + 18.7f, SY + 160.5f, torch ? 0xFF000000 : 0xFFFFFFFF);
        hit("torch", SX + 9, SY + 148, 17, 17);
        circle(g, SX + SW - 26, SY + 148, 17, 0x55303036);
        rrect(g, SX + SW - 22.3f, SY + 153.4f, 9.6f, 6.6f, 1.6f, 0xFFFFFFFF, 0xFFFFFFFF);
        circle(g, SX + SW - 19.5f, SY + 154.6f, 4.2f, 0xFF3A3A3C);
        hit("app:camera", SX + SW - 26, SY + 148, 17, 17);
        float pulse = 0.55f + 0.45f * (float) Math.sin(System.currentTimeMillis() / 400.0);
        text(g, Security.hasPasscode() ? "Tap to enter passcode" : "Tap to unlock", 0, SY + 168, alpha(0xFFFFFFFF, 0.4f + 0.4f * pulse), 0.48f, true, SW - 10);
        rrect(g, -17, SY + 176.4f, 34, 1.9f, 0.95f, 0xEEFFFFFF, 0xEEFFFFFF);
    }

    private static void lockWidgets(GuiGraphicsExtractor g, float y) {
        Minecraft mc = Minecraft.getInstance();
        float[] xs = {-27, -9, 9};
        for (float x : xs) glass(g, x - 7.5f + 9, y, 15, 15, 7.5f, 0x44303036);
        // battery ring (shown as a filling bar inside the circle)
        int lvl = Phone.battery();
        text(g, lvl + "", -18 + 0, y + 4.2f, 0xFFFFFFFF, 0.55f, true, 12);
        rrect(g, -22, y + 10.6f, 8 * lvl / 100f, 1.4f, 0.7f, lvl <= 20 ? 0xFFFF453A : 0xFF30D158, lvl <= 20 ? 0xFFFF453A : 0xFF30D158);
        // weather
        boolean rain = mc.level != null && mc.level.isRaining();
        if (rain) { rrect(g, -4.5f, y + 6, 9, 4, 2, 0xFFFFFFFF, 0xFFDDDDDD); circle(g, -2.6f, y + 3.5f, 5, 0xFFFFFFFF); }
        else circle(g, -3.5f, y + 4, 7, 0xFFFFD60A);
        // messages
        rrect(g, 12.5f, y + 4.5f, 9, 6, 3, 0xFFFFFFFF, 0xFFFFFFFF);
        text(g, String.valueOf(Math.min(99, Messages.unread)), 17, y + 5.6f, 0xFF000000, 0.36f, true, 8);
    }

    /** Text with a soft dark copy underneath so it stays readable on any wallpaper. */
    static void shadowText(GuiGraphicsExtractor g, String s, float x, float y, int color, float scale, float maxW) {
        text(g, s, x + scale * 0.35f, y + scale * 0.45f, 0x33000000, scale, true, maxW);
        text(g, s, x, y, color, scale, true, maxW);
    }

    static final String[] APP_NAMES = {"FaceTime", "Camera", "Photos", "Messages", "Maps", "Clock", "Weather", "Settings", "Chess", "YouTube", "Rail Rush"};
    static final String[] APP_IDS = {"facetime", "camera", "photos", "messages", "maps", "clock", "weather", "settings", "chess", "youtube", "runner"};

    private static void drawHome(GuiGraphicsExtractor g) {
        wallpaper(g);
        homeWidget(g, SY + 15);
        for (int i = 0; i < APP_NAMES.length; i++) {
            int col = i % 4, row = i / 4;
            float cx = SX + SW / 2f + (col - 1.5f) * 19.5f, cy = SY + 58 + row * 26;
            appIcon(g, APP_IDS[i], cx, cy, 15);
            if (APP_IDS[i].equals("messages") && Messages.unread > 0) {
                circle(g, cx + 4, cy - 10, 7.5f, 0xFFFF3B30);
                text(g, String.valueOf(Math.min(9, Messages.unread)), cx + 7.75f, cy - 8.2f, 0xFFFFFFFF, 0.48f, true, 7);
            }
            shadowText(g, APP_NAMES[i], cx, cy + 9.4f, 0xFFFFFFFF, 0.4f, 19);
            hit("app:" + APP_IDS[i], cx - 8, cy - 8, 16, 22);
        }
        // page dots
        circle(g, -3.4f, SY + 133, 2.2f, 0xFFFFFFFF);
        circle(g, 1.2f, SY + 133, 2.2f, 0x66FFFFFF);
        // frosted dock
        shadow(g, SX + 4, SY + 139, SW - 8, 27, 10, 2f, 60);
        glass(g, SX + 4, SY + 139, SW - 8, 27, 10, 0x50FFFFFF);
        String[] dock = {"phone", "safari", "mail", "music"};
        for (int i = 0; i < 4; i++) {
            float cx = SX + SW / 2f + (i - 1.5f) * 19.5f;
            appIcon(g, dock[i], cx, SY + 152.5f, 15);
            hit("app:" + dock[i], cx - 8, SY + 144, 16, 16);
        }
    }

    /** Big glass widget at the top of the home screen: date, time, in-game weather. */
    private static void homeWidget(GuiGraphicsExtractor g, float y) {
        Minecraft mc = Minecraft.getInstance();
        shadow(g, SX + 5, y, SW - 10, 29, 9, 2f, 70);
        glass(g, SX + 5, y, SW - 10, 29, 9, 0x40FFFFFF);
        LocalDateTime now = LocalDateTime.now();
        text(g, now.format(DateTimeFormatter.ofPattern("EEEE")).toUpperCase(java.util.Locale.ROOT), SX + 10, y + 4, 0xFFFF453A, 0.4f, false, 34);
        text(g, String.valueOf(now.getDayOfMonth()), SX + 10, y + 9, 0xFFFFFFFF, 1.5f, false, 30);
        text(g, now.format(DateTimeFormatter.ofPattern("MMMM")), SX + 10, y + 22, 0xCCFFFFFF, 0.4f, false, 30);
        // divider
        ffill(g, SX + 40, y + 5, SX + 40.4f, y + 24, 0x33FFFFFF);
        boolean thunder = mc.level != null && mc.level.isThundering();
        boolean rain = mc.level != null && mc.level.isRaining();
        String biome = "Overworld";
        if (mc.level != null) {                        // "ResourceKey[minecraft:dimension / minecraft:overworld]"
            String k = String.valueOf(mc.level.dimension());
            biome = k.substring(k.lastIndexOf(':') + 1).replace("]", "").trim();
        }
        biome = biome.isEmpty() ? "World" : Character.toUpperCase(biome.charAt(0)) + biome.substring(1).replace('_', ' ');
        text(g, biome, SX + 44, y + 4, 0xFFFFFFFF, 0.42f, false, SW - 54);
        if (rain || thunder) {
            rrect(g, SX + 44, y + 13, 11, 5, 2.5f, 0xFFFFFFFF, 0xFFD8D8DE);
            circle(g, SX + 46.5f, y + 10, 6, 0xFFFFFFFF);
            if (thunder) ffill(g, SX + 50, y + 18, SX + 51, y + 22, 0xFFFFD60A);
        } else {
            circle(g, SX + 45, y + 10, 9, 0xFFFFD60A);
        }
        text(g, thunder ? "Storm" : rain ? "Rain" : "Clear", SX + 58, y + 12, 0xFFFFFFFF, 0.55f, false, SW - 66);
        String xyz = mc.player == null ? "" : (int) Math.floor(mc.player.getX()) + ", " + (int) Math.floor(mc.player.getZ());
        text(g, xyz, SX + 44, y + 22, 0xAAFFFFFF, 0.38f, false, SW - 54);
    }

    private static void drawContacts(GuiGraphicsExtractor g, Identifier mySkin) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        text(g, "FaceTime", SX + 8, SY + 20, 0xFFFFFFFF, 1.15f, false, SW - 16);
        text(g, "Friend needs this mod too", SX + 8, SY + 31, 0xFF8E8E93, 0.45f, false, SW - 16);
        float y = AppPages.searchBar(g, SY + 40);
        List<PlayerInfo> all = Phone.contacts();
        contactList = new ArrayList<>();
        for (PlayerInfo pi : all) if (AppPages.matches(pi.getProfile().name())) contactList.add(pi);
        String direct = AppPages.directName(all);
        boolean demo = all.isEmpty() && Phone.search.length() == 0;
        int rows = demo ? 1 : contactList.size() + (direct != null ? 1 : 0);
        if (rows == 0) text(g, "No one matches", 0, SY + 80, 0xFF8E8E93, 0.6f, true, SW - 10);
        int off = Mth.clamp(Phone.scroll, 0, Math.max(0, rows - 4));
        Phone.scroll = off;
        for (int d = 0; d < Math.min(rows - off, 4); d++) {
            int i = d + off;
            float ry = y + d * 23;
            boolean isDirect = !demo && i >= contactList.size();
            rrect(g, SX + 5, ry, SW - 10, 21, 6, isDirect ? 0xFF14263F : 0xFF1C1C1E, isDirect ? 0xFF14263F : 0xFF1C1C1E);
            Identifier sk = mySkin;
            String name = demo ? "Steve (demo)" : direct;
            if (!demo && !isDirect) {
                sk = contactList.get(i).getSkin().body().texturePath();
                name = contactList.get(i).getProfile().name();
            }
            if (isDirect) AppPages.avatarAt(g, name, SX + 9, ry + 3, 15);
            else if (sk != null) head(g, sk, SX + 9, ry + 3, 15);
            text(g, isDirect ? "Call " + name : name, SX + 28, ry + 4, isDirect ? 0xFF64B5FF : 0xFFFFFFFF, 0.65f, false, SW - 28 - 24);
            text(g, "FaceTime Video", SX + 28, ry + 12, 0xFF8E8E93, 0.45f, false, SW - 28 - 24);
            circle(g, SX + SW - 24, ry + 4, 13, 0xFF30D158);
            camGlyph(g, SX + SW - 17.5f, ry + 10.5f);
            hit(isDirect ? "calldirect" : "call:" + i, SX + 5, ry, SW - 10, 21);
        }
    }

    private static void drawCalling(GuiGraphicsExtractor g, Identifier mySkin) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF2C2C2E, 0xFF000000);
        Identifier sk = skinFor(Phone.callUuid, mySkin);
        if (sk != null) head(g, sk, -20, SY + 50, 40);
        text(g, Phone.callName, 0, SY + 98, 0xFFFFFFFF, 1.0f, true, SW - 10);
        String dots = ".".repeat(1 + (Phone.pageTicks / 10) % 3);
        text(g, "FaceTime Video " + dots, 0, SY + 110, 0xAAFFFFFF, 0.55f, true, SW - 10);
        endButton(g, 0, SY + 150);
    }

    private static void drawInCall(GuiGraphicsExtractor g, Identifier mySkin) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF3A4A5E, 0xFF10161F);
        boolean live = Phone.callOnline && FaceLink.hasRemote;
        if (live) {
            // the friend's camera, cropped to fit the portrait screen
            int rh = FaceLink.remoteH, rw = Math.min(FaceLink.remoteW, (int) (rh * SW / 104f));
            g.blit(RenderPipelines.GUI_TEXTURED, FaceLink.REMOTE, SX, SY + 34, (FaceLink.remoteW - rw) / 2f, 0f, SW, 104,
                    rw, rh, FaceLink.remoteW, FaceLink.remoteH);
        } else {
            Identifier sk = skinFor(Phone.callUuid, mySkin);
            if (sk != null) head(g, sk, -30, SY + 48, 60);
        }
        int s = Phone.callTicks / 20;
        text(g, Phone.callName, 0, SY + 16, 0xFFFFFFFF, 0.8f, true, SW - 40);
        String sub = String.format("%d:%02d", s / 60, s % 60);
        if (Phone.callOnline && !FaceLink.status.isEmpty() && !live) sub += "  " + FaceLink.status;
        text(g, sub, 0, SY + 25, 0xCCFFFFFF, 0.55f, true, SW - 20);
        // self view
        rrect(g, SX + SW - 30, SY + 40, 26, 36, 5, 0xFF1C1C1E, 0xFF2C2C2E);
        if (FaceLink.hasSelf && FaceLink.camOn && Phone.callOnline) {
            int rh = FaceLink.selfH, rw = Math.min(FaceLink.selfW, (int) (rh * 26 / 36f));
            g.blit(RenderPipelines.GUI_TEXTURED, FaceLink.SELF, SX + SW - 30, SY + 40, (FaceLink.selfW - rw) / 2f, 0f, 26, 36,
                    rw, rh, FaceLink.selfW, FaceLink.selfH);
        } else if (mySkin != null) head(g, mySkin, SX + SW - 26, SY + 48, 18);
        // controls
        rrect(g, SX + 6, SY + 138, SW - 12, 30, 10, 0x77000000, 0x77000000);
        circle(g, SX + 13, SY + 146, 14, FaceLink.camOn ? 0x55FFFFFF : 0xFFFFFFFF);
        text(g, "cam", SX + 20, SY + 150, FaceLink.camOn ? 0xFFFFFFFF : 0xFF000000, 0.42f, true, 13);
        hit("camtoggle", SX + 13, SY + 146, 14, 14);
        circle(g, SX + 34, SY + 146, 14, Phone.muted ? 0xFFFFFFFF : 0x55FFFFFF);
        text(g, "mute", SX + 41, SY + 150, Phone.muted ? 0xFF000000 : 0xFFFFFFFF, 0.42f, true, 13);
        hit("mute", SX + 34, SY + 146, 14, 14);
        circle(g, SX + 55, SY + 146, 14, 0xFFFF3B30);
        text(g, "end", SX + 62, SY + 150, 0xFFFFFFFF, 0.42f, true, 13);
        hit("end", SX + 55, SY + 146, 14, 14);
    }

    private static void drawIncoming(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF3A3A3C, 0xFF000000);
        text(g, Phone.callName, 0, SY + 45, 0xFFFFFFFF, 1.1f, true, SW - 10);
        text(g, "FaceTime Video…", 0, SY + 58, 0xAAFFFFFF, 0.6f, true, SW - 10);
        circle(g, -30, SY + 140, 22, 0xFFFF3B30);
        text(g, "Decline", -19, SY + 164, 0xFFFFFFFF, 0.45f, true, 30);
        hit("decline", -30, SY + 140, 22, 22);
        circle(g, 8, SY + 140, 22, 0xFF30D158);
        text(g, "Accept", 19, SY + 164, 0xFFFFFFFF, 0.45f, true, 30);
        camGlyph(g, 14, SY + 148);
        hit("accept", 8, SY + 140, 22, 22);
    }

    private static void drawCamera(GuiGraphicsExtractor g) {
        // the viewfinder is left transparent so the real world shows through; only the bars are drawn
        g.fill(SX, SY + 12, SX + SW, SY + 22, 0xFF000000);
        rrect(g, SX, SY, SW, 22, SR, 0xFF000000, 0xFF000000);
        g.fill(SX, SY + 128, SX + SW, SY + SH - SR, 0xFF000000);
        rrect(g, SX, SY + 128, SW, SH - 128, SR, 0xFF000000, 0xFF000000);
        text(g, "PHOTO", 0, SY + 132, 0xFFFFD60A, 0.45f, true, 30);
        // shutter
        circle(g, -12, SY + 142, 24, 0xFFFFFFFF);
        circle(g, -10.5f, SY + 143.5f, 21, 0xFF000000);
        circle(g, -9.5f, SY + 144.5f, 19, 0xFFFFFFFF);
        hit("shutter", -12, SY + 142, 24, 24);
        // last photo thumb
        float tx = SX + 8, ty = SY + 146;
        if (!Phone.photos.isEmpty()) cropSquare(g, Phone.photos.get(Phone.photos.size() - 1), tx, ty, 16);
        else rrect(g, tx, ty, 16, 16, 4, 0xFF3A3A3C, 0xFF3A3A3C);
        hit("thumb", tx, ty, 16, 16);
        circle(g, SX + SW - 24, SY + 146, 16, 0xFF2C2C2E);
        text(g, "flip", SX + SW - 16, SY + 152, 0xFFFFFFFF, 0.42f, true, 14);
        hit("flip", SX + SW - 24, SY + 146, 16, 16);
        // flash
        if (Phone.flash > 0) g.fill(SX, SY + 22, SX + SW, SY + 128, ((int) (Phone.flash * 235) << 24) | 0xFFFFFF);
    }

    private static void drawPhotos(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        if (Phone.viewing >= 0 && Phone.viewing < Phone.photos.size()) {
            Photo ph = Phone.photos.get(Phone.viewing);
            float h = SW * ph.height() / (float) ph.width();
            g.blit(RenderPipelines.GUI_TEXTURED, ph.texture(), SX, (int) (-h / 2), 0f, 0f, SW, (int) h, ph.width(), ph.height(), ph.width(), ph.height());
            text(g, "‹ Photos", SX + 8, SY + 18, 0xFF0A84FF, 0.65f, false, 30);
            hit("back", SX, SY + 12, 40, 14);
            rrect(g, SX + SW - 38, SY + 14, 33, 11, 5, 0xFF2C2C2E, 0xFF2C2C2E);
            text(g, "Wallpaper", SX + SW - 21.5f, SY + 17, 0xFFFFFFFF, 0.5f, true, 30);
            hit("setwp", SX + SW - 38, SY + 14, 33, 11);
            boolean armed = Phone.delPhotoArm == Phone.viewing;
            circle(g, -9, SY + 150, 18, armed ? 0xFFFF453A : 0xFF2C2C2E);
            AppPages.trash(g, -3, SY + 154, 0xFFFFFFFF);
            hit("photodel", -9, SY + 150, 18, 18);
            rrect(g, SX + 4, SY + 153, 26, 12, 6, 0xFF0A84FF, 0xFF0A6FDB);
            text(g, "Send", SX + 17, SY + 156, 0xFFFFFFFF, 0.5f, true, 24);
            hit("photosend", SX + 4, SY + 153, 26, 12);
            return;
        }
        text(g, "Recents", SX + 8, SY + 20, 0xFFFFFFFF, 1.0f, false, SW - 16);
        text(g, Phone.photos.size() + " Photos", SX + 8, SY + 31, 0xFF8E8E93, 0.5f, false, SW - 16);
        if (Phone.photos.isEmpty()) {
            text(g, "No Photos", 0, -5, 0xFF8E8E93, 0.9f, true, SW - 10);
            text(g, "Take some in Camera", 0, 6, 0xFF636366, 0.5f, true, SW - 10);
        }
        int n = Phone.photos.size(), totalRows = (n + 2) / 3;
        int off = Mth.clamp(Phone.scroll, 0, Math.max(0, totalRows - 4));
        Phone.scroll = off;
        for (int k = 0; k < 12; k++) {
            int i = off * 3 + k;
            if (i >= n) break;
            float x = SX + 1 + (k % 3) * 27, y = SY + 42 + (k / 3) * 27;
            cropSquare(g, Phone.photos.get(n - 1 - i), x, y, 26);
            hit("photo:" + (n - 1 - i), x, y, 26, 26);
        }
    }

    private static void line(GuiGraphicsExtractor g, float x0, float y0, float x1, float y1, int color) {
        float len = (float) Math.hypot(x1 - x0, y1 - y0);
        for (float t = 0; t <= len; t += 0.5f) {
            float x = x0 + (x1 - x0) * t / len, y = y0 + (y1 - y0) * t / len;
            g.fill((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(x) + 1, (int) Math.floor(y) + 1, color);
        }
    }

    private static void drawClock(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        LocalDateTime now = LocalDateTime.now();
        text(g, "Clock", SX + 8, SY + 20, 0xFFFFFFFF, 1.0f, false, SW - 16);
        float cx = 0, cy = SY + 78;
        circle(g, cx - 32, cy - 32, 64, 0xFF3A3A3C);
        circle(g, cx - 30, cy - 30, 60, 0xFF1C1C1E);
        for (int i = 0; i < 12; i++) {
            double a = i * Math.PI / 6;
            line(g, cx + (float) Math.sin(a) * 26, cy - (float) Math.cos(a) * 26, cx + (float) Math.sin(a) * 29, cy - (float) Math.cos(a) * 29, 0xFFFFFFFF);
        }
        double h = (now.getHour() % 12 + now.getMinute() / 60.0) * Math.PI / 6;
        double m = (now.getMinute() + now.getSecond() / 60.0) * Math.PI / 30;
        double s = now.getSecond() * Math.PI / 30;
        line(g, cx, cy, cx + (float) Math.sin(h) * 14, cy - (float) Math.cos(h) * 14, 0xFFFFFFFF);
        line(g, cx, cy, cx + (float) Math.sin(m) * 22, cy - (float) Math.cos(m) * 22, 0xFFFFFFFF);
        line(g, cx, cy, cx + (float) Math.sin(s) * 25, cy - (float) Math.cos(s) * 25, 0xFFFF9F0A);
        circle(g, cx - 1.5f, cy - 1.5f, 3, 0xFFFF9F0A);
        text(g, now.format(DateTimeFormatter.ofPattern("h:mm:ss a")), 0, SY + 124, 0xFFFFFFFF, 1.0f, true, SW - 10);
        text(g, now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d")), 0, SY + 137, 0xFF8E8E93, 0.55f, true, SW - 10);
    }

    private static void drawWeather(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        boolean thunder = mc.level != null && mc.level.isThundering();
        boolean rain = mc.level != null && mc.level.isRaining();
        int top = thunder ? 0xFF2B2F3A : rain ? 0xFF4A5A70 : 0xFF3F8FEA;
        int bot = thunder ? 0xFF14161C : rain ? 0xFF2C3846 : 0xFF86C5FA;
        rrect(g, SX, SY, SW, SH, SR, top, bot);
        text(g, "In-game weather", 0, SY + 20, 0xCCFFFFFF, 0.6f, true, SW - 10);
        String cond = thunder ? "Thunderstorm" : rain ? "Rain" : "Clear";
        // glyph
        if (!rain && !thunder) { circle(g, -14, SY + 44, 28, 0xFFFFD60A); }
        else {
            rrect(g, -22, SY + 52, 44, 18, 9, 0xFFE5E5EA, 0xFFB8BCC4);
            circle(g, -12, SY + 42, 22, 0xFFE5E5EA);
            for (int i = 0; i < 5; i++) g.fill(-16 + i * 8, SY + 74 + (Phone.pageTicks * 2 + i * 5) % 14, -15 + i * 8, SY + 78 + (Phone.pageTicks * 2 + i * 5) % 14, 0xFF9AD0FF);
            if (thunder) { g.fill(-2, SY + 72, 2, SY + 84, 0xFFFFD60A); g.fill(-5, SY + 82, 1, SY + 86, 0xFFFFD60A); }
        }
        text(g, cond, 0, SY + 100, 0xFFFFFFFF, 1.2f, true, SW - 10);
        text(g, "Updates live from the world", 0, SY + 116, 0xAAFFFFFF, 0.5f, true, SW - 10);
    }

    private static void drawMaps(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        rrect(g, SX, SY, SW, SH, SR, 0xFF1F3B2B, 0xFF0E1A13);
        text(g, "Maps", SX + 8, SY + 20, 0xFFFFFFFF, 1.0f, false, SW - 16);
        float cx = 0, cy = SY + 72;
        circle(g, cx - 30, cy - 30, 60, 0xFF2F5B43);
        circle(g, cx - 28, cy - 28, 56, 0xFF173325);
        double yaw = mc.player != null ? Math.toRadians(mc.player.getYRot()) : 0;
        String[] dir = {"N", "E", "S", "W"};
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2 - yaw + Math.PI;
            text(g, dir[i], cx + (float) Math.sin(a) * 22, cy - (float) Math.cos(a) * 22 - 3, i == 0 ? 0xFFFF453A : 0xFFFFFFFF, 0.7f, true, 8);
        }
        line(g, cx, cy + 8, cx, cy - 12, 0xFFFFFFFF);
        line(g, cx, cy - 12, cx - 4, cy - 6, 0xFFFFFFFF);
        line(g, cx, cy - 12, cx + 4, cy - 6, 0xFFFFFFFF);
        if (mc.player != null) {
            text(g, String.format("X  %d", (int) Math.floor(mc.player.getX())), SX + 12, SY + 118, 0xFFFFFFFF, 0.8f, false, SW - 20);
            text(g, String.format("Y  %d", (int) Math.floor(mc.player.getY())), SX + 12, SY + 130, 0xFFFFFFFF, 0.8f, false, SW - 20);
            text(g, String.format("Z  %d", (int) Math.floor(mc.player.getZ())), SX + 12, SY + 142, 0xFFFFFFFF, 0.8f, false, SW - 20);
        }
    }

    // ------------------------------------------------------------------ input
    /** Called by the touch screen with phone-space coordinates. */
    public static void tap(float lx, float ly) {
        if (Phone.screenLevel < 0.5f) return;     // screen is off
        if (!tapHits(lx, ly)) Sfx.play("tap", 0.8f, 0.4f);
    }

    /** Runs the button under the tap, if there is one. */
    static boolean tapHits(float lx, float ly) {
        if (Phone.screenLevel < 0.5f) return true;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (lx >= h.x && lx <= h.x + h.w && ly >= h.y && ly <= h.y + h.h) { onHit(h.id); return true; }
        }
        return false;
    }

    private static void onHit(String id) {
        if (id.startsWith("app:")) appOrigin(id.substring(4));
        if (RunnerGame.onHit(id)) return;
        if (AppPages.onHit(id)) return;
        if (id.equals("torch")) { Phone.torch = !Phone.torch; Sfx.play("tap"); return; }
        if (id.equals("unlock")) { Security.tryUnlock(); return; }
        if (id.equals("home")) { if (Phone.page == Phone.Page.CALLING || Phone.page == Phone.Page.INCALL) Phone.endCall(); else if (!Phone.unlocked && Security.hasPasscode()) { Phone.go(Phone.Page.LOCK); Sfx.play("swipe"); } else { Phone.go(Phone.Page.HOME); Sfx.play("close"); } return; }
        Sfx.play("tap");
        switch (id) {
            case "app:facetime" -> Phone.go(Phone.Page.CONTACTS);
            case "app:camera" -> { if (!Security.hasPasscode()) Phone.unlocked = true; Phone.go(Phone.Page.CAMERA); }
            case "app:photos" -> Phone.go(Phone.Page.PHOTOS);
            case "app:clock" -> Phone.go(Phone.Page.CLOCK);
            case "app:weather" -> Phone.go(Phone.Page.WEATHER);
            case "app:maps" -> Phone.go(Phone.Page.MAPS);
            case "app:settings" -> Phone.go(Phone.Page.SETTINGS);
            case "app:music" -> Phone.go(Phone.Page.MUSIC);
            case "app:phone" -> Phone.go(Phone.Page.CONTACTS);
            case "app:messages" -> { Sfx.play("error", 1.2f, 0.4f); Phone.toast("Messages isn't available yet"); }
            case "app:safari" -> { Sfx.play("error", 1.2f, 0.4f); Phone.toast("Safari isn't available yet"); }
            case "app:mail" -> { Sfx.play("error", 1.2f, 0.4f); Phone.toast("Mail isn't available yet"); }
            case "snd" -> { Phone.soundsOn = !Phone.soundsOn; if (Phone.soundsOn) Sfx.play("tap"); }
            case "stop" -> Phone.stopSong();
            case "shutter" -> Phone.shutter();
            case "thumb" -> { if (Phone.unlocked || !Security.hasPasscode()) Phone.go(Phone.Page.PHOTOS); else Phone.toast("Unlock to view photos"); }
            case "back" -> Phone.viewing = -1;
            case "end" -> Phone.endCall();
            case "decline" -> { Sfx.play("hangup"); Phone.go(Phone.unlocked ? Phone.Page.HOME : Phone.Page.LOCK); }
            case "accept" -> Phone.acceptCall();
            case "mute" -> Phone.muted = !Phone.muted;
            case "flip" -> Sfx.play("swipe");
            case "camtoggle" -> { FaceLink.camOn = !FaceLink.camOn; Sfx.play("tap"); }
            default -> {
                if (id.startsWith("call:")) {
                    int i = Integer.parseInt(id.substring(5));
                    if (contactList.isEmpty()) Phone.startCall("Steve (demo)", null);
                    else if (i < contactList.size()) Phone.startCall(contactList.get(i).getProfile().name(), contactList.get(i).getProfile().id());
                } else if (id.startsWith("photo:")) {
                    Phone.viewing = Integer.parseInt(id.substring(6));
                } else if (id.startsWith("wp:")) {
                    Phone.wallpaper = Integer.parseInt(id.substring(3));
                } else if (id.startsWith("song:")) {
                    int i = Integer.parseInt(id.substring(5));
                    if (Phone.song == i) Phone.stopSong(); else Phone.play(i);
                } else if (id.startsWith("app:")) {
                    Sfx.play("error", 1.2f, 0.4f);
                }
            }
        }
    }

    /** Remembers where the tapped icon is, so the app can grow out of it. */
    private static void appOrigin(String app) {
        for (int i = 0; i < APP_IDS.length; i++) if (APP_IDS[i].equals(app)) {
            Phone.openX = SX + SW / 2f + (i % 4 - 1.5f) * 19.5f;
            Phone.openY = SY + 58 + (i / 4) * 26;
            return;
        }
        String[] dock = {"phone", "safari", "mail", "music"};
        for (int i = 0; i < 4; i++) if (dock[i].equals(app)) { Phone.openX = SX + SW / 2f + (i - 1.5f) * 19.5f; Phone.openY = SY + 152; return; }
        Phone.openX = 0; Phone.openY = 0;
    }

    // ------------------------------------------------------------------ drawing helpers
    private static Identifier skinFor(java.util.UUID id, Identifier fallback) {
        if (id != null && Minecraft.getInstance().getConnection() != null) {
            PlayerInfo pi = Minecraft.getInstance().getConnection().getPlayerInfo(id);
            if (pi != null) return pi.getSkin().body().texturePath();
        }
        return fallback;
    }

    private static void head(GuiGraphicsExtractor g, Identifier skin, float x, float y, int size) {
        g.blit(RenderPipelines.GUI_TEXTURED, skin, (int) x, (int) y, 8f, 8f, size, size, 8, 8, 64, 64);
        g.blit(RenderPipelines.GUI_TEXTURED, skin, (int) x, (int) y, 40f, 8f, size, size, 8, 8, 64, 64);
    }

    private static void cropSquare(GuiGraphicsExtractor g, Photo p, float x, float y, int size) {
        int s = Math.min(p.width(), p.height());
        g.blit(RenderPipelines.GUI_TEXTURED, p.texture(), (int) x, (int) y,
                (float) ((p.width() - s) / 2), (float) ((p.height() - s) / 2), size, size, s, s, p.width(), p.height());
    }

    static void hit(String id, float x, float y, float w, float h) { hits.add(new Hit(id, x, y, w, h)); }

    static void circle(GuiGraphicsExtractor g, float x, float y, float d, int color) {
        rrect(g, x, y, d, d, d / 2f, color, color);
    }

    private static void endButton(GuiGraphicsExtractor g, float cx, float y) {
        circle(g, cx - 12, y, 24, 0xFFFF3B30);
        g.fill((int) cx - 5, (int) y + 11, (int) cx + 5, (int) y + 13, 0xFFFFFFFF);
        hit("end", cx - 12, y, 24, 24);
    }

    private static void camGlyph(GuiGraphicsExtractor g, float x, float y) {
        rrect(g, x, y, 6, 4.5f, 1, 0xFFFFFFFF, 0xFFFFFFFF);
        g.fill((int) x + 6, (int) y + 1, (int) x + 8, (int) y + 3, 0xFFFFFFFF);
    }

    /** An app icon with a soft shadow under it and a glossy top light. */
    static void appIcon(GuiGraphicsExtractor g, String id, float cx, float cy, int s) {
        float x = cx - s / 2f, y = cy - s / 2f;
        rrect(g, x - 0.3f, y + 0.9f, s + 0.6f, s + 0.6f, s * 0.27f, 0x38000000, 0x50000000);
        icon(g, id, cx, cy, s);
        rrect(g, x + 0.3f, y + 0.3f, s - 0.6f, s * 0.5f, s * 0.24f, 0x2CFFFFFF, 0x00FFFFFF);
    }

    static void icon(GuiGraphicsExtractor g, String id, float cx, float cy, int s) {
        float x = cx - s / 2f, y = cy - s / 2f;
        switch (id) {
            case "facetime" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF5BE17B, 0xFF1FA84A); camGlyph(g, cx - 4, cy - 2); }
            case "camera" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF8E8E93, 0xFF3A3A3C); rrect(g, x + 2, y + 4, 12, 8, 2, 0xFFEFEFF4, 0xFFC7C7CC); circle(g, cx - 2.5f, cy - 2f, 5, 0xFF2C2C2E); }
            case "photos" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFFFFFFFF, 0xFFE5E5EA);
                circle(g, x + 5, y + 2, 6, 0xAAFF9F0A); circle(g, x + 5, y + 8, 6, 0xAAFF375F); circle(g, x + 2, y + 5, 6, 0xAA30D158); circle(g, x + 8, y + 5, 6, 0xAA0A84FF); }
            case "messages" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF5BE17B, 0xFF1FA84A); rrect(g, x + 2.5f, y + 3.5f, 11, 7.5f, 3.5f, 0xFFFFFFFF, 0xFFFFFFFF); }
            case "maps" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF8EE3A0, 0xFF4FB3E8); circle(g, cx - 2, cy - 4, 4, 0xFFFF3B30); g.fill((int) cx - 1, (int) cy - 1, (int) cx, (int) cy + 3, 0xFFFF3B30); }
            case "clock" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF000000, 0xFF000000); circle(g, x + 1.5f, y + 1.5f, 13, 0xFFFFFFFF);
                g.fill((int) cx, (int) cy - 4, (int) cx + 1, (int) cy + 1, 0xFF000000); g.fill((int) cx, (int) cy, (int) cx + 4, (int) cy + 1, 0xFFFF3B30); }
            case "weather" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF4FA3F7, 0xFF1D6FD6); circle(g, cx - 4, cy - 5, 8, 0xFFFFD60A); rrect(g, x + 3, y + 9, 10, 4, 2, 0xEEFFFFFF, 0xEEFFFFFF); }
            case "settings" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF9A9AA0, 0xFF5A5A60); circle(g, cx - 5, cy - 5, 10, 0xFF3A3A3C); circle(g, cx - 2.5f, cy - 2.5f, 5, 0xFF9A9AA0); }
            case "phone" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF5BE17B, 0xFF1FA84A); rrect(g, cx - 3, cy - 4, 6, 8, 3, 0xFFFFFFFF, 0xFFFFFFFF); }
            case "safari" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF6CB8FF, 0xFF0A6EE8); circle(g, cx - 5.5f, cy - 5.5f, 11, 0xFFFFFFFF); g.fill((int) cx - 1, (int) cy - 3, (int) cx + 1, (int) cy + 3, 0xFFFF3B30); }
            case "mail" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFF5AC8FA, 0xFF0A74F0); rrect(g, x + 2.5f, y + 4, 11, 8, 1, 0xFFFFFFFF, 0xFFFFFFFF); g.fill((int) x + 3, (int) y + 5, (int) x + 13, (int) y + 6, 0xFF8E8E93); }
            case "chess" -> AppPages.chessIcon(g, cx, cy);
            case "runner" -> RunnerGame.icon(g, x, y, s);
            case "youtube" -> {
                rrect(g, x, y, s, s, s * 0.25f, 0xFFFF5A5A, 0xFFC40000);
                rrect(g, cx - 6.5f, cy - 4.5f, 13, 9, 3, 0xFFFFFFFF, 0xFFFFFFFF);
                int[] hh = {7, 5, 3, 1};
                for (int k = 0; k < 4; k++) g.fill((int) cx - 2 + k, (int) cy - hh[k] / 2 - 0, (int) cx - 1 + k, (int) cy + hh[k] / 2 + 1, 0xFFE00000);
            }
            case "music" -> { rrect(g, x, y, s, s, s * 0.25f, 0xFFFF6B8A, 0xFFFA2D48); circle(g, cx - 4, cy + 1, 4, 0xFFFFFFFF); g.fill((int) cx - 1, (int) cy - 5, (int) cx + 1, (int) cy + 2, 0xFFFFFFFF); g.fill((int) cx - 1, (int) cy - 5, (int) cx + 4, (int) cy - 3, 0xFFFFFFFF); }
            default -> rrect(g, x, y, s, s, s * 0.25f, 0xFF888888, 0xFF444444);
        }
    }

    /**
     * Text that can never leave its box: it is scaled by {@code scale}, and if it is still wider than
     * {@code maxW} (phone units) it is cut and ends with an ellipsis.
     */
    static void text(GuiGraphicsExtractor g, String s, float x, float y, int color, float scale, boolean centered, float maxW) {
        Font font = Minecraft.getInstance().font;
        String out = s;
        while (out.length() > 1 && font.width(out) * scale > maxW) out = out.substring(0, out.length() - 1);
        if (out.length() < s.length() && out.length() > 1) out = out.substring(0, out.length() - 1) + "…";
        float w = font.width(out) * scale;
        float dx = centered ? x - w / 2f : x;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(dx, y);
        pose.scale(scale, scale);
        g.text(font, out, 0, 0, color, false);
        pose.popMatrix();
    }

    /** Sub-steps per phone unit: curves and gradients are drawn this much finer than the layout grid. */
    static final int Q = 3;

    /**
     * Rounded rectangle with a vertical gradient. Drawn at {@link #Q}x resolution with soft
     * (anti-aliased) edges on the curves, so corners look smooth instead of stair-stepped.
     */
    static void rrect(GuiGraphicsExtractor g, float fx, float fy, float fw, float fh, float fr, int top, int bot) {
        if (fw <= 0 || fh <= 0) return;
        var pose = g.pose();
        pose.pushMatrix();
        pose.scale(1f / Q, 1f / Q);
        float x = fx * Q, y = fy * Q, w = fw * Q, h = fh * Q;
        float r = Math.min(fr * Q, Math.min(w, h) / 2f);
        int y0 = Math.round(y), y1 = Math.round(y + h);
        int hx0 = holeX0 * Q, hx1 = holeX1 * Q, hy0 = holeY0 * Q, hy1 = holeY1 * Q;
        int rows = Math.max(1, y1 - y0);
        int i = 0;
        while (i < rows) {
            int ya = y0 + i;
            float cyRow = ya + 0.5f - y;                         // row centre, relative to the top
            float dy = cyRow < r ? r - cyRow : (cyRow > h - r ? cyRow - (h - r) : 0f);
            int c = lerpColor(top, bot, rows <= 1 ? 0 : i / (float) (rows - 1));
            if (dy <= 0f) {
                // straight middle part: one fill covers several rows when the colour doesn't change much
                // never let a multi-row fill run into the bottom curve
                int lastMid = (int) Math.floor(y + h - r - 0.5f) - y0;
                int span = 1;
                if (!holeOn) span = Math.max(1, Math.min(Math.min(rows - i, lastMid - i + 1), top == bot ? rows : Q));
                fillSpan(g, x, x + w, ya, ya + span, c, hx0, hx1, hy0, hy1);
                i += span;
                continue;
            }
            float inset = r - (float) Math.sqrt(Math.max(0f, r * r - dy * dy));
            float xl = x + inset, xr = x + w - inset;
            int il = (int) Math.ceil(xl), ir = (int) Math.floor(xr);
            fillSpan(g, il, ir, ya, ya + 1, c, hx0, hx1, hy0, hy1);
            // soft edge pixels
            float al = il - xl, ar = xr - ir;
            if (al > 0.02f && !(holeOn && ya >= hy0 && ya < hy1 && il - 1 >= hx0 && il <= hx1)) g.fill(il - 1, ya, il, ya + 1, alpha(c, al));
            if (ar > 0.02f && !(holeOn && ya >= hy0 && ya < hy1 && ir >= hx0 && ir + 1 <= hx1)) g.fill(ir, ya, ir + 1, ya + 1, alpha(c, ar));
            i++;
        }
        pose.popMatrix();
    }

    private static void fillSpan(GuiGraphicsExtractor g, float xa, float xb, int ya, int yb, int c, int hx0, int hx1, int hy0, int hy1) {
        int a = Math.round(xa), b = Math.round(xb);
        if (b <= a) return;
        if (holeOn && ya < hy1 && yb > hy0) {
            if (hx0 > a) g.fill(a, ya, Math.min(b, hx0), yb, c);
            if (hx1 < b) g.fill(Math.max(a, hx1), ya, b, yb, c);
        } else g.fill(a, ya, b, yb, c);
    }

    /** Same colour with its alpha multiplied by {@code k}. */
    static int alpha(int c, float k) {
        int a = (int) ((c >>> 24) * Mth.clamp(k, 0f, 1f));
        return (a << 24) | (c & 0xFFFFFF);
    }

    /** Fine fill in phone units (sub-unit precision). */
    static void ffill(GuiGraphicsExtractor g, float x0, float y0, float x1, float y1, int c) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.scale(1f / Q, 1f / Q);
        g.fill(Math.round(x0 * Q), Math.round(y0 * Q), Math.round(x1 * Q), Math.round(y1 * Q), c);
        pose.popMatrix();
    }

    /** Soft drop shadow under a rounded rectangle. */
    static void shadow(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, float spread, int strength) {
        int steps = 5;
        for (int k = steps; k >= 1; k--) {
            float e = spread * k / steps;
            int a = strength * (steps - k + 1) / (steps * 3);
            rrect(g, x - e, y - e + spread * 0.5f, w + e * 2, h + e * 2, r + e, a << 24, a << 24);
        }
    }

    /** Frosted glass panel (translucent white with a lit top edge). */
    static void glass(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, int tint) {
        rrect(g, x, y, w, h, r, tint, alpha(tint, 0.75f));
        rrect(g, x + 0.4f, y, w - 0.8f, Math.min(h, r + 1), r, 0x30FFFFFF, 0x00FFFFFF);
    }

    /** Upper part of a ring (Wi-Fi arcs), limited to +-45 degrees. */
    static void arc(GuiGraphicsExtractor g, float cx, float cy, float r, float th, int color) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.scale(1f / Q, 1f / Q);
        float R = r * Q, T = th * Q, X = cx * Q, Y = cy * Q;
        for (int yy = Math.round(Y - R); yy < Math.round(Y); yy++) {
            float dy = Y - (yy + 0.5f);
            float wo = (float) Math.sqrt(Math.max(0, R * R - dy * dy));
            float wi = dy < R - T ? (float) Math.sqrt(Math.max(0, (R - T) * (R - T) - dy * dy)) : 0f;
            float lim = Math.min(wo, dy);
            if (lim <= wi) continue;
            g.fill(Math.round(X - lim), yy, Math.round(X - wi), yy + 1, color);
            g.fill(Math.round(X + wi), yy, Math.round(X + lim), yy + 1, color);
        }
        pose.popMatrix();
    }

    static int lerpColor(int a, int b, float t) {
        if (a == b) return a;
        int aa = (int) Mth.lerp(t, a >>> 24, b >>> 24), ar = (int) Mth.lerp(t, (a >> 16) & 255, (b >> 16) & 255);
        int ag = (int) Mth.lerp(t, (a >> 8) & 255, (b >> 8) & 255), ab = (int) Mth.lerp(t, a & 255, b & 255);
        return (aa << 24) | (ar << 16) | (ag << 8) | ab;
    }
}
