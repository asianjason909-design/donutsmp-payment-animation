package com.realphone;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.realphone.PhoneRenderer.*;

/** Settings, Music, Messages, Chess and the top-of-screen notification banner. */
final class AppPages {
    private AppPages() {}

    private static final int[][] WP = {{0xFF1D2B6E, 0xFFC4487A}, {0xFF0F4C5C, 0xFF5FB49C}, {0xFF3B1F5E, 0xFFE8794A}, {0xFF101018, 0xFF3A3A55}};

    // ====================================================================== settings
    static void settings(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        text(g, "Settings", SX + 8, SY + 16, 0xFFFFFFFF, 1.0f, false, SW - 16);
        rrect(g, SX + 4, SY + 30, SW - 8, 62, 7, 0xFF1C1C1E, 0xFF1C1C1E);
        text(g, "Wallpaper", SX + 9, SY + 35, 0xFFFFFFFF, 0.65f, false, SW - 20);
        for (int i = 0; i < 4; i++) {
            float x = SX + 7 + i * 14;
            boolean on = !Wallpaper.custom && Phone.wallpaper == i;
            if (on) rrect(g, x - 1, SY + 46, 14, 24, 4, 0xFFFFFFFF, 0xFFFFFFFF);
            rrect(g, x, SY + 47, 12, 22, 3, WP[i][0], WP[i][1]);
            hit("wp:" + i, x - 1, SY + 46, 14, 24);
        }
        float cx = SX + 7 + 4 * 14;
        if (Wallpaper.custom) rrect(g, cx - 1, SY + 46, 14, 24, 4, 0xFFFFFFFF, 0xFFFFFFFF);
        if (Wallpaper.hasImage()) Wallpaper.drawCover(g, Wallpaper.id, Wallpaper.w, Wallpaper.h, (int) cx, SY + 47, 12, 22);
        else { rrect(g, cx, SY + 47, 12, 22, 3, 0xFF3A3A3C, 0xFF2C2C2E); text(g, "+", cx + 6, SY + 53, 0xFFFFFFFF, 1.0f, true, 10); }
        hit("wpimg", cx - 1, SY + 46, 14, 24);
        text(g, "Drag a picture onto the", SX + 9, SY + 74, 0xFF8E8E93, 0.4f, false, SW - 18);
        text(g, "game window to use it", SX + 9, SY + 79, 0xFF8E8E93, 0.4f, false, SW - 18);
        text(g, "Or open a photo > Wallpaper", SX + 9, SY + 84, 0xFF8E8E93, 0.4f, false, SW - 18);

        rrect(g, SX + 4, SY + 97, SW - 8, 20, 7, 0xFF1C1C1E, 0xFF1C1C1E);
        text(g, "Sounds", SX + 9, SY + 104, 0xFFFFFFFF, 0.65f, false, 40);
        int track = Phone.soundsOn ? 0xFF30D158 : 0xFF3A3A3C;
        rrect(g, SX + SW - 28, SY + 102, 18, 10, 5, track, track);
        circle(g, SX + SW - (Phone.soundsOn ? 19 : 27), SY + 103, 8, 0xFFFFFFFF);
        hit("snd", SX + 4, SY + 97, SW - 8, 20);
        PhoneNet.ensureLoaded();
        rrect(g, SX + 4, SY + 121, SW - 8, 20, 7, 0xFF1C1C1E, 0xFF1C1C1E);
        text(g, "Friend chat command", SX + 9, SY + 124, 0xFFFFFFFF, 0.55f, false, SW - 20);
        text(g, "Used for calls & chess", SX + 9, SY + 131, 0xFF8E8E93, 0.38f, false, SW - 40);
        rrect(g, SX + SW - 26, SY + 126, 18, 10, 5, 0xFF3A3A3C, 0xFF3A3A3C);
        text(g, "/" + PhoneNet.cmd, SX + SW - 17, SY + 128.5f, 0xFFFFFFFF, 0.5f, true, 16);
        hit("cmd", SX + 4, SY + 121, SW - 8, 20);
        rrect(g, SX + 4, SY + 145, SW - 8, 18, 7, 0xFF1C1C1E, 0xFF1C1C1E);
        text(g, "Face ID & Passcode", SX + 9, SY + 151, 0xFFFFFFFF, 0.55f, false, SW - 26);
        text(g, ">", SX + SW - 12, SY + 150.5f, 0xFF636366, 0.6f, true, 6);
        hit("sec:open", SX + 4, SY + 145, SW - 8, 18);
        text(g, "Realistic Phone 1.3", 0, SY + 167, 0xFF636366, 0.4f, true, SW - 10);
    }

    // ====================================================================== music
    private static String nowName() {
        if (Media.playing >= 0 && Media.playing < Media.tracks.size()) return Media.tracks.get(Media.playing).name();
        if (Phone.song >= 0) return Phone.SONG_NAMES[Phone.song];
        return null;
    }

    private static float nowProgress() {
        if (Media.playing >= 0) return Media.progress;
        if (Phone.song >= 0) return Math.min(1f, Phone.songStep / (float) Phone.songLength());
        return 0;
    }

    private static boolean nowPaused() { return Media.playing >= 0 ? Media.paused : Phone.songPaused; }

