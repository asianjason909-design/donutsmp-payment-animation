package com.donutpay.payanim;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * PLAY IT YOURSELF: play any gamble game with play money. You make the moves:
 * pick heads/tails, a roulette colour, a horse, the box with the coin, when to cash out in Crash,
 * which scratch tiles to scratch, and pull the slot lever. Real odds (or your fixed win chance) decide the rest.
 */
public class GamblePlayScreen extends Screen {
    private enum Phase { IDLE, RUN, DONE }

    private record Btn(int x, int y, int w, int h, Supplier<String> label, int col, BooleanSupplier show, Runnable act, Button widget) {}

    private static final Random RNG = new Random();
    private static int betIdx = 2;
    private static int wins, losses;
    private static double bestWin;

    private int game;
    private GambleGames.Run run;
    private Phase phase = Phase.IDLE;
    private boolean settled;
    private final List<Btn> btns = new ArrayList<>();
    private final long openAt = System.currentTimeMillis();
    private long warnUntil;
    private double lastDelta;
    private long deltaAt;
    private int lastChoiceShown = -1;

    public GamblePlayScreen(int game) {
        super(Component.literal("Play Gamble"));
        this.game = Math.max(0, Math.min(GambleGames.COUNT - 1, game));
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

    static void open(int game) {
        Minecraft.getInstance().gui.setScreen(new GamblePlayScreen(game));
    }

    private static String me() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? mc.player.getName().getString() : "You";
    }

    private double bet() {
        return GambleGames.BETS[Math.max(0, Math.min(GambleGames.BETS.length - 1, betIdx))];
    }

    private void newIdle() {
        run = GambleGames.build(game, me(), bet(), false, true, GambleGames.newSeed(), lastChoiceShown, true);
        run.idle = true;
        phase = Phase.IDLE;
        settled = false;
    }

    // ================================================================ layout
    @Override
    protected void init() {
        MenuAudio.enter();
        btns.clear();
        int w = this.width, h = this.height;
        if (run == null) newIdle();
        int by = Math.min(h - 34, GambleGames.panelBottom(w, h) + 8);

        add(6, 4, 40, 14, () -> "BACK", 0xFF6A6A, () -> true, this::back);
        add(w - 122, 4, 12, 14, () -> "<", 0xFFD700, this::canChange, () -> changeBet(-1));
        add(w - 20, 4, 12, 14, () -> ">", 0xFFD700, this::canChange, () -> changeBet(1));
        add(w - 176, 4, 50, 14, () -> "REFILL", 0x55FF88, () -> canChange() && GambleGames.playBalance < bet(), this::refill);
        add(6, by, 46, 16, () -> "< GAME", 0x9FB4FF, this::canChange, () -> switchGame(-1));
        add(w - 52, by, 46, 16, () -> "GAME >", 0x9FB4FF, this::canChange, () -> switchGame(1));

        // what you can do before the game starts, for each game
        String[][] labels = {
            {"PULL LEVER"}, {"SPIN"}, {"HEADS", "TAILS", "RANDOM"}, {"ROLL"}, {"DEAL"}, {"DROP"},
            {"BUY CARD"}, {"LAUNCH"}, {"SHUFFLE"}, {"RED", "BLACK", "GREEN", "RANDOM"}, {"#1", "#2", "#3", "#4", "RANDOM"}
        };
        int[][] choices = {
            {-1}, {-1}, {0, 1, -2}, {-1}, {-1}, {-1}, {-1}, {-1}, {-1}, {0, 1, 2, -2}, {0, 1, 2, 3, -2}
        };
        int[] randomOf = {0, 0, 2, 0, 0, 0, 0, 0, 0, 3, 4};
        for (int gi = 0; gi < GambleGames.COUNT; gi++) {
            final int gg = gi;
            String[] ls = labels[gi];
            int bw = ls.length > 3 ? 44 : 64;
            int total = ls.length * bw + (ls.length - 1) * 4;
            int x0 = w / 2 - total / 2;
            for (int k = 0; k < ls.length; k++) {
                final String lab = ls[k];
                final int ch = choices[gi][k];
                final int nRand = randomOf[gi];
                int col = gi == 9 ? (k == 0 ? 0xFF4040 : k == 1 ? 0xC8C8D0 : k == 2 ? 0x55FF88 : 0xFFD700) : GambleGames.COLORS[gi];
                add(x0 + k * (bw + 4), by, bw, 16, () -> lab, col, () -> phase == Phase.IDLE && game == gg,
                    () -> commit(ch == -2 ? RNG.nextInt(nRand) : ch));
            }
        }

        // during the game
        add(w / 2 - 50, by, 100, 16, () -> "CASH OUT  x" + String.format(java.util.Locale.ROOT, "%.2f", GambleGames.crashMult(gameTime())),
            0x55FF88, () -> phase == Phase.RUN && game == 7 && run.cash <= 0 && gameTime() >= GambleGames.CRASH_T0 && gameTime() < GambleGames.crashTime(run.v),
            () -> GambleGames.cashOut(run, gameTime()));
        String[] boxLab = {"BOX 1", "BOX 2", "BOX 3", "RANDOM"};
        for (int k = 0; k < 4; k++) {
            final int kk = k;
            add(w / 2 - 102 + k * 52, by, 48, 16, () -> boxLab[kk], 0xB8864B, this::pickingBox, () -> pick(kk < 3 ? kk : RNG.nextInt(3)));
        }
        double[] ar = GambleGames.area(w, h);
        for (int s = 0; s < 3; s++) {
            final int ss = s;
            double[] br = GambleGames.boxRect(ar, s);
            add((int) br[0], (int) br[1], (int) br[2], (int) br[3], () -> "", 0, this::pickingBox, () -> pick(ss));
        }
        add(w / 2 - 45, by, 90, 16, () -> "SCRATCH ALL", 0xC0C0D0, () -> phase == Phase.RUN && game == 6 && !GambleGames.allScratched(run), this::scratchAll);
        for (int i = 0; i < 9; i++) {
            final int ii = i;
            double[] tr = GambleGames.tileRect(ar, i);
            add((int) tr[0], (int) tr[1], (int) tr[2], (int) tr[2], () -> "", 0, () -> phase == Phase.RUN && game == 6 && !GambleGames.allScratched(run),
                () -> GambleGames.scratchTile(run, ii, gameTime()));
        }

        // after the result
        add(w / 2 - 98, by, 94, 16, () -> "PLAY AGAIN", 0xFFD700, () -> phase == Phase.DONE, this::newIdle);
        add(w / 2 + 4, by, 94, 16, () -> "WATCH WIN SHOW", 0xFF4FD8, () -> phase == Phase.DONE && run.win, this::watchShow);
    }

