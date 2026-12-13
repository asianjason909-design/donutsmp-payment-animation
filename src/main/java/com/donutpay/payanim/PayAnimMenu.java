package com.donutpay.payanim;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The PayAnim control room: every animation, its price range (change it with the < > buttons), a looping live preview,
 * a price map showing exactly what plays at each amount, and a "play full show" button. Everything is drawn by hand;
 * the vanilla Buttons below are invisible click targets only.
 */
public class PayAnimMenu extends Screen {
    private static int lastSelected = 6;

    private static final int NAME_X = 6, NAME_W = 94;
    private static final int MIN_X = 104, MAX_X = 174, CTRL_W = 66;
    private static final int PLAY_X = 244, PLAY_W = 24, ON_X = 270, ON_W = 24;

    private int selected = lastSelected;
    private final long openAt = System.currentTimeMillis();

    private HudOverlay.Show preview;
    private long toastStart;
    private int previewAnim = -1;
    private long previewEnd;

    private int lw, rowTop, rowH, rx, ry, rw, rh, barX, barW, barY;

    // tabs: 0 animations, 1 gamble, 2 leaderboard
    static final String[] TABS = {"ANIMATIONS", "GAMBLE", "LEADERBOARD"};
    static final int[] TAB_COL = {0x5AD8FF, 0xFF4FD8, 0xFFD700};
    private static int tab = 0;
    private long tabSince = System.currentTimeMillis();
    private int tabFrom = tab;
    private final List<Button> btns = new ArrayList<>();
    private final List<Integer> btnTab = new ArrayList<>();

    // gamble tab
    private static int gSel = 0;
    private GambleGames.Run gPrev;
    private boolean gPrevWin = true;
    private int gPrevGame = -1;
    private int gRowTop, gRowH;
    // leaderboard tab
    private long lbConfirmUntil;

    public PayAnimMenu() {
        super(Component.literal("PayAnim Control Room"));
        MenuAudio.openSound();
    }

    private long closingAt = -1;

    /** ESC / CLOSE: play the power-off animation, then really close. */
    @Override
    public void onClose() {
        if (closingAt >= 0) return;
        closingAt = System.currentTimeMillis();
        MenuAudio.closeSound();
    }

    private void finishClose() {
        if (closingAt == -2) return;
        closingAt = -2;
        super.onClose();
    }

    private double closeProgress() {
        return closingAt < 0 ? 0 : HudOverlay.clamp01((System.currentTimeMillis() - closingAt) / (double) CloseFx.DURATION);
    }

    /** Backup for the close: finish even if a frame was skipped. */
    public void tick() {
        if (closingAt >= 0 && closeProgress() >= 1) finishClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        if (closingAt == -2) return;
        if (closingAt < 0) {
            drawAll(g, mx, my, delta);
            return;
        }
        double p = closeProgress();
        if (p >= 1) {
            finishClose();
            return;
        }
        CloseFx.draw(g, this.width, this.height, p, () -> drawAll(g, -1, -1, delta));
    }

    static void open() {
        Minecraft mc = Minecraft.getInstance();
        mc.gui.setScreen(new PayAnimMenu());
    }

    // ================================================================ layout + click targets
    @Override
    protected void init() {
        MenuAudio.enter();
        int w = this.width, h = this.height;
        lw = Math.max(300, (int) (w * 0.62));
        rowTop = 50;
        rowH = Math.max(20, Math.min(30, (h - rowTop - 70) / AnimConfig.COUNT));
        rx = lw + 12;
        rw = Math.max(120, w - rx - 8);
        rh = (int) (rw * (double) h / w);
        ry = 50;
        barX = 10;
        barW = w - 20;
        barY = h - 46;
        btns.clear();
        btnTab.clear();
        for (int i = 0; i < AnimConfig.COUNT; i++) {
            final int idx = i;
            int y = rowTop + i * rowH;
            int bh = rowH - 2;
            hit(0, NAME_X, y, NAME_W, bh, () -> select(idx));
            hit(0, MIN_X, y, 12, bh, () -> change(idx, true, -1));
            hit(0, MIN_X + CTRL_W - 12, y, 12, bh, () -> change(idx, true, 1));
            hit(0, MAX_X, y, 12, bh, () -> change(idx, false, -1));
            hit(0, MAX_X + CTRL_W - 12, y, 12, bh, () -> change(idx, false, 1));
            hit(0, PLAY_X, y, PLAY_W, bh, () -> playFull(idx));
            hit(0, ON_X, y, ON_W, bh, () -> toggle(idx));
        }
        hit(0, w - 112, 8, 52, 16, this::resetAll);
        hit(-1, w - 56, 8, 48, 16, this::onClose);
        hit(0, rx, ry + rh + 60, rw, 16, () -> playFull(selected));

        // master switches (top right, every tab)
        hit(-1, w - 152, 24, 74, 12, this::toggleAnims);
        hit(-1, w - 74, 24, 66, 12, this::toggleGamble);

        // tab bar
        for (int i = 0; i < TABS.length; i++) {
            final int ti = i;
            hit(-1, 10 + i * 78, 24, 74, 12, () -> switchTab(ti));
        }

        // ---- gamble tab
        hit(1, 6, 44, 64, 14, this::toggleGamble);
        hit(1, 74, 44, 12, 14, () -> gMode(-1));
        hit(1, 182, 44, 12, 14, () -> gMode(1));
        hit(1, 198, 44, 72, 14, this::toggleBoost);
        hit(1, 6, 62, 64, 14, this::toggleOdds);
        hit(1, 74, 62, 12, 14, () -> gChance(-5));
        hit(1, 158, 62, 12, 14, () -> gChance(5));
        hit(1, 6, 80, 64, 14, this::toggleOthers);
        hit(1, 74, 80, 12, 14, () -> gFrom(-1));
        hit(1, 158, 80, 12, 14, () -> gFrom(1));
        hit(1, 174, 80, 12, 14, () -> gTo(-1));
        hit(1, 258, 80, 12, 14, () -> gTo(1));
        gRowTop = 100;
        gRowH = Math.max(13, Math.min(20, (h - gRowTop - 22) / GambleGames.COUNT));
        for (int i = 0; i < GambleGames.COUNT; i++) {
            final int gi = i;
            int y = gRowTop + i * gRowH;
            hit(1, 6, y, lw - 150, gRowH - 1, () -> gSelect(gi));
            hit(1, lw - 142, y, 12, gRowH - 1, () -> gAmount(gi, -1));
            hit(1, lw - 84, y, 12, gRowH - 1, () -> gAmount(gi, 1));
            hit(1, lw - 62, y, 26, gRowH - 1, () -> gToggle(gi));
            hit(1, lw - 33, y, 27, gRowH - 1, () -> gTry(gi, null));
        }
        int half = (rw - 4) / 2;
        hit(1, rx, ry + rh + 52, half, 16, () -> gTry(gSel, Boolean.TRUE));
        hit(1, rx + half + 4, ry + rh + 52, half, 16, () -> gTry(gSel, Boolean.FALSE));
        hit(1, rx, ry + rh + 72, rw, 16, () -> GamblePlayScreen.open(gSel));

        // ---- leaderboard tab
        hit(2, w - 96, h - 40, 88, 14, this::lbReset);
        applyTabs();
    }

    private void applyTabs() {
        for (int i = 0; i < btns.size(); i++) {
            int bt = btnTab.get(i);
            boolean v = bt < 0 || bt == tab;
            btns.get(i).visible = v;
            btns.get(i).active = v;
        }
    }

    private void switchTab(int t) {
        if (t == tab) return;
        tabFrom = tab;
        tab = t;
        tabSince = System.currentTimeMillis();
        applyTabs();
        HudOverlay.uiSound("swoosh_short", 1.2f + 0.1f * t, 0.6f);
        HudOverlay.vanillaSound("ui.button.click", 1.2f, 0.4f);
    }

    private void hit(int tabId, int x, int y, int bw, int bh, Runnable r) {
        Button b = Button.builder(Component.empty(), btn -> r.run()).bounds(x, y, bw, bh).build();
        this.addRenderableWidget(b);
        btns.add(b);
        btnTab.add(tabId);
    }