    static void music(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF1A0F14, 0xFF000000);
        text(g, "Music", SX + 8, SY + 16, 0xFFFFFFFF, 1.0f, false, SW - 50);
        // volume: speaker (tap to mute) + five bars
        float vx = SX + SW - 46;
        int spk = Media.volume > 0f ? 0xFFFFFFFF : 0xFFFF453A;
        g.fill((int) vx, (int) SY + 19, (int) vx + 2, (int) SY + 22, spk);
        g.fill((int) vx + 2, (int) SY + 18, (int) vx + 3, (int) SY + 23, spk);
        g.fill((int) vx + 3, (int) SY + 17, (int) vx + 4, (int) SY + 24, spk);
        if (Media.volume <= 0f) { g.fill((int) vx + 5, (int) SY + 19, (int) vx + 6, (int) SY + 22, 0xFFFF453A); }
        hit("volmute", vx - 2, SY + 14, 10, 14);
        for (int i = 0; i < 5; i++) {
            float bx = vx + 8 + i * 4.4f, h = 3 + i * 1.5f;
            boolean on = Media.volume >= (i + 1) / 5f - 0.01f;
            rrect(g, bx, SY + 24 - h, 3, h, 1, on ? 0xFFFA2D48 : 0xFF48484A, on ? 0xFFFA2D48 : 0xFF48484A);
            hit("vol:" + i, bx - 0.7f, SY + 14, 4.4f, 14);
        }
        text(g, "Drag MP3 / OGG / WAV files onto", SX + 8, SY + 27, 0xFF8E8E93, 0.4f, false, SW - 14);
        text(g, "the game window to add songs", SX + 8, SY + 32, 0xFF8E8E93, 0.4f, false, SW - 14);
        int mine = Media.tracks.size(), total = mine + Phone.SONG_NAMES.length, rows = 5;
        Phone.musicScroll = Mth.clamp(Phone.musicScroll, 0, Math.max(0, total - rows));
        for (int r = 0; r < rows; r++) {
            int i = Phone.musicScroll + r;
            if (i >= total) break;
            float y = SY + 39 + r * 20;
            boolean custom = i < mine;
            String name = custom ? Media.tracks.get(i).name() : Phone.SONG_NAMES[i - mine];
            boolean on = custom ? Media.playing == i : Phone.song == i - mine;
            rrect(g, SX + 4, y, SW - 12, 18, 6, on ? 0xFF3A1620 : 0xFF1C1C1E, on ? 0xFF3A1620 : 0xFF1C1C1E);
            if (custom) rrect(g, SX + 7, y + 2.5f, 13, 13, 4, 0xFFFF6B8A, 0xFFFA2D48);
            else rrect(g, SX + 7, y + 2.5f, 13, 13, 4, 0xFF8E6BFF, 0xFF4A2BD0);
            float nameW = custom ? SW - 24 - 20 : SW - 24 - 22;
            text(g, name, SX + 24, y + 4, 0xFFFFFFFF, 0.62f, false, nameW);
            text(g, custom ? "Your music" : "Note blocks", SX + 24, y + 11, 0xFF8E8E93, 0.38f, false, nameW);
            if (on && !custom) { g.fill((int) (SX + SW - 20), (int) y + 6, (int) (SX + SW - 19), (int) y + 12, 0xFFFA2D48); g.fill((int) (SX + SW - 17), (int) y + 4, (int) (SX + SW - 16), (int) y + 12, 0xFFFA2D48); g.fill((int) (SX + SW - 14), (int) y + 7, (int) (SX + SW - 13), (int) y + 12, 0xFFFA2D48); }
            hit(custom ? "track:" + i : "song:" + (i - mine), SX + 4, y, custom ? SW - 12 - 16 : SW - 12, 18);
            if (custom) {
                boolean armed = Phone.deleteArm == i;
                trash(g, SX + SW - 17, y + 5, armed ? 0xFFFF453A : 0xFF8E8E93);
                hit("del:" + i, SX + SW - 20, y, 14, 18);
            }
        }
        if (total > rows) {
            float th = 100f * rows / total, ty = SY + 39 + (100f - th) * Phone.musicScroll / (total - rows);
            rrect(g, SX + SW - 6, ty, 2, th, 1, 0x66FFFFFF, 0x66FFFFFF);
        }
        String now = nowName();
        if (now != null) {
            float y = SY + 142;
            rrect(g, SX + 4, y, SW - 8, 28, 8, 0xFF2C2C2E, 0xFF2C2C2E);
            text(g, nowPaused() ? "Paused" : "Now playing", SX + 9, y + 4, 0xFF8E8E93, 0.4f, false, 40);
            text(g, now, SX + 9, y + 10, 0xFFFFFFFF, 0.62f, false, SW - 44);
            int bw = SW - 18;
            g.fill((int) SX + 9, (int) y + 21, (int) SX + 9 + bw, (int) y + 22, 0xFF48484A);
            g.fill((int) SX + 9, (int) y + 21, (int) (SX + 9 + bw * nowProgress()), (int) y + 22, 0xFFFFFFFF);
            // pause / play
            float bx = SX + SW - 32;
            if (nowPaused()) {
                int[] hts = {1, 3, 5, 3, 1};
                for (int k = 0; k < 5; k++) g.fill((int) bx + k, (int) y + 10 - hts[k] / 2 - 1, (int) bx + k + 1, (int) y + 10 + hts[k] / 2, 0xFFFFFFFF);
            }
            else { g.fill((int) bx, (int) y + 6, (int) bx + 2, (int) y + 14, 0xFFFFFFFF); g.fill((int) bx + 4, (int) y + 6, (int) bx + 6, (int) y + 14, 0xFFFFFFFF); }
            hit("mpause", bx - 3, y + 3, 12, 15);
            // stop
            g.fill((int) bx + 13, (int) y + 7, (int) bx + 19, (int) y + 13, 0xFFFFFFFF);
            hit("stop", bx + 10, y + 3, 12, 15);
        }
    }

    static void trash(GuiGraphicsExtractor g, float fx, float fy, int col) {
        int x = (int) fx, y = (int) fy;
        g.fill(x + 2, y, x + 5, y + 1, col);          // handle
        g.fill(x, y + 1, x + 7, y + 2, col);          // lid
        g.fill(x + 1, y + 3, x + 6, y + 9, col);      // can
        g.fill(x + 2, y + 4, x + 3, y + 8, 0xFF1C1C1E);
        g.fill(x + 4, y + 4, x + 5, y + 8, 0xFF1C1C1E);
    }

    // ====================================================================== lock screen icon, passcode, Face ID
    private static void padlock(GuiGraphicsExtractor g, float cx, float y, int col) {
        int x = (int) (cx - 4), yy = (int) y;
        g.fill(x + 1, yy + 1, x + 2, yy + 5, col);
        g.fill(x + 6, yy + 1, x + 7, yy + 5, col);
        g.fill(x + 2, yy, x + 6, yy + 1, col);
        rrect(g, x - 1, yy + 5, 10, 7, 2, col, col);
        g.fill(x + 3, yy + 7, x + 5, yy + 10, 0x88000000);
    }

    private static void faceIcon(GuiGraphicsExtractor g, float cx, float y, int state) {
        float shake = state == 3 ? (float) Math.sin(Security.faceTicks * 1.5f) * 2f * (1f - Security.faceTicks / 60f) : 0f;
        int bx = Math.round(cx - 8 + shake), by = (int) y, c = 0xFFFFFFFF;
        g.fill(bx, by, bx + 4, by + 1, c); g.fill(bx, by, bx + 1, by + 4, c);
        g.fill(bx + 12, by, bx + 16, by + 1, c); g.fill(bx + 15, by, bx + 16, by + 4, c);
        g.fill(bx, by + 15, bx + 4, by + 16, c); g.fill(bx, by + 12, bx + 1, by + 16, c);
        g.fill(bx + 12, by + 15, bx + 16, by + 16, c); g.fill(bx + 15, by + 12, bx + 16, by + 16, c);
        if (state == 2) {
            int[][] t = {{4, 8}, {5, 9}, {6, 10}, {7, 9}, {8, 8}, {9, 7}, {10, 6}, {11, 5}};
            for (int[] p : t) g.fill(bx + p[0], by + p[1], bx + p[0] + 2, by + p[1] + 2, 0xFF7CF0A0);
        } else {
            g.fill(bx + 4, by + 5, bx + 6, by + 8, c); g.fill(bx + 10, by + 5, bx + 12, by + 8, c);
            g.fill(bx + 8, by + 6, bx + 9, by + 10, c); g.fill(bx + 7, by + 10, bx + 9, by + 11, c);
            g.fill(bx + 5, by + 12, bx + 11, by + 13, c);
            if (state == 1) {
                int sy = by + 1 + (int) ((Security.faceTicks % 22) / 22f * 14);
                g.fill(bx + 1, sy, bx + 15, sy + 1, 0xAA7CF0FF);
            }
        }
    }

    static void lockIcon(GuiGraphicsExtractor g) {
        if (Security.faceState != 0) faceIcon(g, 0, SY + 13, Security.faceState);
        else padlock(g, 0, SY + 15, Security.hasPasscode() ? 0xFFFFFFFF : 0x88FFFFFF);
    }

    private static final String[] LETTERS = {"", "", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"};

    static void passcode(GuiGraphicsExtractor g) {
        wallpaper(g);
        rrect(g, SX, SY, SW, SH, SR, 0x77000000, 0x99000000);
        text(g, Security.title(), 0, SY + 21, 0xFFFFFFFF, 0.8f, true, SW - 8);
        String msg = Security.lockTicks > 0 ? "Try again in " + ((Security.lockTicks + 19) / 20) + "s" : Security.message;
        text(g, msg, 0, SY + 31, 0xFFFF6B5E, 0.5f, true, SW - 8);
        float sh = Security.shake > 0 ? (float) Math.sin(Security.shake * 1.3) * 3f * (Security.shake / 20f) : 0f;
        for (int i = 0; i < 4; i++) {
            boolean filled = i < Security.entry.length();
            circle(g, -18 + i * 10 + sh, SY + 40, 6, filled ? 0xFFFFFFFF : 0x55FFFFFF);
        }
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 3; c++) {
                float cx = -21 + c * 21, top = SY + 54 + r * 21;
                if (r < 3 || c == 1) {
                    int d = r < 3 ? r * 3 + c + 1 : 0;
                    String letters = LETTERS[d == 0 ? 0 : d];
                    circle(g, cx - 8.5f, top, 17, 0x33FFFFFF);
                    text(g, String.valueOf(d), cx, top + (letters.isEmpty() ? 4.2f : 2.4f), 0xFFFFFFFF, 1.15f, true, 14);
                    if (!letters.isEmpty()) text(g, letters, cx, top + 11.8f, 0xCCFFFFFF, 0.3f, true, 15);
                    hit("pc:" + d, cx - 8.5f, top, 17, 17);
                } else if (c == 0) {
                    text(g, "Cancel", cx, top + 6.2f, 0xFFFFFFFF, 0.55f, true, 19);
                    hit("pc:cancel", cx - 9, top, 18, 17);
                } else if (Security.entry.length() > 0) {
                    text(g, "Delete", cx, top + 6.2f, 0xFFFFFFFF, 0.55f, true, 19);
                    hit("pc:del", cx - 9, top, 18, 17);
                }
            }
        }
    }

    static void security(GuiGraphicsExtractor g) {
        boolean has = Security.hasPasscode();
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        text(g, "<", SX + 7, SY + 16, 0xFF0A84FF, 0.9f, false, 8);
        hit("sec:back", SX, SY + 11, 22, 20);
        text(g, "Face ID & Passcode", SX + 18, SY + 17, 0xFFFFFFFF, 0.7f, false, SW - 22);
        if (!has) {
            rrect(g, SX + 4, SY + 32, SW - 8, 30, 7, 0xFF1C1C1E, 0xFF1C1C1E);
            text(g, "Passcode: Off", SX + 9, SY + 37, 0xFFFFFFFF, 0.6f, false, SW - 20);
            rrect(g, SX + 8, SY + 47, SW - 16, 11, 5, 0xFF0A84FF, 0xFF0A84FF);
            text(g, "Turn Passcode On", 0, SY + 50, 0xFFFFFFFF, 0.5f, true, SW - 20);
            hit("sec:on", SX + 8, SY + 47, SW - 16, 11);
        } else {
            rrect(g, SX + 4, SY + 32, SW - 8, 46, 7, 0xFF1C1C1E, 0xFF1C1C1E);
            text(g, "Passcode: On", SX + 9, SY + 37, 0xFF30D158, 0.6f, false, SW - 20);
            rrect(g, SX + 8, SY + 47, SW - 16, 11, 5, 0xFF2C2C2E, 0xFF2C2C2E);
            text(g, "Change Passcode", 0, SY + 50, 0xFF0A84FF, 0.5f, true, SW - 20);
            hit("sec:change", SX + 8, SY + 47, SW - 16, 11);
            rrect(g, SX + 8, SY + 61, SW - 16, 11, 5, 0xFF2C2C2E, 0xFF2C2C2E);
            text(g, "Turn Passcode Off", 0, SY + 64, 0xFFFF453A, 0.5f, true, SW - 20);
            hit("sec:off", SX + 8, SY + 61, SW - 16, 11);
        }
        float fy = has ? SY + 84 : SY + 68;
        rrect(g, SX + 4, fy, SW - 8, 22, 7, 0xFF1C1C1E, 0xFF1C1C1E);
        text(g, "Face ID", SX + 9, fy + 7, has ? 0xFFFFFFFF : 0xFF636366, 0.65f, false, 40);
        int track = Security.faceId ? 0xFF30D158 : 0xFF3A3A3C;
        rrect(g, SX + SW - 28, fy + 6, 18, 10, 5, track, track);
        circle(g, SX + SW - (Security.faceId ? 19 : 27), fy + 7, 8, 0xFFFFFFFF);
        hit("sec:face", SX + 4, fy, SW - 8, 22);
        text(g, "Raise the phone and it scans", SX + 8, fy + 27, 0xFF8E8E93, 0.4f, false, SW - 14);
        text(g, "your face to unlock it. It checks", SX + 8, fy + 32, 0xFF8E8E93, 0.4f, false, SW - 14);
        text(g, "it is your Minecraft account.", SX + 8, fy + 37, 0xFF8E8E93, 0.4f, false, SW - 14);
        text(g, "Your passcode is kept scrambled", SX + 8, fy + 47, 0xFF636366, 0.38f, false, SW - 14);
        text(g, "on this computer only.", SX + 8, fy + 52, 0xFF636366, 0.38f, false, SW - 14);
    }

    // ====================================================================== search bar (FaceTime / Messages / Chess)
    static boolean matches(String name) {
        return Phone.search.length() == 0 || name.toLowerCase(Locale.ROOT).contains(Phone.search.toString().toLowerCase(Locale.ROOT));
    }

    /** The typed text as a username to contact directly, if it is a valid name that is not already listed. */
    static String directName(List<PlayerInfo> all) {
        String t = Phone.search.toString();
        if (!t.matches("\\w{3,16}")) return null;
        for (PlayerInfo pi : all) if (pi.getProfile().name().equalsIgnoreCase(t)) return null;
        return t;
    }

    /** Draws the search bar at y and returns the y where the list below it should start. */
    static float searchBar(GuiGraphicsExtractor g, float y) {
        rrect(g, SX + 4, y, SW - 8, 11, 5, 0xFF2C2C2E, 0xFF2C2C2E);
        circle(g, SX + 8, y + 2.5f, 5, 0xFF8E8E93);
        circle(g, SX + 9, y + 3.5f, 3, 0xFF2C2C2E);
        g.fill((int) SX + 12, (int) y + 7, (int) SX + 14, (int) y + 8, 0xFF8E8E93);
        String t = Phone.search.toString();
        if (t.isEmpty()) {
            text(g, "Search or type a username", SX + 16, y + 3, 0xFF8E8E93, 0.5f, false, SW - 26);
        } else {
            text(g, t + ((Phone.pageTicks / 10) % 2 == 0 ? "|" : ""), SX + 16, y + 3, 0xFFFFFFFF, 0.55f, false, SW - 36);
            circle(g, SX + SW - 15, y + 2.5f, 6, 0xFF636366);
            text(g, "x", SX + SW - 12, y + 3.2f, 0xFFFFFFFF, 0.5f, true, 6);
            hit("sclear", SX + SW - 17, y, 12, 11);
        }
        return y + 14;
    }

    /** Enter key in the search bar: open the first match (or the typed username). */
    static void searchEnter() {
        if (Phone.search.length() == 0) return;
        List<PlayerInfo> all = Phone.contacts();
        PlayerInfo found = null;
        for (PlayerInfo pi : all) if (matches(pi.getProfile().name())) { found = pi; break; }
        String name = found != null ? found.getProfile().name() : directName(all);
        if (name == null) { Sfx.play("error", 1.2f, 0.4f); return; }
        switch (Phone.page) {
            case CONTACTS -> Phone.startCall(name, found != null ? found.getProfile().id() : new java.util.UUID(0L, 0L));
            case MESSAGES -> { Messages.open(name); Phone.go(Phone.Page.THREAD); }
            case CHESSPICK -> pickFriend(name);
            default -> {}
        }
    }

    // ====================================================================== messages
    private static int avatarColor(String s) {
        int[] c = {0xFF0A84FF, 0xFF30D158, 0xFFFF9F0A, 0xFFBF5AF2, 0xFFFF375F, 0xFF64D2FF};
        return c[Math.abs(s.toLowerCase(Locale.ROOT).hashCode()) % c.length];
    }

    static void avatarAt(GuiGraphicsExtractor g, String name, float x, float y, float d) { avatar(g, name, x, y, d); }

    private static void avatar(GuiGraphicsExtractor g, String name, float x, float y, float d) {
        circle(g, x, y, d, avatarColor(name));
        text(g, name.substring(0, 1).toUpperCase(Locale.ROOT), x + d / 2f, y + d / 2f - 3.2f, 0xFFFFFFFF, 0.75f, true, d);
    }

    static void messages(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        text(g, "Messages", SX + 8, SY + 16, 0xFFFFFFFF, 1.0f, false, SW - 40);
        rrect(g, SX + SW - 30, SY + 16, 24, 9, 4, Messages.learning ? 0xFF1F5F35 : 0xFF2C2C2E, Messages.learning ? 0xFF1F5F35 : 0xFF2C2C2E);
        text(g, Messages.learning ? "Cancel" : "Setup", SX + SW - 18, SY + 18.5f, 0xFFFFFFFF, 0.42f, true, 22);
        hit("learn", SX + SW - 30, SY + 16, 24, 9);
        float y = SY + 29;
        if (Messages.learning) {
            rrect(g, SX + 4, y, SW - 8, 25, 6, 0xFF1F3A2A, 0xFF1F3A2A);
            text(g, "Ask a friend to message you", SX + 8, y + 4, 0xFFFFFFFF, 0.5f, false, SW - 16);
            text(g, "the word:  test", SX + 8, y + 11, 0xFF7CF0A0, 0.6f, false, SW - 16);
            text(g, "I will learn your server's format", SX + 8, y + 18, 0xFF8E8E93, 0.38f, false, SW - 16);
            y += 28;
        }
        y = searchBar(g, y);
        List<Messages.Convo> list = new ArrayList<>();
        for (Messages.Convo c : Messages.threads.values()) if (matches(c.name)) list.add(c);
        Collections.reverse(list);
        List<PlayerInfo> all = Phone.contacts();
        if (list.isEmpty() && Phone.search.length() == 0 && all.isEmpty()) {
            text(g, "No messages yet", 0, y + 14, 0xFF8E8E93, 0.7f, true, SW - 10);
            text(g, "Search or type a username above", 0, y + 24, 0xFF636366, 0.42f, true, SW - 10);
        }
        int shown = 0;
        int offM = Mth.clamp(Phone.scroll, 0, Math.max(0, list.size() - 4));
        Phone.scroll = offM;
        int skipped = 0;
        for (Messages.Convo c : list) {
            if (skipped++ < offM) continue;
            if (shown >= 4 || y > SY + 135) break;
            Messages.Msg last = c.msgs.get(c.msgs.size() - 1);
            rrect(g, SX + 4, y, SW - 8, 20, 6, 0xFF1C1C1E, 0xFF1C1C1E);
            avatar(g, c.name, SX + 7, y + 3, 14);
            text(g, c.name, SX + 25, y + 3.5f, 0xFFFFFFFF, 0.62f, false, SW - 32);
            text(g, (last.mine() ? "You: " : "") + last.text(), SX + 25, y + 11, 0xFF8E8E93, 0.45f, false, SW - 32);
            hit("thread:" + c.name, SX + 4, y, SW - 8, 20);
            y += 22;
            shown++;
        }
        List<PlayerInfo> online = new ArrayList<>();
        for (PlayerInfo pi : all) {
            String n = pi.getProfile().name();
            if (Messages.get(n) == null && matches(n)) online.add(pi);
        }
        String direct = directName(all);
        if (direct != null && Messages.get(direct) != null) direct = null;
        if ((!online.isEmpty() || direct != null) && y < SY + 150) {
            text(g, "Start a chat", SX + 8, y + 2, 0xFF8E8E93, 0.5f, false, SW - 16);
            y += 10;
            for (int i = 0; i < Math.min(online.size(), 3) && y < SY + 160; i++) {
                String n = online.get(i).getProfile().name();
                rrect(g, SX + 4, y, SW - 8, 16, 6, 0xFF1C1C1E, 0xFF1C1C1E);
                avatar(g, n, SX + 7, y + 2, 12);
                text(g, n, SX + 23, y + 4.5f, 0xFFFFFFFF, 0.6f, false, SW - 30);
                hit("thread:" + n, SX + 4, y, SW - 8, 16);
                y += 18;
            }
            if (direct != null && y < SY + 162) {
                rrect(g, SX + 4, y, SW - 8, 16, 6, 0xFF14263F, 0xFF14263F);
                avatar(g, direct, SX + 7, y + 2, 12);
                text(g, "Message " + direct, SX + 23, y + 4.5f, 0xFF64B5FF, 0.6f, false, SW - 30);
                hit("thread:" + direct, SX + 4, y, SW - 8, 16);
            }
        }
    }

    private static List<String> wrap(String s, float maxW, float scale) {
        Font f = Minecraft.getInstance().font;
        List<String> out = new ArrayList<>();
        String cur = "";
        for (String word : s.split(" ")) {
            String t = cur.isEmpty() ? word : cur + " " + word;
            if (f.width(t) * scale <= maxW) { cur = t; continue; }
            if (!cur.isEmpty()) out.add(cur);
            cur = word;
            while (cur.length() > 1 && f.width(cur) * scale > maxW) {
                int n = cur.length();
                while (n > 1 && f.width(cur.substring(0, n)) * scale > maxW) n--;
                out.add(cur.substring(0, n));
                cur = cur.substring(n);
            }
        }
        if (!cur.isEmpty()) out.add(cur);
        return out;
    }

    static void thread(GuiGraphicsExtractor g) {
        Font font = Minecraft.getInstance().font;
        rrect(g, SX, SY, SW, SH, SR, 0xFF000000, 0xFF000000);
        rrect(g, SX, SY, SW, 31, SR, 0xFF1C1C1E, 0xFF161618);
        text(g, "<", SX + 7, SY + 16, 0xFF0A84FF, 0.9f, false, 8);
        hit("backmsg", SX, SY + 11, 22, 20);
        String name = Messages.open == null ? "" : Messages.open;
        if (!name.isEmpty()) {
            avatar(g, name, -6, SY + 11, 12);
            text(g, name, 0, SY + 24, 0xFFFFFFFF, 0.5f, true, SW - 40);
        }
        Messages.Convo c = Messages.get(Messages.open);
        float bottom = SY + 148, top = SY + 33;
        float scale = 0.55f, maxW = 52;
        if (c != null) {
            float total = 0;
            for (Messages.Msg m0 : c.msgs) total += wrap(m0.text(), maxW, scale).size() * 5.4f + 6;
            Phone.threadScroll = Mth.clamp(Phone.threadScroll, 0, (int) Math.max(0, total - (bottom - top)));
        } else Phone.threadScroll = 0;
        float y = bottom + Phone.threadScroll;
        if (c != null) {
            for (int i = c.msgs.size() - 1; i >= 0 && y > top; i--) {
                Messages.Msg m = c.msgs.get(i);
                List<String> lines = wrap(m.text(), maxW, scale);
                float h = lines.size() * 5.4f + 4;
                float bw = 6;
                for (String ln : lines) bw = Math.max(bw, font.width(ln) * scale + 7);
                y -= h + 2;
                if (y + h < top) break;
                if (y + h > bottom) continue;          // scrolled past (newer messages below the view)
                float x = m.mine() ? SX + SW - 4 - bw : SX + 4;
                int col = m.mine() ? 0xFF0A84FF : 0xFF2C2C2E;
                rrect(g, x, y, bw, h, 5, col, col);
                for (int k = 0; k < lines.size(); k++) text(g, lines.get(k), x + 3.5f, y + 2.2f + k * 5.4f, 0xFFFFFFFF, scale, false, bw);
            }
        }
        // input box
        rrect(g, SX + 4, SY + 153, SW - 22, 14, 7, 0xFF1C1C1E, 0xFF1C1C1E);
        String in = Messages.input.toString();
        while (in.length() > 1 && font.width(in) * 0.6f > SW - 36) in = in.substring(1);
        if (in.isEmpty()) text(g, "iMessage", SX + 9, SY + 157.5f, 0xFF636366, 0.6f, false, SW - 34);
        else text(g, in + ((Phone.pageTicks / 10) % 2 == 0 ? "|" : ""), SX + 9, SY + 157.5f, 0xFFFFFFFF, 0.6f, false, SW - 34);
        circle(g, SX + SW - 16, SY + 153, 14, Messages.input.length() > 0 ? 0xFF0A84FF : 0xFF3A3A3C);
        g.fill((int) (SX + SW - 10), (int) SY + 163, (int) (SX + SW - 8), (int) SY + 159, 0xFFFFFFFF);
        g.fill((int) (SX + SW - 11), (int) SY + 159, (int) (SX + SW - 7), (int) SY + 160, 0xFFFFFFFF);
        hit("send", SX + SW - 16, SY + 153, 14, 14);
    }

    // ====================================================================== chess
    private static final String[][] SPR = {
        // pawn
        {".........", "...ooo...", "..ohffo..", "..offso..", "...ofo...", "...ofo...", "..ohfso..", ".ohffffso", ".ooooooo."},
        // knight
        {"...oo....", "..ohfo...", ".ohfffo..", "oofffffso", ".offfffso", "...offso.", "..ohfffso", ".ohffffso", ".ooooooo."},
        // bishop
        {"....o....", "...ofo...", "..ohfso..", "..ofoso..", "...ofo...", "..ooooo..", "...ohso..", ".ohffffso", ".ooooooo."},
        // rook
        {".........", ".oo.o.oo.", ".ohfhfso.", ".ooooooo.", "..ohfso..", "..ohfso..", "..ohfso..", ".ohffffso", ".ooooooo."},
        // queen
        {"o...o...o", "oo.ooo.oo", ".ohfhfso.", "..ohfso..", "..ohfso..", "...ofo...", "..ohfso..", ".ohffffso", ".ooooooo."},
        // king
        {"....o....", "...ooo...", "....o....", "..ohfso..", "..ohfso..", "...ofo...", "..ohfso..", ".ohffffso", ".ooooooo."},
    };
    private static final int[] WHITE_PAL = {0xFF3A2A1A, 0xFFF4EBDD, 0xFFC9B99F, 0xFFFFFFFF};
    private static final int[] BLACK_PAL = {0xFF050505, 0xFF3D3D46, 0xFF1D1D22, 0xFF73737F};

    static void sprite(GuiGraphicsExtractor g, int type, boolean white, float x, float y, float s) {
        String[] rows = SPR[type - 1];
        int[] pal = white ? WHITE_PAL : BLACK_PAL;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(s, s);
        for (int r = 0; r < rows.length; r++) {
            for (int c = 0; c < 9; c++) {
                char ch = rows[r].charAt(c);
                if (ch == '.') continue;
                int col = ch == 'o' ? pal[0] : ch == 'f' ? pal[1] : ch == 's' ? pal[2] : pal[3];
                g.fill(c, r, c + 1, r + 1, col);
            }
        }
        pose.popMatrix();
    }

    static void chessIcon(GuiGraphicsExtractor g, float cx, float cy) {
        rrect(g, cx - 8, cy - 8, 16, 16, 4, 0xFF8B5A2B, 0xFF4A2C12);
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
            int col = (i + j) % 2 == 0 ? 0xFFEBD5AA : 0xFF7A4B22;
            g.fill((int) (cx - 6) + i * 3, (int) (cy - 6) + j * 3, (int) (cx - 6) + i * 3 + 3, (int) (cy - 6) + j * 3 + 3, col);
        }
        sprite(g, 6, true, cx - 3.6f, cy - 3.9f, 0.8f);
    }

    private static void tray(GuiGraphicsExtractor g, List<Integer> caps, boolean white, float x, float y) {
        List<Integer> sorted = new ArrayList<>(caps);
        sorted.sort((a, b) -> b - a);
        for (int i = 0; i < Math.min(sorted.size(), 15); i++) sprite(g, sorted.get(i), white, x + i * 3.6f, y, 0.5f);
    }

    private static void btn(GuiGraphicsExtractor g, String label, String id, float x, float y, float w) {
        rrect(g, x, y, w, 12, 5, 0xFF3A2A1A, 0xFF2C1F13);
        text(g, label, x + w / 2f, y + 3.2f, 0xFFF4EBDD, 0.45f, true, w - 2);
        hit(id, x, y, w, 12);
    }

    static void chess(GuiGraphicsExtractor g) {
        boolean white = ChessGame.myWhite;
        rrect(g, SX, SY, SW, SH, SR, 0xFF211812, 0xFF0E0A07);
        text(g, "Chess", SX + 8, SY + 16, 0xFFF4EBDD, 1.0f, false, 40);
        if (ChessGame.online) {
            rrect(g, SX + SW - 34, SY + 17, 28, 9, 4, 0xFF1F5F35, 0xFF1F5F35);
            text(g, "Online", SX + SW - 20, SY + 19.5f, 0xFF7CF0A0, 0.45f, true, 26);
        } else {
            rrect(g, SX + SW - 34, SY + 17, 28, 9, 4, 0xFF3A2A1A, 0xFF3A2A1A);
            text(g, ChessGame.levelName(), SX + SW - 20, SY + 19.5f, 0xFFE8C98A, 0.45f, true, 26);
            hit("chess:diff", SX + SW - 34, SY + 17, 28, 9);
        }

        List<Integer> oppLost = white ? ChessGame.capByWhite : ChessGame.capByBlack;
        List<Integer> myLost = white ? ChessGame.capByBlack : ChessGame.capByWhite;
        text(g, ChessGame.opponent, SX + 4, SY + 31, 0xFF8E7A62, 0.42f, false, 32);
        tray(g, oppLost, !white, SX + 38, SY + 30.5f);

        int bx = SX + 1, by = SY + 42;
        rrect(g, SX, by - 2, SW, 84, 3, 0xFF5A3A1E, 0xFF3A2410);
        int kingInCheck = ChessGame.pos.inCheck(ChessGame.pos.white) ? ChessGame.pos.kingSq(ChessGame.pos.white) : -1;
        for (int row = 0; row < 8; row++) for (int col = 0; col < 8; col++) {
            int f = white ? col : 7 - col, r = white ? 7 - row : row, sq = r * 8 + f;
            int x = bx + col * 10, y = by + row * 10;
            boolean light = (f + r) % 2 == 1;
            g.fill(x, y, x + 10, y + 5, light ? 0xFFEBD5AA : 0xFFA9743F);
            g.fill(x, y + 5, x + 10, y + 10, light ? 0xFFDCC393 : 0xFF936032);
            g.fill(x, y + ((sq * 37 + 11) % 7) + 1, x + 10, y + ((sq * 37 + 11) % 7) + 2, 0x14000000);
            if (sq == ChessGame.lastFrom || sq == ChessGame.lastTo) g.fill(x, y, x + 10, y + 10, 0x66FFE04A);
            if (sq == ChessGame.sel) g.fill(x, y, x + 10, y + 10, 0x8869C9FF);
            if (sq == kingInCheck) g.fill(x, y, x + 10, y + 10, ((0x50 + (int) (0x30 * Math.sin(Phone.pageTicks * 0.3))) << 24) | 0xFF2020);
            if (col == 0) text(g, String.valueOf(r + 1), x + 0.6f, y + 0.4f, light ? 0xFF936032 : 0xFFEBD5AA, 0.3f, false, 4);
            if (row == 7) text(g, String.valueOf((char) ('a' + f)), x + 7.2f, y + 7.2f, light ? 0xFF936032 : 0xFFEBD5AA, 0.3f, false, 4);
            hit("sq:" + sq, x, y, 10, 10);
        }
        for (int row = 0; row < 8; row++) for (int col = 0; col < 8; col++) {
            int f = white ? col : 7 - col, r = white ? 7 - row : row, sq = r * 8 + f;
            int x = bx + col * 10, y = by + row * 10;
            int p = ChessGame.pos.b[sq];
            if (p != 0) {
                g.fill(x + 1, y + 9, x + 9, y + 10, 0x22000000);
                sprite(g, Math.abs(p), p > 0, x + 0.5f, y + 0.5f, 1f);
            }
            if (ChessGame.targets.contains(sq)) {
                if (p == 0) circle(g, x + 3.2f, y + 3.2f, 3.6f, 0x88203010);
                else {
                    g.fill(x, y, x + 3, y + 1, 0xCC7A1A12); g.fill(x, y, x + 1, y + 3, 0xCC7A1A12);
                    g.fill(x + 7, y, x + 10, y + 1, 0xCC7A1A12); g.fill(x + 9, y, x + 10, y + 3, 0xCC7A1A12);
                    g.fill(x, y + 9, x + 3, y + 10, 0xCC7A1A12); g.fill(x, y + 7, x + 1, y + 10, 0xCC7A1A12);
                    g.fill(x + 7, y + 9, x + 10, y + 10, 0xCC7A1A12); g.fill(x + 9, y + 7, x + 10, y + 10, 0xCC7A1A12);
                }
            }
        }
        text(g, "You", SX + 4, SY + 127, 0xFF8E7A62, 0.42f, false, 32);
        tray(g, myLost, white, SX + 38, SY + 126.5f);

        boolean bad = ChessGame.status.startsWith("Check") || ChessGame.status.startsWith("You're");
        int sc = ChessGame.over ? 0xFFFFD60A : bad ? 0xFFFF6B5E : 0xFFF4EBDD;
        text(g, ChessGame.status, 0, SY + 138, sc, 0.7f, true, SW - 8);
        if (ChessGame.online) {
            btn(g, "Resign", "chess:resign", SX + 5, SY + 151, 34);
            btn(g, "Play computer", "chess:exit", SX + SW - 43, SY + 151, 38);
        } else {
            btn(g, "New game", "chess:new", SX + 4, SY + 151, 24);
            btn(g, "Undo", "chess:undo", SX + 29, SY + 151, 24);
            btn(g, "Friend", "chess:friend", SX + 54, SY + 151, 24);
        }
    }

    /** The friend picker is shared: it starts a chess game, or sends the photo that is open. */
    private static void pickFriend(String name) {
        if (Phone.photoSendIdx >= 0) {
            FaceLink.sendPhoto(name, Phone.photoSendIdx);
            Phone.photoSendIdx = -1;
            Phone.go(Phone.Page.PHOTOS);
        } else {
            PhoneNet.chessChallenge(name);
            Phone.go(Phone.Page.CHESS);
        }
    }

    static void chessPick(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0xFF211812, 0xFF0E0A07);
        text(g, "<", SX + 7, SY + 16, 0xFFE8C98A, 0.9f, false, 8);
        hit("cback", SX, SY + 11, 22, 20);
        boolean sending = Phone.photoSendIdx >= 0;
        text(g, sending ? "Send photo to" : "Play a friend", SX + 18, SY + 16, 0xFFF4EBDD, 0.85f, false, SW - 22);
        text(g, "Your friend needs this mod too.", SX + 8, SY + 27, 0xFF8E7A62, 0.4f, false, SW - 14);
        text(g, sending ? "Tap a name to send it." : "Works on any server (uses chat).", SX + 8, SY + 32, 0xFF8E7A62, 0.4f, false, SW - 14);
        float y = searchBar(g, SY + 38);
        List<PlayerInfo> all = Phone.contacts();
        List<PlayerInfo> shown = new ArrayList<>();
        for (PlayerInfo pi : all) if (matches(pi.getProfile().name())) shown.add(pi);
        String direct = directName(all);
        if (shown.isEmpty() && direct == null) {
            text(g, all.isEmpty() ? "Nobody else is online" : "No one matches", 0, SY + 80, 0xFF8E7A62, 0.6f, true, SW - 10);
            text(g, "Type a full username to play them", 0, SY + 90, 0xFF6B5A47, 0.42f, true, SW - 10);
        }
        int count = 0;
        int offC = Mth.clamp(Phone.scroll, 0, Math.max(0, shown.size() - 5));
        Phone.scroll = offC;
        int skippedC = 0;
        for (PlayerInfo pi : shown) {
            if (skippedC++ < offC) continue;
            if (count >= 5) break;
            String n = pi.getProfile().name();
            rrect(g, SX + 4, y, SW - 8, 19, 6, 0xFF2C1F13, 0xFF2C1F13);
            avatar(g, n, SX + 7, y + 3, 13);
            text(g, n, SX + 24, y + 6.5f, 0xFFF4EBDD, 0.6f, false, SW - 24 - 30);
            rrect(g, SX + SW - 28, y + 5, 21, 9, 4, 0xFF1F5F35, 0xFF1F5F35);
            text(g, Phone.photoSendIdx >= 0 ? "Send" : "Play", SX + SW - 17.5f, y + 7.2f, 0xFF7CF0A0, 0.45f, true, 19);
            hit("cpick:" + n, SX + 4, y, SW - 8, 19);
            y += 21;
            count++;
        }
        if (direct != null && count < 6) {
            rrect(g, SX + 4, y, SW - 8, 19, 6, 0xFF14263F, 0xFF14263F);
            avatar(g, direct, SX + 7, y + 3, 13);
            text(g, (Phone.photoSendIdx >= 0 ? "Send to " : "Challenge ") + direct, SX + 24, y + 6.5f, 0xFF64B5FF, 0.55f, false, SW - 24 - 30);
            hit("cpick:" + direct, SX + 4, y, SW - 8, 19);
        }
    }

    // ====================================================================== input
    static boolean onHit(String id) {
        if (id.startsWith("yt:")) return YouTubeApp.onHit(id);
        switch (id) {
            case "app:messages" -> { Sfx.play("tap"); Phone.go(Phone.Page.MESSAGES); return true; }
            case "app:youtube" -> { Sfx.play("tap"); Phone.go(Phone.Page.YOUTUBE); return true; }
            case "app:chess" -> { Sfx.play("tap"); Phone.go(Phone.Page.CHESS); return true; }
            case "chess:new" -> { ChessGame.newGame(); return true; }
            case "chess:friend" -> { Sfx.play("chess_select"); Phone.photoSendIdx = -1; Phone.go(Phone.Page.CHESSPICK); return true; }
            case "chess:resign" -> { ChessGame.resign(); return true; }
            case "chess:exit" -> { ChessGame.leaveOnline(); return true; }
            case "cback" -> {
                Sfx.play("tap");
                if (Phone.photoSendIdx >= 0) { Phone.photoSendIdx = -1; Phone.go(Phone.Page.PHOTOS); } else Phone.go(Phone.Page.CHESS);
                return true;
            }
            case "photosend" -> { Sfx.play("tap"); Phone.photoSendIdx = Phone.viewing; Phone.go(Phone.Page.CHESSPICK); return true; }
            case "cmd" -> { Sfx.play("tap"); PhoneNet.cycleCmd(); Phone.toast("Chat command: /" + PhoneNet.cmd); return true; }
            case "chess:undo" -> { ChessGame.undo(); return true; }
            case "chess:diff" -> { ChessGame.cycleLevel(); return true; }
            case "wpimg" -> {
                Sfx.play("tap");
                if (Wallpaper.hasImage()) Wallpaper.useImage(); else Phone.toast("Drop a picture on the game");
                return true;
            }
            case "calldirect" -> {
                String n = directName(Phone.contacts());
                if (n != null) Phone.startCall(n, new java.util.UUID(0L, 0L));
                return true;
            }
            case "sclear" -> { Sfx.play("tap"); Phone.search.setLength(0); return true; }
            case "learn" -> {
                Sfx.play("tap");
                Messages.learning = !Messages.learning;
                Phone.toast(Messages.learning ? "Waiting for a message..." : "Cancelled");
                return true;
            }
            case "photodel" -> {
                if (Phone.viewing >= 0 && Phone.viewing < Phone.photos.size()) {
                    if (Phone.delPhotoArm == Phone.viewing) Phone.deletePhoto(Phone.viewing);
                    else {
                        Phone.delPhotoArm = Phone.viewing;
                        Phone.delPhotoTicks = 80;
                        Phone.toast("Tap the bin again to delete");
                        Sfx.play("tap");
                    }
                }
                return true;
            }
            case "snd" -> { Phone.soundsOn = !Phone.soundsOn; if (Phone.soundsOn) Sfx.play("tap"); return true; }
            case "mpause" -> {
                Sfx.play("tap");
                if (Media.playing >= 0) Media.togglePause(); else if (Phone.song >= 0) Phone.songPaused = !Phone.songPaused;
                return true;
            }
            case "stop" -> { Sfx.play("tap"); Media.stop(); Phone.stopSong(); return true; }
            case "backmsg" -> { Sfx.play("tap"); Phone.go(Phone.Page.MESSAGES); return true; }
            case "send" -> { Messages.send(); return true; }
            case "setwp" -> {
                if (Phone.viewing >= 0 && Phone.viewing < Phone.photos.size()) {
                    Wallpaper.usePhoto(Phone.photos.get(Phone.viewing));
                    Sfx.play("unlock");
                    Phone.toast("Wallpaper set");
                }
                return true;
            }
            default -> {}
        }
        if (id.startsWith("cpick:")) {
            Sfx.play("chess_select");
            pickFriend(id.substring(6));
            return true;
        }
        if (id.startsWith("del:")) {
            int i = Integer.parseInt(id.substring(4));
            if (Phone.deleteArm == i) {
                Media.delete(i);
                Phone.deleteArm = -1;
                Phone.toast("Song deleted");
                Sfx.play("putaway");
            } else {
                Phone.deleteArm = i;
                Phone.deleteArmTicks = 80;
                Phone.toast("Tap the bin again to delete");
                Sfx.play("tap");
            }
            return true;
        }
        switch (id) {
            case "sec:open" -> { Sfx.play("tap"); Phone.go(Phone.Page.SECURITY); return true; }
            case "sec:back" -> { Sfx.play("tap"); Phone.go(Phone.Page.SETTINGS); return true; }
            case "sec:on" -> { Sfx.play("tap"); Security.begin(Security.Mode.SET_NEW); Phone.go(Phone.Page.PASSCODE); return true; }
            case "sec:change" -> { Sfx.play("tap"); Security.begin(Security.Mode.VERIFY_CHANGE); Phone.go(Phone.Page.PASSCODE); return true; }
            case "sec:off" -> { Sfx.play("tap"); Security.begin(Security.Mode.VERIFY_REMOVE); Phone.go(Phone.Page.PASSCODE); return true; }
            case "sec:face" -> { Security.setFaceId(!Security.faceId); return true; }
            case "pc:cancel" -> { Security.cancel(); return true; }
            case "pc:del" -> { Security.backspace(); Sfx.play("key", 0.9f, 0.5f); return true; }
            default -> {}
        }
        if (id.startsWith("pc:")) { Security.digit(id.charAt(3)); return true; }
        if (id.startsWith("vol:")) {
            Media.setVolume((Integer.parseInt(id.substring(4)) + 1) / 5f);
            Sfx.note(12);
            return true;
        }
        if (id.equals("volmute")) { Media.toggleMute(); Sfx.play("tap"); return true; }
        if (id.startsWith("sq:")) { ChessGame.tap(Integer.parseInt(id.substring(3))); return true; }
        if (id.startsWith("wp:")) { Sfx.play("tap"); Phone.wallpaper = Integer.parseInt(id.substring(3)); Wallpaper.useGradient(); return true; }
        if (id.startsWith("track:")) {
            Sfx.play("tap");
            int i = Integer.parseInt(id.substring(6));
            if (Media.playing == i) Media.togglePause(); else Media.play(i);
            return true;
        }
        if (id.startsWith("song:")) {
            Sfx.play("tap");
            int i = Integer.parseInt(id.substring(5));
            if (Phone.song == i) Phone.songPaused = !Phone.songPaused; else Phone.play(i);
            return true;
        }
        if (id.startsWith("thread:")) {
            Sfx.play("tap");
            Messages.open(id.substring(7));
            Phone.go(Phone.Page.THREAD);
            return true;
        }
        return false;
    }

    // ====================================================================== notification banner (top of the game screen)
    private static boolean bannerOn;
    private static final float[] B_BODY = new float[4], B_ACCEPT = new float[4], B_DECLINE = new float[4];

    static void banner(GuiGraphicsExtractor g, int W, float pt) {
        bannerOn = false;
        if (Phone.notifTicks <= 0) return;
        bannerOn = true;
        float in = Mth.clamp((Phone.notifAge + pt) / 7f, 0f, 1f);
        float out = Mth.clamp((Phone.notifTicks - pt) / 8f, 0f, 1f);
        float k = Math.min(in * in * (3 - 2 * in), out);
        float bw = Math.min(W - 8, 176), bh = 30, x = (W - bw) / 2f, y = Mth.lerp(k, -bh - 6, 5f);
        boolean call = Phone.notifHasButtons();
        rrect(g, x + 1, y + 2, bw, bh, 11, 0x55000000, 0x55000000);
        rrect(g, x, y, bw, bh, 11, 0xF2343438, 0xF21C1C20);
        String icon = switch (Phone.notifKind) {
            case "message" -> "messages";
            case "facetime" -> "facetime";
            case "call" -> "phone";
            default -> "chess";
        };
        icon(g, icon, x + 17, y + 15, 16);
        float tw = call ? bw - 30 - 48 : bw - 36;
        text(g, Phone.notifTitle, x + 30, y + 6, 0xFFFFFFFF, 0.9f, false, tw);
        text(g, Phone.notifBody, x + 30, y + 17, 0xFFB8B8C0, 0.75f, false, tw);
        B_BODY[0] = x; B_BODY[1] = y; B_BODY[2] = bw; B_BODY[3] = bh;
        if (call) {
            float dx = x + bw - 44, ax = x + bw - 22, by = y + 6;
            circle(g, dx, by, 18, 0xFFFF3B30);
            g.fill((int) dx + 5, (int) by + 8, (int) dx + 13, (int) by + 10, 0xFFFFFFFF);
            circle(g, ax, by, 18, 0xFF30D158);
            if (Phone.notifKind.equals("chess")) {
                int[][] tick = {{4, 9}, {5, 10}, {6, 11}, {7, 10}, {8, 9}, {9, 8}, {10, 7}, {11, 6}};
                for (int[] t : tick) g.fill((int) ax + t[0], (int) by + t[1] - 1, (int) ax + t[0] + 2, (int) by + t[1] + 1, 0xFFFFFFFF);
            } else {
                rrect(g, ax + 4, by + 6, 7, 6, 1.5f, 0xFFFFFFFF, 0xFFFFFFFF);
                g.fill((int) ax + 11, (int) by + 7, (int) ax + 14, (int) by + 11, 0xFFFFFFFF);
            }
            B_DECLINE[0] = dx; B_DECLINE[1] = by; B_DECLINE[2] = 18; B_DECLINE[3] = 18;
            B_ACCEPT[0] = ax; B_ACCEPT[1] = by; B_ACCEPT[2] = 18; B_ACCEPT[3] = 18;
        }
    }

    /** Click on the banner while the cursor is free. @return true if the click was used. */
    static boolean bannerClick(double mx, double my) {
        if (!bannerOn || Phone.notifTicks <= 0) return false;
        if (Phone.notifHasButtons()) {
            if (inside(B_DECLINE, mx, my)) { Phone.declineNotification(); return true; }
            if (inside(B_ACCEPT, mx, my)) { Phone.acceptNotification(); return true; }
        }
        if (inside(B_BODY, mx, my)) {
            if (Phone.notifKind.equals("message")) Phone.acceptNotification();
            else if (!Phone.notifHasButtons()) Phone.notifTicks = 0;
            return true;
        }
        return false;
    }

    private static boolean inside(float[] r, double mx, double my) {
        return mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3];
    }
}