    private void add(int x, int y, int bw, int bh, Supplier<String> label, int col, BooleanSupplier show, Runnable act) {
        Button b = Button.builder(Component.empty(), btn -> act.run()).bounds(x, y, bw, bh).build();
        this.addRenderableWidget(b);
        btns.add(new Btn(x, y, bw, bh, label, col, show, act, b));
    }

    // ================================================================ actions
    private boolean canChange() {
        return phase != Phase.RUN;
    }

    private void back() {
        Minecraft.getInstance().gui.setScreen(new PayAnimMenu());
    }

    private void changeBet(int d) {
        betIdx = Math.max(0, Math.min(GambleGames.BETS.length - 1, betIdx + d));
        if (phase == Phase.IDLE) newIdle();
        HudOverlay.uiSound("coin", d > 0 ? 1.3f : 1.0f, 0.5f);
    }

    private void refill() {
        GambleGames.playBalance = 1e9;
        GambleGames.save();
        HudOverlay.uiSound("coin_cascade", 1f, 0.7f);
        HudOverlay.uiSound("cash", 1f, 0.7f);
    }

    private void switchGame(int d) {
        game = Math.floorMod(game + d, GambleGames.COUNT);
        lastChoiceShown = -1;
        newIdle();
        HudOverlay.uiSound("swoosh_short", 1.2f, 0.6f);
    }

    private void commit(int choice) {
        double bet = bet();
        if (bet > GambleGames.playBalance) {
            warnUntil = System.currentTimeMillis() + 2000;
            HudOverlay.vanillaSound("entity.villager.no", 1f, 0.8f);
            return;
        }
        boolean win = switch (game) {
            case 2, 9, 10 -> GambleGames.rollPick(game, choice);
            case 7, 8 -> false;           // decided by your cash-out / your pick
            default -> GambleGames.roll(game);
        };
        GambleGames.playBalance -= bet;
        lastChoiceShown = choice;
        run = GambleGames.build(game, me(), bet, win, true, GambleGames.newSeed(), choice, true);
        run.start = System.currentTimeMillis();
        phase = Phase.RUN;
        settled = false;
        HudOverlay.vanillaSound("ui.button.click", 1.2f, 0.5f);
    }

    private boolean pickingBox() {
        return phase == Phase.RUN && game == 8 && run.a[1] < 0 && gameTime() >= 2990;
    }