    // ================================================================ actions
    private void select(int i) {
        selected = i;
        lastSelected = i;
        previewAnim = -1;
        HudOverlay.uiSound("tick", 1.3f, 0.6f);
    }

    private void change(int i, boolean isMin, int dir) {
        if (isMin) AnimConfig.stepMin(i, dir);
        else AnimConfig.stepMax(i, dir);
        AnimConfig.save();
        if (i == selected) previewAnim = -1;
        HudOverlay.uiSound("tick", dir > 0 ? 1.5f : 1.1f, 0.6f);
    }

    private void toggle(int i) {
        AnimConfig.on[i] = !AnimConfig.on[i];
        AnimConfig.save();
        HudOverlay.uiSound("slot_stop", AnimConfig.on[i] ? 1.3f : 0.8f, 0.5f);
    }

    private void resetAll() {
        AnimConfig.reset();
        AnimConfig.save();
        previewAnim = -1;
        HudOverlay.uiSound("magic_chime", 1.2f, 0.5f);
    }

    private void playFull(int i) {
        String name = playerName();
        double amt = AnimConfig.min[i];
        this.onClose();
        if (AnimConfig.LEVEL[i] < 0) HudOverlay.toast(name, amt);
        else HudOverlay.start(name, amt, AnimConfig.LEVEL[i]);
    }

    private void toggleGamble() {
        GambleGames.enabled = !GambleGames.enabled;
        GambleGames.save();
        HudOverlay.uiSound("slot_stop", GambleGames.enabled ? 1.3f : 0.8f, 0.6f);
    }

    private void toggleAnims() {
        AnimConfig.master = !AnimConfig.master;
        AnimConfig.save();
        HudOverlay.uiSound("slot_stop", AnimConfig.master ? 1.3f : 0.8f, 0.6f);
        HudOverlay.vanillaSound(AnimConfig.master ? "block.beacon.activate" : "block.beacon.deactivate", 1.4f, 0.4f);
    }

    private void toggleOthers() {
        GambleGames.others = !GambleGames.others;
        GambleGames.save();
        HudOverlay.uiSound("slot_stop", GambleGames.others ? 1.3f : 0.8f, 0.6f);
    }

    private void gAmount(int i, int dir) {
        GambleGames.stepAmount(i, dir);
        GambleGames.save();
        HudOverlay.uiSound("tick", dir > 0 ? 1.5f : 1.1f, 0.6f);
        HudOverlay.vanillaSound("block.note_block.hat", dir > 0 ? 1.6f : 1.2f, 0.3f);
    }

    private void toggleOdds() {
        GambleGames.realOdds = !GambleGames.realOdds;
        GambleGames.save();
        HudOverlay.uiSound("slot_stop", GambleGames.realOdds ? 1.3f : 1.0f, 0.6f);
    }

    private void gTo(int dir) {
        int idx = Math.max(1, Math.min(AnimConfig.STEPS.length - 1, AnimConfig.nearestStep(GambleGames.maxAmount) + dir));
        GambleGames.maxAmount = AnimConfig.STEPS[idx];
        if (GambleGames.maxAmount < GambleGames.minAmount) GambleGames.minAmount = GambleGames.maxAmount;
        GambleGames.save();
        HudOverlay.uiSound("tick", dir > 0 ? 1.5f : 1.1f, 0.6f);
    }

    private void toggleBoost() {
        GambleGames.boost = !GambleGames.boost;
        GambleGames.save();
        HudOverlay.uiSound("slot_stop", GambleGames.boost ? 1.3f : 0.8f, 0.6f);
    }

    private void gMode(int dir) {
        int m = GambleGames.mode + dir;
        if (m < -1) m = GambleGames.COUNT - 1;
        if (m >= GambleGames.COUNT) m = -1;
        GambleGames.mode = m;
        GambleGames.save();
        HudOverlay.uiSound("tick", dir > 0 ? 1.5f : 1.1f, 0.6f);
    }

    private void gChance(int d) {
        GambleGames.winChance = Math.max(0, Math.min(100, GambleGames.winChance + d));
        GambleGames.save();
        HudOverlay.uiSound("tick", 0.8f + GambleGames.winChance / 100f, 0.6f);
    }

    private void gFrom(int dir) {
        int idx = Math.max(0, Math.min(AnimConfig.STEPS.length - 2, AnimConfig.nearestStep(GambleGames.minAmount) + dir));
        GambleGames.minAmount = AnimConfig.STEPS[idx];
        if (GambleGames.maxAmount < GambleGames.minAmount) GambleGames.maxAmount = GambleGames.minAmount;
        GambleGames.save();
        HudOverlay.uiSound("tick", dir > 0 ? 1.5f : 1.1f, 0.6f);
    }

    private void gSelect(int i) {
        gSel = i;
        gPrevGame = -1;
        HudOverlay.uiSound("tick", 1.3f, 0.6f);
    }

    private void gToggle(int i) {
        GambleGames.on[i] = !GambleGames.on[i];
        GambleGames.save();
        HudOverlay.uiSound("slot_stop", GambleGames.on[i] ? 1.3f : 0.8f, 0.5f);
    }

    private void gTry(int i, Boolean win) {
        String name = playerName();
        double amt = Math.max(GambleGames.minAmount, 1e7);
        this.onClose();
        GambleGames.startForced(i, name, amt, win);
    }

    private void lbReset() {
        long now = System.currentTimeMillis();
        if (now < lbConfirmUntil) {
            Leaderboard.reset();
            lbConfirmUntil = 0;
            tabSince = now;
            HudOverlay.uiSound("impact_hit", 0.8f, 0.6f);
        } else {
            lbConfirmUntil = now + 3000;
            HudOverlay.uiSound("alarm_beep", 1f, 0.5f);
        }
    }

    private static String playerName() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.getName().getString() : "Steve";
    }

    // ================================================================ rendering
    private void drawAll(GuiGraphicsExtractor g, int mx, int my, float delta) {
        long now = System.currentTimeMillis();
        double ot = now - openAt;
        int w = this.width, h = this.height;
        double[] share = new double[AnimConfig.COUNT];
        for (int i = 0; i < share.length; i++) share[i] = AnimConfig.shareOf(i);

        drawBackground(g, w, h, now);
        double tt = Math.min(ot, now - tabSince);
        if (tab == 0) {
            drawRows(g, mx, my, now, ot, share);
            drawPreview(g, w, h, mx, my, now, ot, share);
            drawPriceMap(g, w, h, now, ot);
        } else if (tab == 1) {
            drawGamble(g, w, h, mx, my, now, tt);
        } else {
            drawLeaderboard(g, w, h, mx, my, now, tt);
        }
        drawTitle(g, w, mx, my, now, ot);
        drawTabs(g, mx, my, now, ot);
        drawMasters(g, mx, my, now, HudOverlay.clamp01((ot - 600) / 300.0));
        double fa = HudOverlay.clamp01((ot - 1000) / 400.0);
        String foot = tab == 0 ? "ESC close | < > change a price range | chat: !payanim set <name> <min> <max>"
            : tab == 1 ? "PAY AMOUNT: that exact payment plays that game (e.g. $5M = slots) | WIN = animation, LOSE = small box"
            : "real payments only (tests don't count) | saved between sessions";
        txt(g, foot, 10, h - 9, 0x6B76A8, fa);
        drawBoot(g, w, h, ot);
    }

    // ------------------------------------------------ animated background: warp stars, synthwave grid, coins, scanlines
    private void drawBackground(GuiGraphicsExtractor g, int w, int h, long now) {
        int bands = 24;
        for (int i = 0; i < bands; i++) {
            double f = i / (double) (bands - 1);
            int c = HudOverlay.lerpRgb(0x04050F, 0x1B0C36, f);
            c = HudOverlay.lerpRgb(c, 0x0B2A4A, 0.25 + 0.25 * Math.sin(now / 2500.0 + f * 3));
            g.fill(0, h * i / bands, w, h * (i + 1) / bands + 1, HudOverlay.argb(c, 1.0));
        }
        double cx = w * 0.5, cy = h * 0.40;
        double maxR = Math.hypot(w, h) * 0.5;
        Random r = new Random(77);
        for (int i = 0; i < 110; i++) {
            double an = r.nextDouble() * Math.PI * 2;
            double sp = 0.12 + r.nextDouble() * 0.25;
            double ph = r.nextDouble();
            double f = ((now / 1000.0) * sp + ph) % 1.0;
            double rad = f * f * maxR;
            int sz = 1 + (int) (f * 2);
            for (int k = 0; k < 4; k++) {
                double rr = rad * (1 - k * 0.03);
                g.fill((int) (cx + Math.cos(an) * rr), (int) (cy + Math.sin(an) * rr * 0.7),
                    (int) (cx + Math.cos(an) * rr) + sz, (int) (cy + Math.sin(an) * rr * 0.7) + sz,
                    HudOverlay.argb(0xBFD8FF, f * 0.8 * (1 - k * 0.25)));
            }
        }
        int hy = (int) (h * 0.66);
        double scroll = (now / 1800.0) % 1.0;
        for (int j = 0; j < 9; j++) {
            double q = (j + scroll) / 9.0;
            int y = (int) (hy + (h - hy) * q * q);
            g.fill(0, y, w, y + 1, HudOverlay.argb(0x6A4BFF, 0.10 + 0.25 * q));
        }
        for (int k = -9; k <= 9; k++) {
            for (int s = 0; s < 14; s++) {
                double q = s / 14.0;
                int x = (int) (cx + k * w * 0.11 * q);
                int y = (int) (hy + (h - hy) * q);
                g.fill(x, y, x + 2, y + 2, HudOverlay.argb(0x6A4BFF, 0.10 + 0.2 * q));
            }
        }
        Random rc = new Random(5);
        for (int i = 0; i < 12; i++) {
            double x = w * (0.05 + 0.9 * rc.nextDouble()) + Math.sin(now / 900.0 + i) * 6;
            double sp = 0.03 + rc.nextDouble() * 0.05;
            double y = h - (((now / 1000.0) * sp + rc.nextDouble()) % 1.0) * (h + 20);
            g.fill((int) x, (int) y, (int) x + 5, (int) y + 5, HudOverlay.argb(0xB8860B, 0.5));
            g.fill((int) x + 1, (int) y + 1, (int) x + 4, (int) y + 4, HudOverlay.argb(0xFFD700, 0.5));
        }
        for (int y = 0; y < h; y += 3) g.fill(0, y, w, y + 1, HudOverlay.argb(0x000000, 0.10));
    }

    // ------------------------------------------------ neon panel with a light running around its border
    private void panel(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int col, long now, double a) {
        if (a <= 0.01) return;
        g.fill(x1, y1, x2, y2, HudOverlay.argb(0x070A18, 0.72 * a));
        double pulse = 0.55 + 0.25 * Math.sin(now / 400.0);
        g.fill(x1, y1, x2, y1 + 1, HudOverlay.argb(col, pulse * a));
        g.fill(x1, y2 - 1, x2, y2, HudOverlay.argb(col, pulse * a));
        g.fill(x1, y1, x1 + 1, y2, HudOverlay.argb(col, pulse * a));
        g.fill(x2 - 1, y1, x2, y2, HudOverlay.argb(col, pulse * a));
        int wd = x2 - x1, ht = y2 - y1;
        int per = 2 * (wd + ht);
        double pos = (now / 6.0) % per;
        for (int k = 0; k < 18; k++) {
            double d = (pos - k * 2 + per) % per;
            int px, py;
            if (d < wd) {
                px = x1 + (int) d;
                py = y1;
            } else if (d < wd + ht) {
                px = x2;
                py = y1 + (int) (d - wd);
            } else if (d < 2 * wd + ht) {
                px = x2 - (int) (d - wd - ht);
                py = y2;
            } else {
                px = x1;
                py = y2 - (int) (d - 2 * wd - ht);
            }
            g.fill(px - 1, py - 1, px + 2, py + 2, HudOverlay.argb(0xFFFFFF, a * (1 - k / 18.0)));
        }
    }

    // ------------------------------------------------ title (types itself out, glitches now and then) + top buttons
    private void drawTitle(GuiGraphicsExtractor g, int w, int mx, int my, long now, double ot) {
        String title = "PAY-ANIM CONTROL ROOM";
        int chars = (int) Math.max(0, Math.min(title.length(), (ot - 500) / 35.0));
        boolean cursor = ((now / 400) % 2 == 0) || chars < title.length();
        String shown = title.substring(0, chars) + (cursor ? "_" : "");
        long gl = now % 3300;
        if (gl < 120) {
            double ox = Math.sin(now * 0.9) * 2;
            scaledText(g, shown, 10 + ox + 1.5, 9, 1.6f, 0xFF3C5A, 0.7);
            scaledText(g, shown, 10 - ox - 1.5, 9, 1.6f, 0x3CF0FF, 0.7);
        }
        scaledText(g, shown, 10, 9, 1.6f, 0xFFFFFF, 1.0);
        double ba = HudOverlay.clamp01((ot - 700) / 300.0);
        if (tab == 0) drawBtn(g, mx, my, w - 112, 8, 52, 16, "RESET", 0xFFB347, ba, now);
        drawBtn(g, mx, my, w - 56, 8, 48, 16, "CLOSE", 0xFF6A6A, ba, now);
    }

    private void drawBtn(GuiGraphicsExtractor g, int mx, int my, int x, int y, int bw, int bh, String label, int col, double a, long now) {
        if (a <= 0.01) return;
        boolean hov = inside(mx, my, x, y, bw, bh);
        g.fill(x, y, x + bw, y + bh, HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, col, hov ? 0.35 : 0.12), 0.9 * a));
        g.fill(x, y, x + bw, y + 1, HudOverlay.argb(col, a));
        g.fill(x, y + bh - 1, x + bw, y + bh, HudOverlay.argb(col, a));
        g.fill(x, y, x + 1, y + bh, HudOverlay.argb(col, a));
        g.fill(x + bw - 1, y, x + bw, y + bh, HudOverlay.argb(col, a));
        if (hov) {
            int sx = x + (int) ((now / 6) % bw);
            g.fill(sx, y, Math.min(x + bw, sx + 6), y + bh, HudOverlay.argb(0xFFFFFF, 0.18));
        }
        txtC(g, label, x + bw / 2, y + (bh - 8) / 2 + 1, hov ? 0xFFFFFF : col, a);
    }

    // ------------------------------------------------ the list of animations
    private void drawRows(GuiGraphicsExtractor g, int mx, int my, long now, double ot, double[] share) {
        int n = AnimConfig.COUNT;
        panel(g, 3, 38, lw, rowTop + n * rowH + 2, 0x5AD8FF, now, HudOverlay.clamp01(ot / 400.0));
        for (int i = 0; i < n; i++) {
            double ra = HudOverlay.clamp01((ot - (500 + i * 90)) / 250.0);
            if (ra <= 0) continue;
            int y = rowTop + i * rowH;
            int bh = rowH - 2;
            int off = (int) (-20 * (1 - ra));
            int col = AnimConfig.COLORS[i];
            boolean sel = i == selected;
            boolean hov = inside(mx, my, NAME_X, y, ON_X + ON_W - NAME_X, bh);
            int bg = HudOverlay.lerpRgb(0x0C0F1E, col, sel ? 0.22 : (hov ? 0.12 : 0.04));
            g.fill(6 + off, y, lw - 6 + off, y + bh, HudOverlay.argb(bg, 0.75 * ra));
            double tag = sel ? 0.65 + 0.35 * Math.sin(now / 160.0) : 0.9;
            g.fill(6 + off, y, 9 + off, y + bh, HudOverlay.argb(col, ra * tag));
            if (sel) {
                for (int x = 6; x < lw - 6; x += 6) {
                    if (((x / 6) + (int) (now / 110)) % 2 == 0) {
                        g.fill(x + off, y, x + 3 + off, y + 1, HudOverlay.argb(col, ra));
                        g.fill(x + off, y + bh - 1, x + 3 + off, y + bh, HudOverlay.argb(col, ra));
                    }
                }
            }
            txt(g, AnimConfig.NAMES[i], 14 + off, y + 2, sel ? 0xFFFFFF : 0xC8D0E8, ra);

            String st;
            int sc;
            if (!AnimConfig.on[i]) {
                st = "DISABLED";
                sc = 0x7A7F99;
            } else if (share[i] <= 0.001) {
                st = "NEVER PLAYS";
                sc = 0xFF5A5A;
            } else if (share[i] < 0.999) {
                st = "PARTLY " + (int) (share[i] * 100) + "%";
                sc = 0xFFB347;
            } else {
                st = "ACTIVE";
                sc = 0x55FF88;
            }
            txt(g, st, 14 + off, y + 11, sc, ra * 0.9);

            control(g, mx, my, MIN_X + off, y, bh, AnimConfig.min[i], col, ra);
            control(g, mx, my, MAX_X + off, y, bh, AnimConfig.max[i], col, ra);

            boolean hp = inside(mx, my, PLAY_X, y, PLAY_W, bh);
            g.fill(PLAY_X + off, y, PLAY_X + PLAY_W + off, y + bh, HudOverlay.argb(HudOverlay.lerpRgb(0x141A33, col, hp ? 0.45 : 0.15), 0.9 * ra));
            txtC(g, "PLAY", PLAY_X + PLAY_W / 2 + off, y + (bh - 8) / 2, hp ? 0xFFFFFF : col, ra);

            boolean ho = inside(mx, my, ON_X, y, ON_W, bh);
            int oc = AnimConfig.on[i] ? 0x55FF88 : 0xFF5A5A;
            g.fill(ON_X + off, y, ON_X + ON_W + off, y + bh, HudOverlay.argb(HudOverlay.lerpRgb(0x141A33, oc, ho ? 0.45 : 0.2), 0.9 * ra));
            txtC(g, AnimConfig.on[i] ? "ON" : "OFF", ON_X + ON_W / 2 + off, y + (bh - 8) / 2, oc, ra);
        }
        if (!AnimConfig.master) {
            int y1 = rowTop, y2 = rowTop + n * rowH;
            for (int x = 6; x < lw - 6; x += 12) g.fill(x, y1, Math.min(lw - 6, x + 6), y2, HudOverlay.argb(0x000000, 0.35));
            int cy = (y1 + y2) / 2;
            g.fill(6, cy - 12, lw - 6, cy + 12, HudOverlay.argb(0x200008, 0.85));
            txtC(g, "PAY ANIMATIONS ARE OFF", lw / 2, cy - 8, 0xFF5A5A, 1.0);
            txtC(g, "turn them back on with ANIMS at the top", lw / 2, cy + 2, 0xC8A0A0, 0.9);
        }
        double ha = HudOverlay.clamp01((ot - 550) / 300.0);
        txt(g, "FROM", MIN_X + 22, 41, 0x6B76A8, ha);
        txt(g, "UP TO", MAX_X + 20, 41, 0x6B76A8, ha);
    }

    private void control(GuiGraphicsExtractor g, int mx, int my, int x, int y, int bh, double value, int col, double a) {
        g.fill(x, y, x + CTRL_W, y + bh, HudOverlay.argb(0x141A33, 0.85 * a));
        boolean hl = inside(mx, my, x, y, 12, bh);
        boolean hr = inside(mx, my, x + CTRL_W - 12, y, 12, bh);
        if (hl) g.fill(x, y, x + 12, y + bh, HudOverlay.argb(col, 0.25 * a));
        if (hr) g.fill(x + CTRL_W - 12, y, x + CTRL_W, y + bh, HudOverlay.argb(col, 0.25 * a));
        int ty = y + (bh - 8) / 2;
        txt(g, "<", x + 3, ty, hl ? 0xFFFFFF : col, a * (hl ? 1 : 0.75));
        txt(g, ">", x + CTRL_W - 9, ty, hr ? 0xFFFFFF : col, a * (hr ? 1 : 0.75));
        String s = value >= AnimConfig.INF / 10 ? "MAX" : PayParser.format(value);
        txtC(g, s, x + CTRL_W / 2, ty, 0xFFFFFF, a);
    }

    // ------------------------------------------------ live preview of the selected animation + details
    private void drawPreview(GuiGraphicsExtractor g, int w, int h, int mx, int my, long now, double ot, double[] share) {
        double pa = HudOverlay.clamp01((ot - 600) / 400.0);
        if (pa <= 0) return;
        int sel = selected;
        int col = AnimConfig.COLORS[sel];
        int lvl = AnimConfig.LEVEL[sel];
        long dur = lvl < 0 ? HudOverlay.toastDuration() : HudOverlay.durationOf(lvl);

        if (previewAnim != sel || now > previewEnd) {
            previewAnim = sel;
            toastStart = now;
            preview = lvl < 0 ? null : HudOverlay.newShow(playerName(), AnimConfig.min[sel], lvl);
            previewEnd = now + dur + 900;
        }

        // the show, scaled down into the frame (silent loop)
        double sc = rw / (double) w;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) rx, (float) ry);
        m.scale((float) sc, (float) sc);
        for (int i = 0; i < 12; i++) {
            g.fill(0, h * i / 12, w, h * (i + 1) / 12 + 1, HudOverlay.argb(HudOverlay.lerpRgb(0x172447, 0x0E1630, i / 11.0), 1.0));
        }
        if (lvl < 0) HudOverlay.drawToastPreview(g, playerName(), AnimConfig.min[sel], toastStart);
        else if (preview != null) HudOverlay.renderShow(g, preview);
        m.popMatrix();

        // mask anything that spilled over the edges, then the frame
        int mk = 14;
        g.fill(rx - mk, ry - mk, rx + rw + mk, ry, HudOverlay.argb(0x070A18, 0.97));
        g.fill(rx - mk, ry + rh, rx + rw + mk, ry + rh + mk, HudOverlay.argb(0x070A18, 0.97));
        g.fill(rx - mk, ry, rx, ry + rh, HudOverlay.argb(0x070A18, 0.97));
        g.fill(rx + rw, ry, rx + rw + mk, ry + rh, HudOverlay.argb(0x070A18, 0.97));
        panel(g, rx - 4, ry - 4, rx + rw + 4, ry + rh + 4, col, now, pa);

        // corner brackets that breathe in and out
        int br = 8 + (int) (2 * Math.sin(now / 250.0));
        int cx1 = rx - 4, cy1 = ry - 4, cx2 = rx + rw + 4, cy2 = ry + rh + 4;
        g.fill(cx1 - 2, cy1 - 2, cx1 - 2 + br, cy1 - 1, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx1 - 2, cy1 - 2, cx1 - 1, cy1 - 2 + br, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx2 + 2 - br, cy1 - 2, cx2 + 2, cy1 - 1, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx2 + 1, cy1 - 2, cx2 + 2, cy1 - 2 + br, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx1 - 2, cy2 + 1, cx1 - 2 + br, cy2 + 2, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx1 - 2, cy2 + 2 - br, cx1 - 1, cy2 + 2, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx2 + 2 - br, cy2 + 1, cx2 + 2, cy2 + 2, HudOverlay.argb(0xFFFFFF, pa));
        g.fill(cx2 + 1, cy2 + 2 - br, cx2 + 2, cy2 + 2, HudOverlay.argb(0xFFFFFF, pa));

        // REC light + time code
        long el = now - (lvl < 0 ? toastStart : (preview != null ? preview.start : now));
        if (((now / 500) % 2) == 0) g.fill(rx + 4, ry + 4, rx + 8, ry + 8, HudOverlay.argb(0xFF3030, pa));
        txt(g, "PREVIEW", rx + 11, ry + 3, 0xFFFFFF, pa * 0.8);
        String tc = String.format(Locale.ROOT, "%.1fs / %.1fs", Math.min(el, dur) / 1000.0, dur / 1000.0);
        txt(g, tc, rx + rw - this.font.width(tc) - 4, ry + rh - 11, 0xDDE6FF, pa * 0.8);

        // details
        int y0 = ry + rh + 8;
        txt(g, AnimConfig.NAMES[sel], rx, y0, col, pa);
        txt(g, "PLAYS FROM " + PayParser.format(AnimConfig.min[sel]) + " TO " + AnimConfig.fmt(AnimConfig.max[sel]), rx, y0 + 10, 0xFFFFFF, pa);
        String cues = lvl < 0 ? "layered by amount" : HudOverlay.cueCountOf(lvl) + " sound cues";
        txt(g, String.format(Locale.ROOT, "%.1f s  |  %s", dur / 1000.0, cues), rx, y0 + 20, 0x9FB4FF, pa);
        int ly = y0 + 30;
        for (String line : wrap(AnimConfig.DESC[sel], Math.max(16, rw / 6))) {
            txt(g, line, rx, ly, 0x8893C0, pa);
            ly += 10;
        }

        // big play button
        int by = ry + rh + 60;
        boolean hb = inside(mx, my, rx, by, rw, 16);
        g.fill(rx, by, rx + rw, by + 16, HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, col, hb ? 0.5 : 0.22), 0.92 * pa));
        for (int x = rx; x < rx + rw; x += 6) {
            if (((x - rx) / 6 + (int) (now / 100)) % 2 == 0) g.fill(x, by, x + 3, by + 1, HudOverlay.argb(col, pa));
        }
        txtC(g, "PLAY FULL SHOW + SOUND", rx + rw / 2, by + 4, hb ? 0xFFFFFF : col, pa);
    }

    // ------------------------------------------------ price map: what plays at every amount, plus a scanning probe
    private void drawPriceMap(GuiGraphicsExtractor g, int w, int h, long now, double ot) {
        double a = HudOverlay.clamp01((ot - 900) / 400.0);
        if (a <= 0.01) return;
        txt(g, "PRICE MAP  $1M -> $1T (log scale)", barX, barY - 12, 0x9FB4FF, a);
        g.fill(barX - 2, barY - 2, barX + barW + 2, barY + 14, HudOverlay.argb(0x070A18, 0.85 * a));
        for (int px = 0; px < barW; px += 2) {
            double frac = (px + 1) / (double) barW;
            double amt = Math.pow(10, 6 + frac * 6);
            int win = AnimConfig.pick(amt);
            int c = win < 0 ? 0x1A1F36 : AnimConfig.COLORS[win];
            double al = win < 0 ? 0.9 : (win == selected ? 0.95 : 0.55) * (0.85 + 0.15 * Math.sin(now / 300.0 + px * 0.05));
            g.fill(barX + px, barY, barX + px + 2, barY + 12, HudOverlay.argb(c, al * a));
            if (win == selected && ((px / 2 + (int) (now / 90)) % 3) == 0) {
                g.fill(barX + px, barY - 1, barX + px + 2, barY, HudOverlay.argb(0xFFFFFF, a));
                g.fill(barX + px, barY + 12, barX + px + 2, barY + 13, HudOverlay.argb(0xFFFFFF, a));
            }
        }
        String[] lab = {"$1M", "$10M", "$100M", "$1B", "$10B", "$100B", "$1T"};
        for (int k = 0; k <= 6; k++) {
            int x = barX + (int) (k / 6.0 * barW);
            g.fill(x, barY + 12, x + 1, barY + 16, HudOverlay.argb(0xFFFFFF, 0.7 * a));
            txtC(g, lab[k], Math.max(barX + 12, Math.min(barX + barW - 12, x)), barY + 17, 0xAEB9E6, a);
        }
        double pf = 0.5 + 0.5 * Math.sin(now / 2200.0 - Math.PI / 2);
        int ppx = barX + (int) (pf * barW);
        double pamt = Math.pow(10, 6 + pf * 6);
        int win = AnimConfig.pick(pamt);
        g.fill(ppx, barY - 5, ppx + 1, barY + 17, HudOverlay.argb(0xFFFFFF, 0.9 * a));
        g.fill(ppx - 2, barY - 5, ppx + 3, barY - 3, HudOverlay.argb(0xFFFFFF, a));
        String pl = PayParser.format(pamt) + " -> " + (win < 0 ? "nothing" : AnimConfig.NAMES[win]);
        int tx = Math.max(barX, Math.min(barX + barW - this.font.width(pl), ppx - this.font.width(pl) / 2));
        txt(g, pl, tx, barY + 28, win < 0 ? 0x7A7F99 : AnimConfig.COLORS[win], a);
    }

    // ------------------------------------------------ boot sequence: a CRT-style line that opens into the screen
    private void drawBoot(GuiGraphicsExtractor g, int w, int h, double ot) {
        if (ot >= 900) return;
        if (ot < 250) {
            g.fill(0, 0, w, h, HudOverlay.argb(0x000000, 1.0));
            double lw2 = w * HudOverlay.clamp01(ot / 200.0);
            g.fill((int) (w / 2 - lw2 / 2), h / 2 - 1, (int) (w / 2 + lw2 / 2), h / 2 + 1, HudOverlay.argb(0xBFE6FF, 1.0));
        } else {
            double p = HudOverlay.easeInOut((ot - 250) / 450.0);
            int bar = (int) (h * 0.5 * (1 - p));
            g.fill(0, 0, w, bar, HudOverlay.argb(0x000000, 1.0));
            g.fill(0, h - bar, w, h, HudOverlay.argb(0x000000, 1.0));
            g.fill(0, bar - 1, w, bar + 1, HudOverlay.argb(0xBFE6FF, 0.9 * (1 - p)));
            g.fill(0, h - bar - 1, w, h - bar + 1, HudOverlay.argb(0xBFE6FF, 0.9 * (1 - p)));
            if (ot > 700 && ((int) (ot / 40)) % 2 == 0) g.fill(0, 0, w, h, HudOverlay.argb(0xFFFFFF, 0.08 * (1 - (ot - 700) / 200.0)));
        }
    }


    // ------------------------------------------------ tab bar with a sliding glow under the active tab
    private void drawTabs(GuiGraphicsExtractor g, int mx, int my, long now, double ot) {
        double a = HudOverlay.clamp01((ot - 600) / 300.0);
        if (a <= 0.01) return;
        double e = HudOverlay.easeInOut((now - tabSince) / 260.0);
        double ix = 10 + (tabFrom + (tab - tabFrom) * e) * 78;
        int icol = HudOverlay.lerpRgb(TAB_COL[tabFrom], TAB_COL[tab], e);
        g.fill((int) ix, 24, (int) ix + 74, 36, HudOverlay.argb(icol, 0.22 * a));
        g.fill((int) ix, 35, (int) ix + 74, 37, HudOverlay.argb(icol, a));
        for (int i = 0; i < TABS.length; i++) {
            int x = 10 + i * 78;
            boolean sel = i == tab;
            boolean hov = inside(mx, my, x, 24, 74, 12);
            if (!sel) g.fill(x, 24, x + 74, 36, HudOverlay.argb(0x0C0F1E, (hov ? 0.85 : 0.6) * a));
            g.fill(x, 24, x + 74, 25, HudOverlay.argb(TAB_COL[i], (sel ? 0.9 : 0.35) * a));
            txtC(g, TABS[i], x + 37, 26, sel ? 0xFFFFFF : (hov ? TAB_COL[i] : 0x8893C0), a);
            if (sel) {
                int sx = x + (int) ((now / 7) % 74);
                g.fill(sx, 24, Math.min(x + 74, sx + 5), 25, HudOverlay.argb(0xFFFFFF, a));
            }
        }
    }

    private void drawMasters(GuiGraphicsExtractor g, int mx, int my, long now, double a) {
        int w = this.width;
        toggleBox(g, mx, my, w - 152, 24, 74, 12, AnimConfig.master ? "ANIMS ON" : "ANIMS OFF", AnimConfig.master, a);
        toggleBox(g, mx, my, w - 74, 24, 66, 12, GambleGames.enabled ? "GAMBLE ON" : "GAMBLE OFF", GambleGames.enabled, a);
        if (!AnimConfig.master && ((now / 400) % 2) == 0) g.fill(w - 152, 24, w - 150, 36, HudOverlay.argb(0xFF5A5A, a));
        if (!GambleGames.enabled && ((now / 400) % 2) == 0) g.fill(w - 74, 24, w - 72, 36, HudOverlay.argb(0xFF5A5A, a));
    }

    private void toggleBox(GuiGraphicsExtractor g, int mx, int my, int x, int y, int bw, int bh, String label, boolean onState, double a) {
        boolean hov = inside(mx, my, x, y, bw, bh);
        int c = onState ? 0x55FF88 : 0xFF5A5A;
        g.fill(x, y, x + bw, y + bh, HudOverlay.argb(HudOverlay.lerpRgb(0x141A33, c, hov ? 0.45 : 0.2), 0.9 * a));
        g.fill(x, y + bh - 1, x + bw, y + bh, HudOverlay.argb(c, a));
        txtC(g, label, x + bw / 2, y + (bh - 8) / 2 + 1, hov ? 0xFFFFFF : c, a);
    }

    private void arrowBox(GuiGraphicsExtractor g, int mx, int my, int x, int y, int bw, int bh, String label, int col, double a) {
        g.fill(x, y, x + bw, y + bh, HudOverlay.argb(0x141A33, 0.9 * a));
        boolean hl = inside(mx, my, x, y, 12, bh);
        boolean hr = inside(mx, my, x + bw - 12, y, 12, bh);
        if (hl) g.fill(x, y, x + 12, y + bh, HudOverlay.argb(col, 0.3 * a));
        if (hr) g.fill(x + bw - 12, y, x + bw, y + bh, HudOverlay.argb(col, 0.3 * a));
        int ty = y + (bh - 8) / 2 + 1;
        txt(g, "<", x + 3, ty, hl ? 0xFFFFFF : col, a);
        txt(g, ">", x + bw - 9, ty, hr ? 0xFFFFFF : col, a);
        txtC(g, label, x + bw / 2, ty, 0xFFFFFF, a);
        g.fill(x, y + bh - 1, x + bw, y + bh, HudOverlay.argb(col, 0.7 * a));
    }

    // ================================================================ GAMBLE tab
    private void drawGamble(GuiGraphicsExtractor g, int w, int h, int mx, int my, long now, double tt) {
        double a = HudOverlay.clamp01(tt / 300.0);
        int n = GambleGames.COUNT;
        int pink = TAB_COL[1];
        panel(g, 3, 40, lw, gRowTop + n * gRowH + 3, pink, now, a);

        // settings
        toggleBox(g, mx, my, 6, 44, 64, 14, GambleGames.enabled ? "GAMBLE ON" : "GAMBLE OFF", GambleGames.enabled, a);
        String mode = GambleGames.mode < 0 ? "RANDOM GAME" : GambleGames.NAMES[GambleGames.mode];
        arrowBox(g, mx, my, 74, 44, 120, 14, mode, pink, a);
        toggleBox(g, mx, my, 198, 44, 72, 14, GambleGames.boost ? "WIN BOOST ON" : "WIN BOOST OFF", GambleGames.boost, a);
        toggleBox(g, mx, my, 6, 62, 64, 14, GambleGames.realOdds ? "REAL ODDS" : "FIXED ODDS", true, a);
        double fa2 = GambleGames.realOdds ? 0.35 * a : a;
        arrowBox(g, mx, my, 74, 62, 96, 14, "WIN " + GambleGames.winChance + "%", 0x55FF88, fa2);
        int barW2 = 96 - 24;
        g.fill(86, 74, 86 + barW2, 75, HudOverlay.argb(0x3A1020, fa2));
        g.fill(86, 74, 86 + barW2 * GambleGames.winChance / 100, 75, HudOverlay.argb(0x55FF88, fa2));
        txt(g, GambleGames.realOdds ? "the game decides" : "you set the chance", 176, 65, 0x8893C0, a);
        toggleBox(g, mx, my, 6, 80, 64, 14, GambleGames.others ? "OTHERS: YES" : "OTHERS: NO", GambleGames.others, a);
        double oa = GambleGames.others ? a : 0.35 * a;
        arrowBox(g, mx, my, 74, 80, 96, 14, "FROM " + PayParser.format(GambleGames.minAmount), 0xFFD700, oa);
        String toTxt = GambleGames.maxAmount >= AnimConfig.INF / 10 ? "TO: NO LIMIT" : "TO " + PayParser.format(GambleGames.maxAmount);
        arrowBox(g, mx, my, 174, 80, 96, 14, toTxt, 0xFFD700, oa);
        if (lw > 330) txt(g, GambleGames.others ? "other amounts: random game" : "only set amounts gamble", 276, 83, 0x8893C0, a);
        txt(g, "PAY AMOUNT", lw - 135, gRowTop - 9, 0xFFD700, a * 0.8);

        // game list
        for (int i = 0; i < n; i++) {
            double ra = HudOverlay.clamp01((tt - (150 + i * 45)) / 220.0);
            if (ra <= 0) continue;
            int y = gRowTop + i * gRowH;
            int bh = gRowH - 1;
            int off = (int) (-16 * (1 - ra));
            int col = GambleGames.COLORS[i];
            boolean sel = i == gSel;
            boolean hov = inside(mx, my, 6, y, lw - 12, bh);
            boolean forced = GambleGames.mode == i;
            boolean dim = !GambleGames.on[i] || (GambleGames.mode >= 0 && !forced);
            int bg = HudOverlay.lerpRgb(0x0C0F1E, col, sel ? 0.24 : (hov ? 0.12 : 0.04));
            g.fill(6 + off, y, lw - 6 + off, y + bh, HudOverlay.argb(bg, 0.8 * ra));
            g.fill(6 + off, y, 9 + off, y + bh, HudOverlay.argb(col, ra * (sel ? 0.65 + 0.35 * Math.sin(now / 160.0) : 0.9)));
            if (sel) {
                for (int x = 6; x < lw - 6; x += 6) {
                    if (((x / 6) + (int) (now / 110)) % 2 == 0) g.fill(x + off, y, x + 3 + off, y + 1, HudOverlay.argb(col, ra));
                }
            }
            int ty = y + (bh - 8) / 2 + 1;
            txt(g, (i + 1 < 10 ? " " : "") + (i + 1) + ".", 12 + off, ty, 0x6B76A8, ra);
            txt(g, GambleGames.NAMES[i], 30 + off, ty, dim ? 0x6B708A : (sel ? 0xFFFFFF : 0xC8D0E8), ra);
            if (forced) txt(g, "ALWAYS", 30 + off + this.font.width(GambleGames.NAMES[i]) + 6, ty, 0xFFD700, ra * (0.6 + 0.4 * Math.sin(now / 200.0)));
            String pct = GambleGames.chancePct(i) + "%";
            txt(g, pct, lw - 146 - this.font.width(pct) + off, ty, GambleGames.realOdds ? 0x9FB4FF : 0x55FF88, ra * 0.9);
            boolean set = GambleGames.gMin[i] > 0;
            int ax = lw - 142 + off;
            g.fill(ax, y, ax + 70, y + bh, HudOverlay.argb(set ? HudOverlay.lerpRgb(0x141A33, 0xFFD700, 0.18) : 0x141A33, 0.9 * ra));
            boolean hl = inside(mx, my, lw - 142, y, 12, bh), hr = inside(mx, my, lw - 84, y, 12, bh);
            if (hl) g.fill(ax, y, ax + 12, y + bh, HudOverlay.argb(0xFFD700, 0.3 * ra));
            if (hr) g.fill(ax + 58, y, ax + 70, y + bh, HudOverlay.argb(0xFFD700, 0.3 * ra));
            txt(g, "<", ax + 3, ty, hl ? 0xFFFFFF : 0xFFD700, ra);
            txt(g, ">", ax + 61, ty, hr ? 0xFFFFFF : 0xFFD700, ra);
            String at = GambleGames.amountText(i);
            txtC(g, at, ax + 35, ty, set ? 0xFFE08A : 0x6B76A8, ra);
            if (set && ((now / 600) % 2) == 0) g.fill(ax, y + bh - 1, ax + 70, y + bh, HudOverlay.argb(0xFFD700, ra));
            boolean ho = inside(mx, my, lw - 62, y, 26, bh);
            int oc = GambleGames.on[i] ? 0x55FF88 : 0xFF5A5A;
            g.fill(lw - 62 + off, y, lw - 36 + off, y + bh, HudOverlay.argb(HudOverlay.lerpRgb(0x141A33, oc, ho ? 0.45 : 0.2), 0.9 * ra));
            txtC(g, GambleGames.on[i] ? "ON" : "OFF", lw - 49 + off, ty, oc, ra);
            boolean hp = inside(mx, my, lw - 33, y, 27, bh);
            g.fill(lw - 33 + off, y, lw - 6 + off, y + bh, HudOverlay.argb(HudOverlay.lerpRgb(0x141A33, col, hp ? 0.45 : 0.15), 0.9 * ra));
            txtC(g, "TRY", lw - 19 + off, ty, hp ? 0xFFFFFF : col, ra);
        }

        // live preview of the selected game (alternates WIN and LOSE)
        double pa = HudOverlay.clamp01((tt - 200) / 350.0);
        if (pa <= 0) return;
        int col = GambleGames.COLORS[gSel];
        if (gPrevGame != gSel || gPrev == null || now - gPrev.start > GambleGames.TOTAL + 700) {
            if (gPrevGame == gSel) gPrevWin = !gPrevWin;
            else gPrevWin = true;
            gPrevGame = gSel;
            gPrev = GambleGames.preview(gSel, playerName(), Math.max(GambleGames.minAmount, 1e7), gPrevWin);
        }
        double sc = rw / (double) w;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) rx, (float) ry);
        m.scale((float) sc, (float) sc);
        for (int i = 0; i < 12; i++) {
            g.fill(0, h * i / 12, w, h * (i + 1) / 12 + 1, HudOverlay.argb(HudOverlay.lerpRgb(0x2A1240, 0x0E1630, i / 11.0), 1.0));
        }
        GambleGames.render(g, gPrev, w, h, now);
        m.popMatrix();
        int mk = 14;
        g.fill(rx - mk, ry - mk, rx + rw + mk, ry, HudOverlay.argb(0x070A18, 0.97));
        g.fill(rx - mk, ry + rh, rx + rw + mk, ry + rh + mk, HudOverlay.argb(0x070A18, 0.97));
        g.fill(rx - mk, ry, rx, ry + rh, HudOverlay.argb(0x070A18, 0.97));
        g.fill(rx + rw, ry, rx + rw + mk, ry + rh, HudOverlay.argb(0x070A18, 0.97));
        panel(g, rx - 4, ry - 4, rx + rw + 4, ry + rh + 4, col, now, pa);
        if (((now / 500) % 2) == 0) g.fill(rx + 4, ry + 4, rx + 8, ry + 8, HudOverlay.argb(0xFF3030, pa));
        txt(g, "PREVIEW: " + (gPrevWin ? "WIN" : "LOSE"), rx + 11, ry + 3, gPrevWin ? 0x55FF88 : 0xFF6A6A, pa * 0.9);
        if (!GambleGames.enabled) {
            for (int x = 0; x < rw; x += 10) {
                g.fill(rx + x, ry + rh / 2 - 8, rx + Math.min(rw, x + 5), ry + rh / 2 + 8, HudOverlay.argb(0x000000, 0.5 * pa));
            }
            txtC(g, "GAMBLE IS OFF", rx + rw / 2, ry + rh / 2 - 4, 0xFF5A5A, pa);
        }

        int y0 = ry + rh + 8;
        txt(g, GambleGames.NAMES[gSel], rx, y0, col, pa);
        int ly = y0 + 10;
        for (String line : wrap(GambleGames.DESC[gSel], Math.max(16, rw / 6))) {
            txt(g, line, rx, ly, 0x8893C0, pa);
            ly += 10;
        }
        int by = ry + rh + 52;
        int half = (rw - 4) / 2;
        boolean hw = inside(mx, my, rx, by, half, 16);
        boolean hl = inside(mx, my, rx + half + 4, by, half, 16);
        g.fill(rx, by, rx + half, by + 16, HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, 0x55FF88, hw ? 0.5 : 0.22), 0.92 * pa));
        g.fill(rx + half + 4, by, rx + rw, by + 16, HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, 0xFF5A5A, hl ? 0.5 : 0.22), 0.92 * pa));
        txtC(g, "TEST WIN", rx + half / 2, by + 4, hw ? 0xFFFFFF : 0x55FF88, pa);
        txtC(g, "TEST LOSE", rx + half + 4 + half / 2, by + 4, hl ? 0xFFFFFF : 0xFF5A5A, pa);
        int py2 = by + 20;
        boolean hpl = inside(mx, my, rx, py2, rw, 16);
        g.fill(rx, py2, rx + rw, py2 + 16, HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, 0xFFD700, hpl ? 0.55 : 0.25 + 0.1 * Math.sin(now / 200.0)), 0.95 * pa));
        for (int x = rx; x < rx + rw; x += 6) {
            if (((x - rx) / 6 + (int) (now / 90)) % 2 == 0) g.fill(x, py2, x + 3, py2 + 1, HudOverlay.argb(0xFFD700, pa));
        }
        txtC(g, "PLAY IT YOURSELF", rx + rw / 2, py2 + 4, hpl ? 0xFFFFFF : 0xFFD700, pa);
    }

    // ================================================================ LEADERBOARD tab
    private void drawLeaderboard(GuiGraphicsExtractor g, int w, int h, int mx, int my, long now, double tt) {
        double a = HudOverlay.clamp01(tt / 300.0);
        int gold = TAB_COL[2];
        List<Leaderboard.Stat> top = Leaderboard.top(5);
        int px1 = 6, px2 = lw, top0 = 42, bottom = h - 22;
        panel(g, 3, 40, lw, h - 20, gold, now, a);
        double areaH = bottom - top0;

        // sweeping spotlights
        for (int k = 0; k < 2; k++) {
            double bx = k == 0 ? px1 + 10 : px2 - 10;
            double ang = Math.PI / 2 + (k == 0 ? -1 : 1) * (0.35 + 0.25 * Math.sin(now / 900.0 + k * 2));
            for (double rr = 0; rr < areaH; rr += 6) {
                int bs = (int) (3 + rr * 0.12);
                double x = bx + Math.cos(ang) * rr, y = top0 + Math.sin(ang) * rr;
                g.fill((int) x - bs / 2, (int) y, (int) x + bs / 2, (int) y + 6, HudOverlay.argb(0xFFF3C0, 0.05 * a));
            }
        }

        double[] cxF = {0.5, 0.2, 0.8};
        double[] hF = {0.34, 0.25, 0.18};
        int[] colC = {0xFFD700, 0xC8CDD8, 0xCD7F32};
        long[] delay = {500, 250, 0};
        double cw = (px2 - px1) * 0.26;
        String[] place = {"1", "2", "3"};
        for (int p = 0; p < 3; p++) {
            double rise = HudOverlay.easeOutBack(HudOverlay.clamp01((tt - delay[p]) / 600.0));
            double ch = areaH * hF[p] * Math.max(0, rise);
            double cx = px1 + (px2 - px1) * cxF[p];
            int x1 = (int) (cx - cw / 2), x2 = (int) (cx + cw / 2);
            int yb = bottom, yt = (int) (bottom - ch);
            g.fill(x1, yt, x2, yb, HudOverlay.argb(HudOverlay.lerpRgb(colC[p], 0x000000, 0.35), a));
            g.fill(x1, yt, x2, yt + 3, HudOverlay.argb(colC[p], a));
            g.fill(x1 + 2, yt + 3, x1 + 5, yb, HudOverlay.argb(0xFFFFFF, 0.15 * a));
            if (ch > 16) HudOverlay.centered(g, this.font, place[p], cx, yt + Math.min(ch * 0.5, 22), (float) Math.min(3.0, ch / 14.0), HudOverlay.argb(colC[p], a));

            Leaderboard.Stat s = p < top.size() ? top.get(p) : null;
            double pop = HudOverlay.easeOutBack(HudOverlay.clamp01((tt - delay[p] - 450) / 400.0));
            if (pop <= 0.01) continue;
            int fs = (int) (Math.min(cw * 0.42, areaH * 0.2) * pop);
            double bob = p == 0 ? Math.sin(now / 300.0) * 2 : 0;
            int fy = (int) (yt - fs - 30 + bob);
            if (s != null) {
                g.fill((int) cx - fs / 2 - 2, fy - 2, (int) cx + fs / 2 + 2, fy + fs + 2, HudOverlay.argb(colC[p], a));
                HudOverlay.face(g, this.font, s.name, (int) cx - fs / 2, fy, fs, a, 0x070A18);
                if (p == 0) {
                    HudOverlay.drawCrown(g, (int) cx, (int) (fy - 3 + Math.sin(now / 250.0) * 2), (int) (fs * 0.9), (int) (fs * 0.5), a);
                }
                String nm = s.name;
                float ns = (float) Math.min(1.0, (cw + 20) / Math.max(1, this.font.width(nm)));
                HudOverlay.centered(g, this.font, nm, cx, yt - 23, ns, HudOverlay.argb(0xFFFFFF, a));
                HudOverlay.centered(g, this.font, PayParser.format(s.total), cx, yt - 12, p == 0 ? 1.3f : 1.1f, HudOverlay.argb(colC[p], a));
            } else {
                g.fill((int) cx - fs / 2, fy, (int) cx + fs / 2, fy + fs, HudOverlay.argb(0x1A1F36, 0.8 * a));
                HudOverlay.centered(g, this.font, "?", cx, fy + fs / 2.0, (float) Math.max(1, fs / 12.0), HudOverlay.argb(0x6B76A8, a));
                HudOverlay.centered(g, this.font, "---", cx, yt - 12, 1.0f, HudOverlay.argb(0x6B76A8, a));
            }
        }
        // confetti over first place
        if (!top.isEmpty()) {
            Random q = new Random(11);
            double cx = px1 + (px2 - px1) * 0.5;
            for (int i = 0; i < 26; i++) {
                double x = cx + (q.nextDouble() - 0.5) * cw * 1.8 + Math.sin(now / 500.0 + i) * 6;
                double sp = 0.05 + q.nextDouble() * 0.08;
                double y = top0 + ((now / 1000.0 * sp + q.nextDouble()) % 1.0) * areaH * 0.7;
                g.fill((int) x, (int) y, (int) x + 2, (int) y + 3, HudOverlay.argb(HudOverlay.hsv(q.nextFloat(), 0.6f, 1f), 0.8 * a));
            }
        } else {
            double ea = HudOverlay.clamp01((tt - 700) / 400.0);
            HudOverlay.centered(g, this.font, "NO PAYMENTS YET", px1 + (px2 - px1) / 2.0, top0 + areaH * 0.22, 2.0f, HudOverlay.argb(0xFFD700, ea * (0.7 + 0.3 * Math.sin(now / 300.0))));
            txtC(g, "when someone pays you, they show up here", px1 + (px2 - px1) / 2, (int) (top0 + areaH * 0.22) + 14, 0x8893C0, ea);
        }

        // right side: 4th + 5th, then stats
        int rx1 = lw + 8, rx2 = w - 6;
        int rpw = rx2 - rx1;
        panel(g, rx1, 40, rx2, h - 46, gold, now, a);
        txt(g, "RUNNERS-UP", rx1 + 6, 45, gold, a);
        for (int p = 3; p < 5; p++) {
            double ra = HudOverlay.clamp01((tt - (700 + (p - 3) * 150)) / 300.0);
            int y = 58 + (p - 3) * 26;
            int off = (int) (20 * (1 - ra));
            g.fill(rx1 + 4 + off, y, rx2 - 4 + off, y + 22, HudOverlay.argb(0x0C0F1E, 0.85 * ra));
            txt(g, "#" + (p + 1), rx1 + 8 + off, y + 7, 0x8893C0, ra);
            Leaderboard.Stat s = p < top.size() ? top.get(p) : null;
            if (s != null) {
                HudOverlay.face(g, this.font, s.name, rx1 + 24 + off, y + 3, 16, ra, 0x0C0F1E);
                txt(g, s.name, rx1 + 44 + off, y + 3, 0xFFFFFF, ra);
                txt(g, s.count + (s.count == 1 ? " payment" : " payments"), rx1 + 44 + off, y + 12, 0x6B76A8, ra);
                String tot = PayParser.format(s.total);
                txt(g, tot, rx2 - 8 - this.font.width(tot) + off, y + 7, 0x55FF88, ra);
            } else {
                txt(g, "---", rx1 + 44 + off, y + 7, 0x6B76A8, ra);
            }
        }
        double best = 0;
        String bestBy = "---";
        for (Leaderboard.Stat s : Leaderboard.top(100000)) {
            if (s.best > best) {
                best = s.best;
                bestBy = s.name;
            }
        }
        int sy = 118;
        double sa = HudOverlay.clamp01((tt - 1000) / 400.0);
        txt(g, "STATS", rx1 + 6, sy, gold, sa);
        String[][] rows = {
            {"TOTAL RECEIVED", PayParser.format(Leaderboard.grandTotal())},
            {"PAYMENTS", String.valueOf(Leaderboard.payments())},
            {"UNIQUE PAYERS", String.valueOf(Leaderboard.payers())},
            {"BIGGEST", best > 0 ? PayParser.format(best) : "---"},
            {"BY", bestBy}
        };
        for (int i = 0; i < rows.length; i++) {
            int y = sy + 12 + i * 11;
            if (y > h - 60) break;
            txt(g, rows[i][0], rx1 + 6, y, 0x8893C0, sa);
            String v = rows[i][1];
            if (this.font.width(v) > rpw / 2) v = v.substring(0, Math.min(v.length(), 10));
            txt(g, v, rx2 - 6 - this.font.width(v), y, 0xFFFFFF, sa);
        }
        boolean confirm = now < lbConfirmUntil;
        boolean hov = inside(mx, my, w - 96, h - 40, 88, 14);
        int bc = confirm ? 0xFF3030 : 0xFFB347;
        g.fill(w - 96, h - 40, w - 8, h - 26, HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, bc, hov || confirm ? 0.45 : 0.18), 0.9 * a));
        txtC(g, confirm ? "CLICK AGAIN!" : "RESET BOARD", w - 52, h - 37, hov || confirm ? 0xFFFFFF : bc, a);
    }

    // ================================================================ small helpers
    /** Don't pause singleplayer while the menu is open (a paused game also pauses the sounds). */
    public boolean isPauseScreen() {
        return false;
    }

    private static boolean inside(int mx, int my, int x, int y, int bw, int bh) {
        return mx >= x && mx < x + bw && my >= y && my < y + bh;
    }

    private void txt(GuiGraphicsExtractor g, String s, int x, int y, int rgb, double a) {
        if (a < 0.06) return;
        g.text(this.font, s, x, y, HudOverlay.argb(rgb, a), true);
    }

    private void txtC(GuiGraphicsExtractor g, String s, int cx, int y, int rgb, double a) {
        txt(g, s, cx - this.font.width(s) / 2, y, rgb, a);
    }

    private void scaledText(GuiGraphicsExtractor g, String s, double x, double y, float sc, int rgb, double a) {
        if (a < 0.06) return;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) x, (float) y);
        m.scale(sc, sc);
        g.text(this.font, s, 0, 0, HudOverlay.argb(rgb, a), true);
        m.popMatrix();
    }

    private static List<String> wrap(String text, int maxChars) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ")) {
            if (cur.length() > 0 && cur.length() + 1 + word.length() > maxChars) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(word);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }
}