    private void pick(int slot) {
        GambleGames.pickBox(run, slot);
    }

    private void scratchAll() {
        long t = gameTime();
        for (int i = 0; i < 9; i++) GambleGames.scratchTile(run, i, t + i * 70L);
    }

    private void watchShow() {
        double amt = Math.min(run.amount * run.mult, 1e12);
        String name = me();
        this.onClose();
        SceneManager.playAnimation(amt, name);
    }

    private long gameTime() {
        if (run == null || run.idle) return 0;
        return System.currentTimeMillis() - run.start;
    }

    // ================================================================ timing (pauses, skips, result)
    private void update(long now) {
        if (run == null || run.idle) return;
        if (phase == Phase.DONE) {
            run.start = now - (GambleGames.TOTAL - 450);
            return;
        }
        long t = now - run.start;
        // mystery boxes: wait for your pick
        if (game == 8 && run.a[1] < 0 && t > run.pauseAt) {
            run.start = now - run.pauseAt;
            t = run.pauseAt;
        }
        // scratch card: keep the clock looping before the result until every tile is scratched
        if (game == 6) {
            if (!GambleGames.allScratched(run) && t > 4300) {
                run.start += 1000;
                t -= 1000;
                for (int i = 0; i < 9; i++) if (run.tAt[i] < Long.MAX_VALUE / 8) run.tAt[i] -= 1000;
            } else if (GambleGames.allScratched(run) && t > GambleGames.lastScratch(run) + 500 && t < GambleGames.PLAY_MS - 900) {
                run.start = now - (GambleGames.PLAY_MS - 900);
                t = GambleGames.PLAY_MS - 900;
            }
        }
        // crash: go to the result soon after it blows up
        if (game == 7 && t > GambleGames.crashTime(run.v) + 600 && t < GambleGames.PLAY_MS) {
            run.start = now - GambleGames.PLAY_MS;
            t = GambleGames.PLAY_MS;
        }
        if (!settled && t >= GambleGames.PLAY_MS) {
            settled = true;
            if (run.win) {
                double pay = run.amount * run.mult;
                GambleGames.playBalance += pay;
                wins++;
                bestWin = Math.max(bestWin, pay - run.amount);
                lastDelta = pay - run.amount;
            } else {
                losses++;
                lastDelta = -run.amount;
            }
            deltaAt = now;
            GambleGames.addResultCues(run, GambleGames.PLAY_MS);
            GambleGames.save();
        }
        if (t >= GambleGames.TOTAL - 450) {
            run.start = now - (GambleGames.TOTAL - 450);
            t = GambleGames.TOTAL - 450;
            phase = Phase.DONE;
        }
        GambleGames.advance(run, t);
    }

    // ================================================================ drawing
    private void drawAll(GuiGraphicsExtractor g, int mx, int my, float delta) {
        long now = System.currentTimeMillis();
        update(now);
        int w = this.width, h = this.height;

        // casino-night background
        int bands = 20;
        for (int i = 0; i < bands; i++) {
            int c = HudOverlay.lerpRgb(0x07040F, 0x2A0A2E, i / (double) (bands - 1));
            g.fill(0, h * i / bands, w, h * (i + 1) / bands + 1, HudOverlay.argb(c, 1.0));
        }
        Random r = new Random(3);
        for (int i = 0; i < 60; i++) {
            int x = (int) (r.nextDouble() * w), y = (int) (r.nextDouble() * h);
            double tw = 0.4 + 0.6 * Math.max(0, Math.sin(now / 400.0 + i));
            g.fill(x, y, x + 1, y + 1, HudOverlay.argb(0xFFE08A, 0.6 * tw));
        }
        for (int x = 0; x < w; x += 14) {
            boolean lit = ((x / 14) + (int) (now / 120)) % 3 == 0;
            g.fill(x, h - 3, x + 6, h - 1, HudOverlay.argb(lit ? 0xFFD700 : 0x5A3A10, 0.9));
        }

        GambleGames.render(g, run, w, h, now);

        // top bar: balance, stats, bet
        double bal = GambleGames.playBalance;
        txt(g, "PLAY MONEY", 52, 4, 0x8893C0, 1);
        txt(g, PayParser.format(bal), 52, 13, bal < bet() ? 0xFF5A5A : 0x55FF88, 1);
        if (now - deltaAt < 2500 && deltaAt > 0) {
            double k = (now - deltaAt) / 2500.0;
            String d = (lastDelta >= 0 ? "+" : "-") + PayParser.format(Math.abs(lastDelta));
            txt(g, d, 52 + this.font.width(PayParser.format(bal)) + 6, (int) (13 - 8 * k), lastDelta >= 0 ? 0x55FF88 : 0xFF5A5A, 1 - k);
        }
        String stats = "W " + wins + "   L " + losses + (bestWin > 0 ? "   BEST +" + PayParser.format(bestWin) : "");
        txtC(g, stats, w / 2, 4, 0xC8D0E8, 1);
        txtC(g, "PLAYING: " + GambleGames.NAMES[game], w / 2, 14, GambleGames.COLORS[game], 1);
        g.fill(w - 110, 4, w - 20, 18, HudOverlay.argb(0x141A33, 0.9));
        txtC(g, "BET " + PayParser.format(bet()), w - 65, 7, 0xFFD700, canChange() ? 1 : 0.5);

        // buttons (drawn by hand; the vanilla buttons are invisible click areas)
        for (Btn b : btns) {
            boolean show = b.show().getAsBoolean();
            b.widget().visible = show;
            b.widget().active = show;
            if (!show) continue;
            String lab = b.label().get();
            boolean hov = mx >= b.x() && mx < b.x() + b.w() && my >= b.y() && my < b.y() + b.h();
            if (lab.isEmpty()) {
                if (hov) {
                    g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), HudOverlay.argb(0xFFFFFF, 0.12));
                    g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + 1, HudOverlay.argb(0xFFD700, 0.9));
                    g.fill(b.x(), b.y() + b.h() - 1, b.x() + b.w(), b.y() + b.h(), HudOverlay.argb(0xFFD700, 0.9));
                }
                continue;
            }
            double pulse = 0.18 + (hov ? 0.3 : 0.08 * (1 + Math.sin(now / 250.0 + b.x())));
            g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), HudOverlay.argb(HudOverlay.lerpRgb(0x0C0F1E, b.col(), pulse), 0.95));
            g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + 1, HudOverlay.argb(b.col(), 0.9));
            g.fill(b.x(), b.y() + b.h() - 1, b.x() + b.w(), b.y() + b.h(), HudOverlay.argb(b.col(), 0.9));
            if (hov) {
                int sx = b.x() + (int) ((now / 5) % Math.max(1, b.w()));
                g.fill(sx, b.y(), Math.min(b.x() + b.w(), sx + 5), b.y() + b.h(), HudOverlay.argb(0xFFFFFF, 0.2));
            }
            txtC(g, lab, b.x() + b.w() / 2, b.y() + (b.h() - 8) / 2 + 1, hov ? 0xFFFFFF : b.col(), 1);
        }

        // hints
        String hint;
        if (now < warnUntil) hint = "NOT ENOUGH PLAY MONEY - lower your bet or hit REFILL";
        else if (phase == Phase.IDLE) hint = game == 2 ? "call it: heads or tails" : game == 9 ? "pick a colour to bet on" : game == 10 ? "pick your horse" : "your move";
        else if (pickingBox()) hint = "click the box with the gold coin";
        else if (phase == Phase.RUN && game == 6 && !GambleGames.allScratched(run)) hint = "click the tiles to scratch them";
        else if (phase == Phase.RUN && game == 7 && run.cash <= 0) hint = "hit CASH OUT before the rocket crashes";
        else if (phase == Phase.DONE) hint = run.win ? "nice! play again or watch your win show" : "play again?";
        else hint = "";
        if (!hint.isEmpty()) txtC(g, hint, w / 2, h - 13, now < warnUntil ? 0xFF5A5A : 0x8893C0, 1);

        double boot = HudOverlay.clamp01((now - openAt) / 350.0);
        if (boot < 1) {
            int bar = (int) (h * 0.5 * (1 - HudOverlay.easeInOut(boot)));
            g.fill(0, 0, w, bar, HudOverlay.argb(0x000000, 1));
            g.fill(0, h - bar, w, h, HudOverlay.argb(0x000000, 1));
        }
    }

    /** Don't pause singleplayer while playing (a paused game also pauses the sounds). */
    public boolean isPauseScreen() {
        return false;
    }

    private void txt(GuiGraphicsExtractor g, String s, int x, int y, int rgb, double a) {
        if (a < 0.06) return;
        g.text(this.font, s, x, y, HudOverlay.argb(rgb, a), true);
    }

    private void txtC(GuiGraphicsExtractor g, String s, int cx, int y, int rgb, double a) {
        txt(g, s, cx - this.font.width(s) / 2, y, rgb, a);
    }
}
