package com.donutpay.payanim;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Random;

/**
 * GAMBLE: when someone pays you, a gamble game plays first. If the payer WINS, the normal animation plays
 * (for amount x multiplier when "win boost" is on). If they LOSE, only the small top-right box shows.
 * 11 games, each with its own visuals + layered custom/Minecraft sounds. Settings: config/payanim_gamble.properties.
 */
final class GambleGames {
    static final int COUNT = 11;
    static final String[] KEYS = {"slots", "wheel", "coin", "dice", "card", "plinko", "scratch", "crash", "boxes", "roulette", "horse"};
    static final String[] NAMES = {"SLOT MACHINE", "SPIN THE WHEEL", "COIN FLIP", "DICE DUEL", "HIGH CARD", "PLINKO",
        "SCRATCH CARD", "CRASH", "MYSTERY BOXES", "ROULETTE", "HORSE RACE"};
    static final String[] DESC = {
        "Three reels. Line up three of a kind to win (7 = x10).",
        "Spin the wheel: land on x2, x3, x5 or x10 to win.",
        "Heads (the payer's face) wins x2, tails loses.",
        "Payer's die vs the house die. Higher roll wins x2.",
        "Payer's card vs the dealer's card. Higher card wins x2.",
        "Drop the ball through the pegs. Edge slots pay x10.",
        "Scratch nine tiles. Three matching symbols win.",
        "The multiplier climbs. Win if it passes x2 before it crashes.",
        "Follow the gold coin under the shuffling boxes. x3.",
        "Payer bets RED. Red wins x2, green 0 wins x14.",
        "The payer rides horse #1. Win the race for x3."
    };
    static final int[] COLORS = {0xFF4FD8, 0x3CC8FF, 0xFFD700, 0xF2F2F2, 0xFF5A5A, 0x55FF88, 0xC0C0D0, 0xFF8A1A, 0xB8864B, 0xE53935, 0x8FD14F};

    static final long PLAY_MS = 4700, RESULT_MS = 2000, TOTAL = PLAY_MS + RESULT_MS;
    /** Each game's real odds (what the game itself gives you): slots 3-of-a-kind 1/25, wheel 5/12 winning segments,
     *  coin 1/2, dice 15/36, card 78/169, plinko 74/256, scratch card 1/3, crash 49.5% to pass x2, boxes 1/3,
     *  roulette 10/19 (red or 0), horse race 1/4. */
    static final double[] REAL = {1 / 25.0, 5 / 12.0, 0.5, 15 / 36.0, 78 / 169.0, 74 / 256.0, 1 / 3.0, 0.495, 1 / 3.0, 10 / 19.0, 0.25};
    private static final String STAR = "★";

    // ------------------------------------------------------------ settings
    static boolean enabled = true;
    static int mode = -1;          // -1 = random game, else always this game
    static int winChance = 50;     // percent
    static double minAmount = 1e6; // payments below this skip the gamble
    static double maxAmount = AnimConfig.INF; // payments above this skip the gamble (= minAmount means an exact amount)
    static boolean realOdds = true; // true: each game's own natural odds decide; false: the fixed win chance
    static boolean boost = true;   // a win plays the animation for amount x multiplier
    static final boolean[] on = {true, true, true, true, true, true, true, true, true, true, true};
    /** Per-game trigger amount: 0 = no amount set. A payment between gMin and gMax (equal = exact amount) plays that game. */
    static final double[] gMin = new double[COUNT];
    static final double[] gMax = new double[COUNT];
    /** true: payments with no game amount set still gamble (random/mode game, inside FROM-TO). false: only set amounts gamble. */
    static boolean others = true;
    /** Values the per-game amount < > buttons step through (index -1 = OFF). */
    static final double[] AMT_STEPS = {1e5, 2.5e5, 5e5, 1e6, 2e6, 2.5e6, 3e6, 5e6, 7.5e6, 1e7, 1.5e7, 2e7, 2.5e7, 5e7, 7.5e7,
        1e8, 2.5e8, 5e8, 7.5e8, 1e9, 2.5e9, 5e9, 1e10, 2.5e10, 5e10, 1e11, 2.5e11, 5e11, 1e12};

    private record Cue(long at, boolean custom, String name, float pitch, float vol) {}

    static final class Run {
        final int game;
        final String player;
        final double amount;
        boolean win;
        final boolean test;
        // interactive play (GamblePlayScreen)
        boolean interactive;
        boolean idle;
        int choice = -1;
        long pauseAt = -1;
        long[] tAt;
        double cash;
        final long seed;
        double mult = 1;
        int[] a = new int[0];
        int[] b = new int[0];
        double v;
        final List<Cue> cues = new ArrayList<>();
        long start;
        int next;

        Run(int game, String player, double amount, boolean win, boolean test, long seed) {
            this.game = game;
            this.player = player;
            this.amount = amount;
            this.win = win;
            this.test = test;
            this.seed = seed;
        }
    }

    private static final Deque<Run> QUEUE = new ArrayDeque<>();
    private static Run active;
    private static final Random RNG = new Random();

    private GambleGames() {}

    // ================================================================ flow
    static boolean anyOn() {
        for (boolean b : on) if (b) return true;
        return false;
    }

    static boolean wants(double amount) {
        if (!enabled || !anyOn()) return false;
        if (matchGame(amount) >= 0) return true;
        return others && amount >= minAmount && amount <= maxAmount;
    }

    static boolean busy() {
        return active != null;
    }

    static int chooseGame() {
        if (mode >= 0 && mode < COUNT && on[mode]) return mode;
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < COUNT; i++) if (on[i]) ok.add(i);
        return ok.isEmpty() ? 0 : ok.get(RNG.nextInt(ok.size()));
    }

    /** The game decides: with real odds the result is whatever the game naturally lands on. */
    static boolean roll(int game) {
        return realOdds ? RNG.nextDouble() < REAL[game] : RNG.nextInt(100) < winChance;
    }

    static int chancePct(int game) {
        return realOdds ? (int) Math.round(REAL[game] * 100) : winChance;
    }

    static String triggerText() {
        if (maxAmount <= minAmount * 1.0001) return "EXACTLY " + PayParser.format(minAmount);
        if (maxAmount >= AnimConfig.INF / 10) return PayParser.format(minAmount) + " AND UP";
        return PayParser.format(minAmount) + " TO " + PayParser.format(maxAmount);
    }

    /** The game whose own amount matches this payment (the most specific one wins), or -1. */
    static int matchGame(double amount) {
        int best = -1;
        for (int i = 0; i < COUNT; i++) {
            if (!on[i] || !(gMin[i] > 0)) continue;
            double lo = gMin[i] * (1 - 1e-6), hi = Math.max(gMin[i], gMax[i]) * (1 + 1e-6);
            if (amount < lo || amount > hi) continue;
            if (best < 0 || gMin[i] > gMin[best] || (gMin[i] == gMin[best] && gMax[i] < gMax[best])) best = i;
        }
        return best;
    }

    static String amountText(int i) {
        if (!(gMin[i] > 0)) return "ANY";
        if (gMax[i] <= gMin[i] * 1.0001) return PayParser.format(gMin[i]);
        if (gMax[i] >= AnimConfig.INF / 10) return PayParser.format(gMin[i]) + "+";
        return PayParser.format(gMin[i]) + "-" + PayParser.format(gMax[i]);
    }

    /** < > in the menu: steps the exact amount for one game (below the first step = OFF). */
    static void stepAmount(int i, int dir) {
        int idx = -1;
        if (gMin[i] > 0) {
            double bd = Double.MAX_VALUE;
            for (int k = 0; k < AMT_STEPS.length; k++) {
                double d = Math.abs(Math.log10(AMT_STEPS[k]) - Math.log10(gMin[i]));
                if (d < bd) {
                    bd = d;
                    idx = k;
                }
            }
        }
        idx = Math.max(-1, Math.min(AMT_STEPS.length - 1, idx + dir));
        setAmount(i, idx < 0 ? 0 : AMT_STEPS[idx], idx < 0 ? 0 : AMT_STEPS[idx]);
    }

    static void setAmount(int i, double lo, double hi) {
        gMin[i] = Math.max(0, lo);
        gMax[i] = Math.max(gMin[i], hi);
    }

    static void start(String player, double amount, boolean test) {
        if (QUEUE.size() >= 6) return;
        int match = matchGame(amount);
        int game = match >= 0 ? match : chooseGame();
        QUEUE.add(build(game, player, amount, roll(game), test, RNG.nextLong()));
    }

    /** Menu buttons: play one game now. forceWin null = use the win chance. */
    static void startForced(int game, String player, double amount, Boolean forceWin) {
        boolean win = forceWin != null ? forceWin : roll(game);
        QUEUE.add(build(game, player, amount, win, true, RNG.nextLong()));
    }

    /** Silent looping preview for the menu. */
    static Run preview(int game, String player, double amount, boolean win) {
        Run r = build(game, player, amount, win, true, RNG.nextLong());
        r.start = System.currentTimeMillis();
        return r;
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            QUEUE.clear();
            active = null;
            return;
        }
        long now = System.currentTimeMillis();
        if (active == null && !QUEUE.isEmpty() && !HudOverlay.showing()) {
            active = QUEUE.poll();
            active.start = now;
        }
        if (active == null) return;
        long t = now - active.start;
        while (active.next < active.cues.size() && active.cues.get(active.next).at() <= t) {
            Cue c = active.cues.get(active.next++);
            if (c.custom()) HudOverlay.uiSound(c.name(), c.pitch(), c.vol());
            else HudOverlay.vanillaSound(c.name(), c.pitch(), c.vol());
        }
        if (t >= TOTAL) {
            Run r = active;
            active = null;
            if (AnimConfig.master) {
                if (r.win) {
                    double amt = boost ? Math.min(r.amount * r.mult, 1.0e12) : r.amount;
                    SceneManager.playAnimation(amt, r.player);
                } else {
                    HudOverlay.toast(r.player, r.amount);
                }
            }
        }
    }

    // ================================================================ building a run (outcome decided up front)
    private static Run build(int game, String player, double amount, boolean win, boolean test, long seed) {
        return build(game, player, amount, win, test, seed, -1, false);
    }

    static Run build(int game, String player, double amount, boolean win, boolean test, long seed, int choice, boolean interactive) {
        Run r = new Run(game, player, amount, win, test, seed);
        r.choice = choice;
        r.interactive = interactive;
        Random q = new Random(seed);
        List<Cue> c = r.cues;
        cs(c, 0, "power_up", 1.1f, 0.5f);
        vn(c, 0, "block.note_block.pling", 1.5f, 0.5f);
        switch (game) {
            case 0 -> buildSlots(r, q, c);
            case 1 -> buildWheel(r, q, c);
            case 2 -> buildCoin(r, q, c);
            case 3 -> buildDice(r, q, c);
            case 4 -> buildCard(r, q, c);
            case 5 -> buildPlinko(r, q, c);
            case 6 -> buildScratch(r, q, c);
            case 7 -> buildCrash(r, q, c);
            case 8 -> buildBoxes(r, q, c);
            case 9 -> buildRoulette(r, q, c);
            default -> buildHorse(r, q, c);
        }
        if (!interactive) addResultCues(r, PLAY_MS);
        c.sort(Comparator.comparingLong(Cue::at));
        return r;
    }

    /** Win/lose sounds starting at time e (interactive games add them once the result is known). */
    static void addResultCues(Run r, long e) {
        List<Cue> c = r.cues;
        if (r.win) {
            cs(c, e, "jackpot", 1f, 0.9f);
            cs(c, e, "tada", 1f, 0.8f);
            cs(c, e, "cymbal", 1f, 0.6f);
            cs(c, e + 50, "kick", 1f, 0.9f);
            vn(c, e, "entity.player.levelup", 1f, 0.9f);
            vn(c, e + 100, "entity.firework_rocket.large_blast", 1f, 0.8f);
            vn(c, e + 400, "entity.firework_rocket.large_blast", 1.15f, 0.8f);
            vn(c, e + 450, "entity.firework_rocket.twinkle", 1f, 0.7f);
            cs(c, e + 200, "cheer_short", 1f, 0.8f);
            cs(c, e + 300, "coin_cascade", 1f, 0.8f);
            vn(c, e + 300, "entity.villager.celebrate", 1f, 0.7f);
            cs(c, e + 700, "sparkle_up", 1f, 0.6f);
        } else {
            vn(c, e, "entity.villager.no", 1f, 0.9f);
            vn(c, e, "block.note_block.bass", 0.9f, 0.9f);
            vn(c, e + 180, "block.note_block.bass", 0.75f, 0.9f);
            vn(c, e + 360, "block.note_block.bass", 0.6f, 0.9f);
            vn(c, e + 540, "block.note_block.bass", 0.5f, 1f);
            cs(c, e, "impact_hit", 0.6f, 0.5f);
            cs(c, e + 100, "static", 0.8f, 0.3f);
            vn(c, e + 600, "entity.item.break", 0.8f, 0.6f);
        }
        resort(r);
    }

    private static void resort(Run r) {
        List<Cue> rest = new ArrayList<>(r.cues.subList(Math.min(r.next, r.cues.size()), r.cues.size()));
        rest.sort(Comparator.comparingLong(Cue::at));
        for (int i = 0; i < rest.size(); i++) r.cues.set(r.next + i, rest.get(i));
    }

    /** Plays every cue up to game time t (used by the play screen). */
    static void advance(Run r, long t) {
        while (r.next < r.cues.size() && r.cues.get(r.next).at() <= t) {
            Cue c = r.cues.get(r.next++);
            if (c.custom()) HudOverlay.uiSound(c.name(), c.pitch(), c.vol());
            else HudOverlay.vanillaSound(c.name(), c.pitch(), c.vol());
        }
    }

    private static void cs(List<Cue> c, long at, String name, float pitch, float vol) {
        c.add(new Cue(Math.max(0, at), true, name, pitch, vol));
    }

    private static void vn(List<Cue> c, long at, String id, float pitch, float vol) {
        c.add(new Cue(Math.max(0, at), false, id, pitch, vol));
    }

    private static final long[] SLOT_STOP = {1700, 2500, 3800};
    private static final double[] SYM_MULT = {10, 2, 3, 2, 5}; // 7, $, STAR, BAR, FACE

    private static void buildSlots(Run r, Random q, List<Cue> c) {
        int[] fin = new int[3];
        if (r.win) {
            int[] pool = {1, 1, 1, 3, 3, 3, 2, 2, 4, 4, 0};
            int k = pool[q.nextInt(pool.length)];
            fin[0] = fin[1] = fin[2] = k;
            r.mult = SYM_MULT[k];
        } else {
            int k = q.nextInt(5);
            fin[0] = k;
            fin[1] = q.nextBoolean() ? k : (k + 1 + q.nextInt(4)) % 5;
            fin[2] = (k + 1 + q.nextInt(4)) % 5;
            if (fin[2] == fin[1] && fin[1] == fin[0]) fin[2] = (fin[2] + 1) % 5;
        }
        r.a = fin;
        vn(c, 250, "block.lever.click", 1f, 0.8f);
        cs(c, 350, "slot_spin", 1f, 0.8f);
        cs(c, 1600, "slot_spin", 1.1f, 0.6f);
        for (long tt = 420; tt < SLOT_STOP[2]; tt += 95) {
            vn(c, tt, "block.note_block.hat", 1.2f + 0.3f * (float) Math.sin(tt / 140.0), 0.25f);
        }
        float[] bell = {1f, 1.26f, 1.5f};
        for (int i = 0; i < 3; i++) {
            cs(c, SLOT_STOP[i], "slot_stop", 1f + 0.12f * i, 0.9f);
            vn(c, SLOT_STOP[i], "block.note_block.bell", bell[i], 0.8f);
        }
        cs(c, 2600, "drum_roll", 1f, 0.6f);
        cs(c, 2900, "heartbeat", 1f, 0.7f);
        cs(c, 3400, "heartbeat", 1.1f, 0.7f);
        if (r.win) for (int i = 0; i < 3; i++) cs(c, 3900 + i * 160L, "slot_bell", 1f + 0.1f * i, 0.6f);
    }

    static final String[] WHEEL_LABELS = {"x2", "LOSE", "x3", "LOSE", "x2", "BUST", "x5", "LOSE", "x2", "LOSE", "x10", "LOSE"};
    static final double[] WHEEL_MULT = {2, 0, 3, 0, 2, 0, 5, 0, 2, 0, 10, 0};
    private static final long WHEEL_STOP = 4000;

    private static void buildWheel(Run r, Random q, List<Cue> c) {
        List<Integer> pool = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            boolean w = WHEEL_MULT[i] > 0;
            if (w != r.win) continue;
            int weight = WHEEL_MULT[i] == 2 ? 6 : WHEEL_MULT[i] == 3 ? 4 : WHEEL_MULT[i] == 5 ? 2 : WHEEL_MULT[i] == 10 ? 1 : 3;
            for (int k = 0; k < weight; k++) pool.add(i);
        }
        int idx = pool.get(q.nextInt(pool.size()));
        r.a = new int[]{idx};
        r.mult = Math.max(1, WHEEL_MULT[idx]);
        r.v = (q.nextDouble() - 0.5) * 0.6; // where inside the segment it lands
        cs(c, 250, "whoosh", 1f, 0.7f);
        cs(c, 300, "drum_roll", 1f, 0.5f);
        int last = -99;
        long lastT = -999;
        for (long tt = 300; tt <= WHEEL_STOP; tt += 10) {
            int seg = wheelSegUnderPointer(r, tt);
            if (seg != last && tt - lastT > 45) {
                vn(c, tt, "block.note_block.hat", 1.5f, 0.5f);
                cs(c, tt, "tick", 1.1f, 0.35f);
                last = seg;
                lastT = tt;
            }
        }
        cs(c, WHEEL_STOP, "slot_stop", 1.2f, 0.9f);
        vn(c, WHEEL_STOP, "block.note_block.bell", r.win ? 1.5f : 0.7f, 0.9f);
    }

    static double wheelRot(Run r, double t) {
        double sp = Math.PI * 2 / 12;
        int idx = r.a[0];
        double fin = -Math.PI / 2 - (idx + 0.5 + r.v) * sp - Math.PI * 2 * 7;
        double p = HudOverlay.clamp01((t - 300) / (WHEEL_STOP - 300));
        double e = 1 - Math.pow(1 - p, 3.2);
        return fin * e;
    }

    private static int wheelSegUnderPointer(Run r, double t) {
        double sp = Math.PI * 2 / 12;
        double local = -Math.PI / 2 - wheelRot(r, t);
        return Math.floorMod((int) Math.floor(local / sp), 12);
    }

    private static void buildCoin(Run r, Random q, List<Cue> c) {
        r.mult = 2;
        boolean headsUp = r.choice == 1 ? !r.win : r.win;
        r.a = new int[]{headsUp ? 14 : 15};
        vn(c, 300, "entity.experience_orb.pickup", 0.6f, 0.8f);
        cs(c, 300, "whoosh", 1.3f, 0.6f);
        for (int i = 0; i < 14; i++) vn(c, 400 + i * 200L, "block.note_block.hat", 1.8f, 0.25f);
        cs(c, 2200, "drum_roll", 1f, 0.6f);
        cs(c, 3300, "gold_clink", 1f, 0.9f);
        vn(c, 3300, "block.chain.place", 1.4f, 0.7f);
        cs(c, 3450, "gold_clink", 1.2f, 0.5f);
        cs(c, 3600, "gold_clink", 1.4f, 0.3f);
    }

    private static void buildDice(Run r, Random q, List<Cue> c) {
        int p, h;
        if (r.win) {
            h = 1 + q.nextInt(5);
            p = h + 1 + q.nextInt(6 - h);
        } else {
            p = 1 + q.nextInt(6);
            h = p + q.nextInt(7 - p);
        }
        r.a = new int[]{p, h};
        r.mult = 2;
        vn(c, 250, "entity.item.pickup", 0.7f, 0.7f);
        for (int i = 0; i < 18; i++) {
            long tt = 350 + i * 110L;
            if (tt < 2400) vn(c, tt, "block.wood.hit", 1f + 0.2f * (i % 3), 0.5f);
        }
        cs(c, 2400, "vault_clunk", 1.6f, 0.7f);
        vn(c, 2400, "block.note_block.bell", 1.2f, 0.7f);
        cs(c, 2500, "drum_roll", 1f, 0.6f);
        for (int i = 0; i < 8; i++) vn(c, 2600 + i * 110L, "block.wood.hit", 0.8f, 0.5f);
        cs(c, 3500, "vault_clunk", 1.3f, 0.8f);
        vn(c, 3500, "block.note_block.bell", r.win ? 0.8f : 1.5f, 0.8f);
    }

    static final String[] RANKS = {"", "", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K", "A"};
    static final String[] SUITS = {"♥", "♦", "♣", "♠"};

    private static void buildCard(Run r, Random q, List<Cue> c) {
        int p, d;
        if (r.win) {
            d = 2 + q.nextInt(12);
            p = d + 1 + q.nextInt(14 - d);
        } else {
            p = 2 + q.nextInt(13);
            d = p + q.nextInt(15 - p);
        }
        r.a = new int[]{p, d, q.nextInt(4), q.nextInt(4)};
        r.mult = 2;
        cs(c, 200, "swoosh_short", 1.2f, 0.7f);
        cs(c, 450, "swoosh_short", 1.0f, 0.7f);
        vn(c, 200, "item.book.page_turn", 1f, 0.8f);
        vn(c, 450, "item.book.page_turn", 1.2f, 0.8f);
        vn(c, 1500, "item.book.page_turn", 1f, 0.9f);
        cs(c, 1650, "magic_chime", 1.2f, 0.5f);
        cs(c, 2100, "drum_roll", 1f, 0.7f);
        cs(c, 2300, "heartbeat", 1f, 0.7f);
        cs(c, 2800, "heartbeat", 1.1f, 0.7f);
        vn(c, 3300, "item.book.page_turn", 0.8f, 1f);
        cs(c, 3450, "impact_hit", 1.2f, 0.6f);
    }

    static final double[] PLINKO_MULT = {10, 3, 2, 0, 0, 0, 2, 3, 10};
    private static final long PLINKO_T0 = 500, PLINKO_ROW = 360;

    private static void buildPlinko(Run r, Random q, List<Cue> c) {
        int slot;
        if (r.win) {
            int[] pool = {2, 2, 2, 6, 6, 6, 1, 1, 7, 7, 0, 8};
            slot = pool[q.nextInt(pool.length)];
        } else {
            slot = 3 + q.nextInt(3);
        }
        int[] moves = new int[8];
        for (int i = 0; i < slot; i++) moves[i] = 1;
        for (int i = 7; i > 0; i--) {
            int j = q.nextInt(i + 1);
            int tmp = moves[i];
            moves[i] = moves[j];
            moves[j] = tmp;
        }
        r.a = new int[]{slot};
        r.b = moves;
        r.mult = Math.max(1, PLINKO_MULT[slot]);
        vn(c, 250, "entity.chicken.egg", 1.2f, 0.7f);
        for (int j = 0; j < 8; j++) {
            long tt = PLINKO_T0 + j * PLINKO_ROW;
            vn(c, tt, "block.note_block.xylophone", 1f + 0.1f * j, 0.6f);
            cs(c, tt, "tick", 1.5f - 0.05f * j, 0.4f);
        }
        long land = PLINKO_T0 + 8 * PLINKO_ROW;
        cs(c, land, "slot_stop", 1.1f, 0.9f);
        vn(c, land, "block.note_block.bell", r.win ? 1.4f : 0.6f, 0.8f);
    }

    private static final long SCRATCH_T0 = 500, SCRATCH_STEP = 390, SCRATCH_DUR = 300;

    private static void buildScratch(Run r, Random q, List<Cue> c) {
        int[] s = new int[9];
        int[] cnt = new int[5];
        int k = -1;
        if (r.win) {
            int[] pool = {1, 1, 1, 3, 3, 2, 2, 4, 0};
            k = pool[q.nextInt(pool.length)];
            List<Integer> pos = new ArrayList<>();
            for (int i = 0; i < 9; i++) pos.add(i);
            java.util.Collections.shuffle(pos, q);
            for (int i = 0; i < 9; i++) s[i] = -1;
            for (int i = 0; i < 3; i++) s[pos.get(i)] = k;
            cnt[k] = 3;
        } else {
            for (int i = 0; i < 9; i++) s[i] = -1;
        }
        for (int i = 0; i < 9; i++) {
            if (s[i] >= 0) continue;
            int v;
            do {
                v = q.nextInt(5);
            } while (v == k || cnt[v] >= 2);
            s[i] = v;
            cnt[v]++;
        }
        int[] order = new int[9];
        List<Integer> ord = new ArrayList<>();
        for (int i = 0; i < 9; i++) ord.add(i);
        java.util.Collections.shuffle(ord, q);
        for (int i = 0; i < 9; i++) order[ord.get(i)] = i;
        r.a = s;
        r.b = order;
        r.mult = k >= 0 ? SYM_MULT[k] : 1;
        if (r.interactive) {
            r.tAt = new long[9];
            Arrays.fill(r.tAt, Long.MAX_VALUE / 4);
            r.pauseAt = 4000;
        }
        for (int i = 0; i < 9 && !r.interactive; i++) {
            long st = SCRATCH_T0 + i * SCRATCH_STEP;
            cs(c, st, "static", 1.8f, 0.25f);
            vn(c, st, "block.sand.hit", 1.4f, 0.7f);
            vn(c, st + 150, "block.sand.hit", 1.6f, 0.6f);
            vn(c, st + SCRATCH_DUR, "block.note_block.chime", 1f + 0.08f * i, 0.4f);
        }
        cs(c, 3000, "heartbeat", 1f, 0.6f);
    }

    static final double CRASH_K = Math.log(9.0) / 3.8;
    static final long CRASH_T0 = 400;

    private static void buildCrash(Run r, Random q, List<Cue> c) {
        double crash = r.interactive ? Math.min(9.5, Math.max(1.0, 0.99 / Math.max(1e-6, q.nextDouble())))
            : (r.win ? 2.15 + q.nextDouble() * q.nextDouble() * 6.5 : 1.02 + q.nextDouble() * 0.9);
        r.v = crash;
        r.mult = r.interactive ? 1 : 2;
        long tc = crashTime(crash);
        cs(c, 300, "rocket_ignite", 1.2f, 0.6f);
        cs(c, 400, "engine_loop", 1f, 0.5f);
        cs(c, 2400, "engine_loop", 1.2f, 0.5f);
        double tt = CRASH_T0;
        while (tt < tc) {
            double m = Math.exp(CRASH_K * (tt - CRASH_T0) / 1000.0);
            vn(c, (long) tt, "block.note_block.hat", (float) Math.min(2.0, 0.8 + 0.25 * m), 0.35f);
            tt += Math.max(70, 260 / m);
        }
        if (r.win && !r.interactive) {
            long tco = crashTime(2.0);
            cs(c, tco, "cash", 1f, 0.9f);
            cs(c, tco, "coin", 1.2f, 0.8f);
            vn(c, tco, "entity.experience_orb.pickup", 1f, 0.8f);
        }
        cs(c, tc, "boom", 1.1f, 0.9f);
        cs(c, tc, "zap", 0.8f, 0.6f);
        vn(c, tc, "entity.generic.explode", 1.2f, 0.7f);
    }

    static long crashTime(double m) {
        long t = (long) (CRASH_T0 + Math.log(Math.max(1.0001, m)) / CRASH_K * 1000.0);
        return Math.min(t, 4500);
    }

    private static final long BOX_SWAP0 = 800, BOX_SWAP = 360;

    private static void buildBoxes(Run r, Random q, List<Cue> c) {
        int coinBox = q.nextInt(3);
        int swaps = 6;
        int[][] slots = new int[swaps + 1][3];
        slots[0] = new int[]{0, 1, 2};
        int[] pairA = new int[swaps];
        int[] pairB = new int[swaps];
        for (int k = 0; k < swaps; k++) {
            int s1 = q.nextInt(3);
            int s2 = (s1 + 1 + q.nextInt(2)) % 3;
            pairA[k] = s1;
            pairB[k] = s2;
            slots[k + 1] = slots[k].clone();
            for (int bx = 0; bx < 3; bx++) {
                if (slots[k][bx] == s1) slots[k + 1][bx] = s2;
                else if (slots[k][bx] == s2) slots[k + 1][bx] = s1;
            }
        }
        int coinSlot = slots[swaps][coinBox];
        int picked = r.interactive ? -1 : (r.win ? coinSlot : (coinSlot + 1 + q.nextInt(2)) % 3);
        if (r.interactive) r.pauseAt = 3000;
        // a: coinBox, picked slot, coin slot ; b: pairs then the slot table flattened
        r.a = new int[]{coinBox, picked, coinSlot, swaps};
        int[] b = new int[swaps * 2 + (swaps + 1) * 3];
        for (int k = 0; k < swaps; k++) {
            b[k * 2] = pairA[k];
            b[k * 2 + 1] = pairB[k];
        }
        for (int k = 0; k <= swaps; k++) for (int bx = 0; bx < 3; bx++) b[swaps * 2 + k * 3 + bx] = slots[k][bx];
        r.b = b;
        r.mult = 3;
        vn(c, 100, "block.chest.open", 1.2f, 0.7f);
        cs(c, 150, "gold_clink", 1.3f, 0.7f);
        vn(c, 650, "block.chest.close", 1.2f, 0.7f);
        for (int k = 0; k < swaps; k++) {
            cs(c, BOX_SWAP0 + k * BOX_SWAP, "swoosh_short", 0.9f + 0.08f * k, 0.6f);
            vn(c, BOX_SWAP0 + k * BOX_SWAP + 300, "block.wood.place", 1.2f, 0.5f);
        }
        for (int i = 0; i < 4; i++) vn(c, 3000 + i * 110L, "block.note_block.hat", 1.4f, 0.4f);
        cs(c, 3000, "drum_roll", 1f, 0.6f);
        if (!r.interactive) boxRevealCues(r, c);
    }

    private static void boxRevealCues(Run r, List<Cue> c) {
        vn(c, 3650, "block.chest.open", 1f, 0.9f);
        if (r.win) cs(c, 3750, "gold_clink", 1.2f, 0.9f);
        else vn(c, 4150, "block.chest.open", 0.8f, 0.7f);
    }

    /** Play screen: you picked a box (slot 0-2). */
    static void pickBox(Run r, int slot) {
        if (r.game != 8 || r.a[1] >= 0) return;
        r.a[1] = slot;
        r.win = slot == r.a[2];
        r.mult = 3;
        boxRevealCues(r, r.cues);
        resort(r);
        HudOverlay.vanillaSound("block.note_block.pling", 1.4f, 0.7f);
    }

    static void scratchTile(Run r, int i, long t) {
        if (r.tAt == null || r.tAt[i] < Long.MAX_VALUE / 8) return;
        r.tAt[i] = t;
        HudOverlay.uiSound("static", 1.8f, 0.25f);
        HudOverlay.vanillaSound("block.sand.hit", 1.4f, 0.7f);
        int done = 0;
        for (long v : r.tAt) if (v < Long.MAX_VALUE / 8) done++;
        HudOverlay.vanillaSound("block.note_block.chime", 1f + 0.08f * done, 0.4f);
    }

    static boolean allScratched(Run r) {
        if (r.tAt == null) return true;
        for (long v : r.tAt) if (v >= Long.MAX_VALUE / 8) return false;
        return true;
    }

    static long lastScratch(Run r) {
        long m = 0;
        if (r.tAt != null) for (long v : r.tAt) if (v < Long.MAX_VALUE / 8) m = Math.max(m, v);
        return m;
    }

    static double crashMult(double t) {
        return t < CRASH_T0 ? 1.0 : Math.exp(CRASH_K * (t - CRASH_T0) / 1000.0);
    }

    /** Play screen: CASH OUT pressed at game time t. */
    static boolean cashOut(Run r, long t) {
        if (r.game != 7 || r.cash > 0 || t < CRASH_T0 || t >= crashTime(r.v)) return false;
        r.cash = crashMult(t);
        r.win = true;
        r.mult = r.cash;
        HudOverlay.uiSound("cash", 1f, 0.9f);
        HudOverlay.uiSound("coin", 1.2f, 0.8f);
        HudOverlay.vanillaSound("entity.experience_orb.pickup", 1f, 0.8f);
        return true;
    }

    private static final long ROUL_STOP = 4000;

    private static void buildRoulette(Run r, Random q, List<Cue> c) {
        int idx;
        int ch = r.choice; // -1 = auto (red), 0 red, 1 black, 2 green
        if (r.win) {
            if (ch == 2 || (ch < 0 && q.nextInt(100) < 12)) {
                idx = 0;
                r.mult = 14;
            } else if (ch == 1) {
                idx = 2 + 2 * q.nextInt(9);
                r.mult = 2;
            } else {
                idx = 1 + 2 * q.nextInt(9);
                r.mult = 2;
            }
        } else {
            int bet = ch < 0 ? 0 : ch;
            do {
                idx = q.nextInt(19);
            } while (pocketColor(idx) == bet || (ch < 0 && idx == 0));
        }
        r.a = new int[]{idx};
        cs(c, 200, "whoosh", 1.1f, 0.6f);
        vn(c, 250, "entity.experience_orb.pickup", 1.6f, 0.6f);
        double last = 0;
        for (long tt = 400; tt < ROUL_STOP; tt += 10) {
            double p = (double) tt / ROUL_STOP;
            double gapMs = 60 + 380 * p * p;
            if (tt - last >= gapMs) {
                vn(c, tt, "block.note_block.hat", 1.9f - 0.6f * (float) p, 0.35f);
                last = tt;
            }
        }
        cs(c, 2600, "drum_roll", 1f, 0.6f);
        cs(c, ROUL_STOP, "gold_clink", 0.9f, 0.9f);
        vn(c, ROUL_STOP, "block.note_block.bell", r.win ? 1.5f : 0.6f, 0.9f);
    }

    /** 0 red, 1 black, 2 green */
    static int pocketColor(int idx) {
        return idx == 0 ? 2 : (idx % 2 == 1 ? 0 : 1);
    }

    static double roulWheel(double t) {
        return 1.1 * t / 1000.0;
    }

    static double roulBall(Run r, double t) {
        double sp = Math.PI * 2 / 19;
        double target = roulWheel(Math.min(t, ROUL_STOP)) + (r.a[0] + 0.5) * sp;
        if (t >= ROUL_STOP) return roulWheel(t) + (r.a[0] + 0.5) * sp;
        double p = HudOverlay.clamp01(t / ROUL_STOP);
        return target + Math.PI * 2 * 6 * (1 - (1 - Math.pow(1 - p, 3)));
    }

    private static void buildHorse(Run r, Random q, List<Cue> c) {
        int mine = Math.max(0, r.choice);
        int place = r.win ? 0 : 1 + q.nextInt(3);
        List<Integer> others = new ArrayList<>();
        for (int hn = 0; hn < 4; hn++) if (hn != mine) others.add(hn);
        java.util.Collections.shuffle(others, q);
        int[] order = new int[4]; // order[place] = horse
        int oi = 0;
        for (int p = 0; p < 4; p++) order[p] = p == place ? mine : others.get(oi++);
        int[] finish = new int[4];
        int[] fTimes = {3700, 3920, 4140, 4360};
        for (int p = 0; p < 4; p++) finish[order[p]] = fTimes[p];
        r.a = finish;
        r.b = order;
        r.mult = 3;
        vn(c, 200, "block.note_block.pling", 1f, 0.7f);
        vn(c, 400, "block.note_block.pling", 1f, 0.7f);
        vn(c, 600, "block.bell.use", 1.2f, 0.9f);
        cs(c, 620, "horn", 1.2f, 0.6f);
        vn(c, 700, "entity.horse.angry", 1f, 0.6f);
        for (long tt = 750; tt < 4300; tt += 210) vn(c, tt, "entity.horse.gallop", 0.9f + 0.2f * (float) Math.sin(tt / 300.0), 0.45f);
        cs(c, 1800, "crowd", 1f, 0.6f);
        cs(c, 2600, "riser", 1f, 0.5f);
        cs(c, 3000, "drum_roll", 1f, 0.6f);
        cs(c, 3700, "cymbal", 1f, 0.7f);
        vn(c, 3720, "entity.horse.ambient", 1f, 0.8f);
    }

    // ================================================================ drawing
    static void renderActive(GuiGraphicsExtractor g) {
        Run r = active;
        if (r == null) return;
        Minecraft mc = Minecraft.getInstance();
        render(g, r, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(), System.currentTimeMillis());
    }

    static void render(GuiGraphicsExtractor g, Run r, int w, int h, long now) {
        Font font = Minecraft.getInstance().font;
        double t = r.idle ? 0 : now - r.start;
        if (!r.idle && (t < 0 || t >= TOTAL)) return;
        double fade = r.idle ? 1.0 : HudOverlay.clamp01(Math.min(t / 300.0, (TOTAL - t) / 400.0));
        int col = COLORS[r.game];
        g.fill(0, 0, w, h, HudOverlay.argb(0x05030C, 0.45 * fade));

        int pw = (int) Math.min(w * 0.66, h * 1.15);
        int ph = (int) Math.min(h * 0.74, pw * 0.8);
        int cx = w / 2;
        int cy = (int) (h * 0.47);
        double pop = r.idle ? 1.0 : HudOverlay.easeOutBack(HudOverlay.clamp01(t / 450.0));
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate(cx, cy);
        m.scale((float) Math.max(0.01, pop), (float) Math.max(0.01, pop));
        m.translate(-cx, -cy);

        int x1 = cx - pw / 2, y1 = cy - ph / 2, x2 = x1 + pw, y2 = y1 + ph;
        g.fill(x1, y1, x2, y2, HudOverlay.argb(0x0A0C1C, 0.93 * fade));
        frame(g, x1, y1, x2, y2, col, now, fade);
        int hh = 16;
        g.fill(x1 + 1, y1 + 1, x2 - 1, y1 + hh, HudOverlay.argb(HudOverlay.lerpRgb(0x0A0C1C, col, 0.25), fade));
        HudOverlay.centered(g, font, "GAMBLE: " + NAMES[r.game], x1 + pw * 0.33, y1 + hh / 2.0 + 0.5, 1.0f, HudOverlay.argb(0xFFFFFF, fade));
        int fs = hh - 4;
        String bet = r.interactive ? "YOUR BET " + PayParser.format(r.amount) : r.player + "  bets " + PayParser.format(r.amount);
        int bx = x2 - 6 - font.width(bet);
        g.text(font, bet, bx, y1 + 4, HudOverlay.argb(0xFFE08A, fade), true);
        HudOverlay.face(g, font, r.player, bx - fs - 4, y1 + 2, fs, fade, 0x0A0C1C);

        double ax = x1 + 8, ay = y1 + hh + 6, aw = pw - 16, ah = ph - hh - 22;
        switch (r.game) {
            case 0 -> drawSlots(g, font, r, ax, ay, aw, ah, t, fade, col);
            case 1 -> drawWheel(g, font, r, ax, ay, aw, ah, t, fade);
            case 2 -> drawCoin(g, font, r, ax, ay, aw, ah, t, fade);
            case 3 -> drawDice(g, font, r, ax, ay, aw, ah, t, fade);
            case 4 -> drawCard(g, font, r, ax, ay, aw, ah, t, fade);
            case 5 -> drawPlinko(g, font, r, ax, ay, aw, ah, t, fade);
            case 6 -> drawScratch(g, font, r, ax, ay, aw, ah, t, fade);
            case 7 -> drawCrash(g, font, r, ax, ay, aw, ah, t, fade);
            case 8 -> drawBoxes(g, font, r, ax, ay, aw, ah, t, fade);
            case 9 -> drawRoulette(g, font, r, ax, ay, aw, ah, t, fade);
            default -> drawHorse(g, font, r, ax, ay, aw, ah, t, fade);
        }
        String foot = r.interactive ? "PLAY MONEY  |  " + (realOdds ? "real odds" : "win chance " + winChance + "%")
            : (realOdds ? "REAL ODDS " : "WIN CHANCE ") + chancePct(r.game) + "%" + (r.test ? "   (test)" : "");
        g.text(font, foot, x1 + 6, y2 - 11, HudOverlay.argb(0x7F8CC0, fade), false);
        m.popMatrix();

        if (!r.idle && t >= PLAY_MS) drawResult(g, font, r, w, h, t - PLAY_MS, fade, x1, y1, x2, y2);
    }

    private static void frame(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int col, long now, double a) {
        double pulse = 0.6 + 0.3 * Math.sin(now / 300.0);
        g.fill(x1, y1, x2, y1 + 1, HudOverlay.argb(col, pulse * a));
        g.fill(x1, y2 - 1, x2, y2, HudOverlay.argb(col, pulse * a));
        g.fill(x1, y1, x1 + 1, y2, HudOverlay.argb(col, pulse * a));
        g.fill(x2 - 1, y1, x2, y2, HudOverlay.argb(col, pulse * a));
        int step = 10;
        long phase = now / 90;
        int idx = 0;
        for (int x = x1 + 4; x < x2 - 4; x += step, idx++) {
            boolean lit = ((idx + phase) % 3) == 0;
            g.fill(x, y1 - 3, x + 3, y1 - 1, HudOverlay.argb(lit ? 0xFFFFFF : col, a * (lit ? 1 : 0.4)));
            g.fill(x, y2 + 1, x + 3, y2 + 3, HudOverlay.argb(lit ? 0xFFFFFF : col, a * (lit ? 1 : 0.4)));
        }
    }

    private static void drawResult(GuiGraphicsExtractor g, Font font, Run r, int w, int h, double rt, double fade,
                                   int x1, int y1, int x2, int y2) {
        double cx = w / 2.0, cy = h * 0.47;
        double pop = HudOverlay.easeOutBack(HudOverlay.clamp01(rt / 400.0));
        if (r.win) {
            if (rt < 250) g.fill(0, 0, w, h, HudOverlay.argb(0xFFFFFF, 0.6 * (1 - rt / 250.0) * fade));
            for (int i = 0; i < 16; i++) {
                double an = i * Math.PI * 2 / 16 + rt / 1500.0;
                for (double rr = 20; rr < Math.max(w, h) * 0.6; rr += 12) {
                    g.fill((int) (cx + Math.cos(an) * rr), (int) (cy + Math.sin(an) * rr),
                        (int) (cx + Math.cos(an) * rr) + 3, (int) (cy + Math.sin(an) * rr) + 3, HudOverlay.argb(0xFFE08A, 0.12 * fade));
                }
            }
            Random q = new Random(r.seed + 3);
            double tt = rt / 1000.0;
            for (int i = 0; i < 90; i++) {
                double an = q.nextDouble() * Math.PI * 2;
                double sp = 80 + q.nextDouble() * 260;
                double x = cx + Math.cos(an) * sp * tt;
                double y = cy + Math.sin(an) * sp * tt + 160 * tt * tt;
                int c = HudOverlay.hsv(q.nextFloat(), 0.7f, 1f);
                g.fill((int) x, (int) y, (int) x + 3, (int) y + 4, HudOverlay.argb(c, fade));
            }
            g.fill(x1, (int) (cy - 26), x2, (int) (cy + 26), HudOverlay.argb(0x000000, 0.55 * fade));
            String head = r.interactive ? "YOU WIN!" : r.player + " WINS!";
            float sc = (float) (Math.min(3.6, (x2 - x1 - 20) / (double) Math.max(1, font.width(head))) * pop * (1 + 0.04 * Math.sin(rt / 90.0)));
            int rc = HudOverlay.hsv((float) ((rt / 700.0) % 1.0), 0.55f, 1f);
            HudOverlay.centered(g, font, head, cx, cy - 8, sc, HudOverlay.argb(rc, fade));
            String sub = r.interactive ? "x" + fmtMult(r.mult) + "   +" + PayParser.format(r.amount * r.mult - r.amount)
                : "x" + fmtMult(r.mult) + (boost ? "   ->   " + PayParser.format(Math.min(r.amount * r.mult, 1e12)) + " SHOW!" : "");
            HudOverlay.centered(g, font, sub, cx, cy + 14, (float) (1.6 * pop), HudOverlay.argb(0xFFD700, fade));
        } else {
            double shake = rt < 400 ? Math.sin(rt / 25.0) * 4 * (1 - rt / 400.0) : 0;
            g.fill(x1, y1, x2, y2, HudOverlay.argb(0x200008, 0.45 * fade));
            g.fill(x1, (int) (cy - 24), x2, (int) (cy + 24), HudOverlay.argb(0x000000, 0.6 * fade));
            String head = r.interactive ? "YOU LOSE!" : r.player + " LOST!";
            float sc = (float) (Math.min(3.4, (x2 - x1 - 20) / (double) Math.max(1, font.width(head))) * pop);
            HudOverlay.centered(g, font, head, cx + shake, cy - 7, sc, HudOverlay.argb(0xFF4040, fade));
            HudOverlay.centered(g, font, r.interactive ? "-" + PayParser.format(r.amount) + "   the house wins" : "the house wins. better luck next time", cx, cy + 14, 1.1f, HudOverlay.argb(0xC8A0A0, fade));
        }
    }

    static String fmtMult(double m) {
        return m == Math.rint(m) ? String.valueOf((long) m) : String.format(Locale.ROOT, "%.2f", m);
    }

    // ------------------------------------------------ symbols: 0 "7", 1 "$", 2 star, 3 BAR, 4 payer face
    private static void sym(GuiGraphicsExtractor g, Font f, Run r, int k, double cx, double cy, double size, double a) {
        if (a <= 0.02) return;
        switch (k) {
            case 0 -> HudOverlay.centered(g, f, "7", cx, cy, (float) (size / 8.0), HudOverlay.argb(0xE8202A, a));
            case 1 -> HudOverlay.centered(g, f, "$", cx, cy, (float) (size / 8.0), HudOverlay.argb(0x1FA83C, a));
            case 2 -> HudOverlay.centered(g, f, STAR, cx, cy, (float) (size / 8.0), HudOverlay.argb(0xE8A800, a));
            case 3 -> {
                g.fill((int) (cx - size * 0.45), (int) (cy - size * 0.22), (int) (cx + size * 0.45), (int) (cy + size * 0.22), HudOverlay.argb(0x202028, a));
                HudOverlay.centered(g, f, "BAR", cx, cy, (float) (size / 22.0), HudOverlay.argb(0xFFFFFF, a));
            }
            default -> {
                int s = (int) (size * 0.8);
                HudOverlay.face(g, f, r.player, (int) (cx - s / 2.0), (int) (cy - s / 2.0), s, a, 0xF4F1E8);
            }
        }
    }

    private static int hashSym(Run r, int reel, long n) {
        long hsh = (n * 2654435761L) ^ (reel * 40503L) ^ r.seed;
        hsh ^= (hsh >>> 17);
        return (int) Math.floorMod(hsh, 5L);
    }

    // ------------------------------------------------ 0: SLOT MACHINE
    private static void drawSlots(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a, int col) {
        double rw = w * 0.2, rh = h * 0.7, gap = w * 0.04;
        double total = 3 * rw + 2 * gap;
        double x0 = x + (w - total) / 2 - w * 0.05;
        double ry = y + (h - rh) / 2;
        double symH = rh / 3;
        g.fill((int) (x0 - 8), (int) (ry - 10), (int) (x0 + total + 8), (int) (ry + rh + 10), HudOverlay.argb(0x5A0E6E, a));
        g.fill((int) (x0 - 6), (int) (ry - 8), (int) (x0 + total + 6), (int) (ry + rh + 8), HudOverlay.argb(0x2A0838, a));
        for (int i = 0; i < 3; i++) {
            double rx = x0 + i * (rw + gap);
            g.fill((int) rx - 1, (int) ry - 1, (int) (rx + rw) + 1, (int) (ry + rh) + 1, HudOverlay.argb(0xFFD700, a));
            g.fill((int) rx, (int) ry, (int) (rx + rw), (int) (ry + rh), HudOverlay.argb(0xF4F1E8, a));
            double mid = ry + rh / 2;
            long stop = SLOT_STOP[i];
            if (t < stop) {
                double pos = Math.max(0, t - 300) / 42.0;
                long base = (long) Math.floor(pos);
                double off = pos - base;
                for (int k = -2; k <= 2; k++) {
                    double scy = mid + (k + off) * symH;
                    double edge = Math.min(scy - ry, ry + rh - scy) / (symH * 0.5);
                    if (edge <= 0) continue;
                    sym(g, f, r, hashSym(r, i, base - k), rx + rw / 2, scy, symH * 0.75, a * Math.min(1, edge) * 0.85);
                }
            } else {
                double since = t - stop;
                double bounce = since < 260 ? -Math.sin(since / 260.0 * Math.PI) * symH * 0.12 : 0;
                int fin = r.a[i];
                sym(g, f, r, fin, rx + rw / 2, mid + bounce, symH * 0.8, a);
                sym(g, f, r, (fin + 2) % 5, rx + rw / 2, mid - symH + bounce, symH * 0.7, a * 0.55);
                sym(g, f, r, (fin + 4) % 5, rx + rw / 2, mid + symH + bounce, symH * 0.7, a * 0.55);
            }
            g.fill((int) rx, (int) ry, (int) (rx + rw), (int) (ry + symH * 0.35), HudOverlay.argb(0x000000, 0.25 * a));
            g.fill((int) rx, (int) (ry + rh - symH * 0.35), (int) (rx + rw), (int) (ry + rh), HudOverlay.argb(0x000000, 0.25 * a));
        }
        double ly = ry + rh / 2;
        g.fill((int) (x0 - 6), (int) ly, (int) (x0 + total + 6), (int) ly + 1, HudOverlay.argb(0xFF3030, 0.7 * a));
        if (t >= SLOT_STOP[2] && r.win && ((int) (t / 150)) % 2 == 0) {
            g.fill((int) (x0 - 4), (int) (ly - symH / 2), (int) (x0 + total + 4), (int) (ly - symH / 2) + 2, HudOverlay.argb(0xFFE060, a));
            g.fill((int) (x0 - 4), (int) (ly + symH / 2), (int) (x0 + total + 4), (int) (ly + symH / 2) + 2, HudOverlay.argb(0xFFE060, a));
        }
        // lever
        double lx = x0 + total + 18;
        double pull = t < 250 ? 0 : t < 600 ? Math.sin((t - 250) / 350.0 * Math.PI) : 0;
        double ang = -0.6 + pull * 1.6;
        double len = rh * 0.6;
        double kx = lx + Math.sin(ang) * len * 0.3, ky = ly - Math.cos(ang) * len;
        for (int s = 0; s <= 10; s++) {
            double q = s / 10.0;
            g.fill((int) (lx + (kx - lx) * q) - 1, (int) (ly + (ky - ly) * q) - 1, (int) (lx + (kx - lx) * q) + 2, (int) (ly + (ky - ly) * q) + 2, HudOverlay.argb(0xC0C0C8, a));
        }
        HudOverlay.disc(g, kx, ky, Math.max(3, rh * 0.07), 0xE53935, a);
        HudOverlay.disc(g, lx, ly, Math.max(3, rh * 0.05), 0x707078, a);
        HudOverlay.centered(g, f, "JACKPOT", x0 + total / 2, ry - 15, 1.1f, HudOverlay.argb(((int) (t / 200)) % 2 == 0 ? 0xFFD700 : col, a));
    }

    // ------------------------------------------------ 1: SPIN THE WHEEL
    private static int wheelColor(int i) {
        double m = WHEEL_MULT[i];
        if (m == 2) return 0x3CC8FF;
        if (m == 3) return 0x55FF88;
        if (m == 5) return 0xFFB347;
        if (m == 10) return 0xFF4FD8;
        return WHEEL_LABELS[i].equals("BUST") ? 0x18181E : 0x6A1A2E;
    }

    private static void drawWheel(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double R = Math.min(w, h) * 0.44;
        double cx = x + w / 2, cy = y + h / 2 + R * 0.06;
        double rot = wheelRot(r, t);
        double sp = Math.PI * 2 / 12;
        HudOverlay.disc(g, cx, cy, R * 1.07, 0xB8860B, a);
        HudOverlay.disc(g, cx, cy, R * 1.02, 0x2A1A08, a);
        for (double rr = 5; rr <= R; rr += 4) {
            int n = Math.max(8, (int) (2 * Math.PI * rr / 4));
            for (int i = 0; i < n; i++) {
                double an = i * Math.PI * 2 / n;
                int seg = Math.floorMod((int) Math.floor((an - rot) / sp), 12);
                double edge = ((an - rot) / sp) - Math.floor((an - rot) / sp);
                int c = (edge < 0.04 || edge > 0.96) ? 0xFFE9A0 : wheelColor(seg);
                int px = (int) (cx + Math.cos(an) * rr), py = (int) (cy + Math.sin(an) * rr);
                g.fill(px, py, px + 4, py + 4, HudOverlay.argb(c, a));
            }
        }
        for (int i = 0; i < 12; i++) {
            double an = rot + (i + 0.5) * sp;
            HudOverlay.centered(g, f, WHEEL_LABELS[i], cx + Math.cos(an) * R * 0.68, cy + Math.sin(an) * R * 0.68,
                (float) Math.max(0.6, R / 75.0), HudOverlay.argb(0xFFFFFF, a));
        }
        for (int i = 0; i < 24; i++) {
            double an = i * Math.PI * 2 / 24 + t / 400.0;
            boolean lit = ((i + (int) (t / 120)) % 2) == 0;
            HudOverlay.disc(g, cx + Math.cos(an) * R * 1.045, cy + Math.sin(an) * R * 1.045, Math.max(1.5, R * 0.025), lit ? 0xFFFFFF : 0xB8860B, a);
        }
        int fs = (int) (R * 0.34);
        HudOverlay.disc(g, cx, cy, fs * 0.75, 0xFFD700, a);
        HudOverlay.face(g, f, r.player, (int) (cx - fs / 2.0), (int) (cy - fs / 2.0), fs, a, 0x0A0C1C);
        double py = cy - R * 1.12;
        double wob = t < WHEEL_STOP ? Math.sin(t / 30.0) * 1.5 : 0;
        for (int row = 0; row < 12; row++) {
            int half = Math.max(1, 9 - row * 3 / 4);
            g.fill((int) (cx - half + wob), (int) (py + row), (int) (cx + half + wob), (int) (py + row + 1), HudOverlay.argb(0xFFFFFF, a));
        }
        if (t >= WHEEL_STOP) {
            String lab = WHEEL_LABELS[r.a[0]];
            HudOverlay.centered(g, f, lab, cx, y + 6, 1.6f, HudOverlay.argb(r.win ? 0x55FF88 : 0xFF4040, a));
        }
    }

    // ------------------------------------------------ 2: COIN FLIP
    private static void drawCoin(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double R = Math.min(w, h) * 0.2;
        double cx = x + w / 2, ground = y + h * 0.82;
        double p = HudOverlay.clamp01((t - 300) / 3000.0);
        double height = Math.sin(Math.PI * p) * h * 0.5;
        double ang = p * r.a[0] * Math.PI;
        double settle = t > 3300 ? Math.sin((t - 3300) / 60.0) * Math.exp(-(t - 3300) / 180.0) * 0.4 : 0;
        double sy = Math.abs(Math.cos(ang)) * (1 - Math.abs(settle) * 0.3);
        boolean heads = Math.cos(ang) >= 0;
        double cy = ground - R - height;
        double shadow = 1 - height / (h * 0.55);
        HudOverlay.ellipse(g, cx, ground + 2, R * (0.5 + 0.5 * shadow), R * 0.18, 0x000000, a * 0.35 * shadow);
        double ry = Math.max(1.5, R * sy);
        HudOverlay.ellipse(g, cx, cy + 2, R, ry, 0x8A6A10, a);
        HudOverlay.ellipse(g, cx, cy, R, ry, 0xFFC83C, a);
        HudOverlay.ellipse(g, cx, cy, R * 0.86, ry * 0.86, heads ? 0xFFD966 : 0xD9A515, a);
        if (sy > 0.25) {
            Matrix3x2fStack m = g.pose();
            m.pushMatrix();
            m.translate((float) cx, (float) cy);
            m.scale(1f, (float) sy);
            if (heads) {
                int fs = (int) (R * 1.0);
                HudOverlay.face(g, f, r.player, -fs / 2, -fs / 2, fs, a, 0xFFD966);
            } else {
                HudOverlay.centered(g, f, "X", 0, 0, (float) (R / 6.0), HudOverlay.argb(0x6A4A00, a));
            }
            m.popMatrix();
        }
        HudOverlay.centered(g, f, r.choice < 0 ? "HEADS = WIN    TAILS = LOSE" : "YOUR CALL: " + (r.choice == 0 ? "HEADS" : "TAILS"), cx, y + 6, 1.0f, HudOverlay.argb(0xC8D0E8, a));
        if (t >= 3300) {
            HudOverlay.centered(g, f, heads ? "HEADS!" : "TAILS!", cx, y + 20, 2.0f, HudOverlay.argb(r.win ? 0x55FF88 : 0xFF4040, a));
        }
    }

    // ------------------------------------------------ 3: DICE DUEL
    private static final int[][] PIPS = {{}, {4}, {0, 8}, {0, 4, 8}, {0, 2, 6, 8}, {0, 2, 4, 6, 8}, {0, 2, 3, 5, 6, 8}};

    private static void die(GuiGraphicsExtractor g, double cx, double cy, double s, int v, double rot, int bodyCol, int pipCol, double a) {
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) cx, (float) cy);
        m.rotate((float) rot);
        int hs = (int) (s / 2);
        g.fill(-hs + 2, -hs + 3, hs + 2, hs + 3, HudOverlay.argb(0x000000, 0.3 * a));
        g.fill(-hs, -hs, hs, hs, HudOverlay.argb(bodyCol, a));
        g.fill(-hs, -hs, hs, -hs + 2, HudOverlay.argb(0xFFFFFF, 0.5 * a));
        int pr = Math.max(1, (int) (s * 0.08));
        for (int idx : PIPS[Math.max(1, Math.min(6, v))]) {
            double px = (idx % 3 - 1) * s * 0.28, py = (idx / 3 - 1) * s * 0.28;
            g.fill((int) px - pr, (int) py - pr, (int) px + pr, (int) py + pr, HudOverlay.argb(pipCol, a));
        }
        m.popMatrix();
    }

    private static void drawDice(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double s = Math.min(w * 0.2, h * 0.36);
        double ground = y + h * 0.66;
        long[] stop = {2400, 3500};
        String[] who = {r.player, "HOUSE"};
        for (int d = 0; d < 2; d++) {
            double dx = x + w * (d == 0 ? 0.28 : 0.72);
            double cy, rot;
            int v;
            if (t < stop[d]) {
                double tt = Math.max(0, t - 300);
                double bounce = Math.abs(Math.sin(tt / 170.0)) * s * 0.7 * Math.max(0.15, 1 - tt / (stop[d] - 300));
                cy = ground - bounce;
                rot = tt / 90.0 * (d == 0 ? 1 : -1);
                v = 1 + (int) Math.floorMod((long) (tt / 85) * 7 + d * 3 + r.seed, 6L);
            } else {
                double since = t - stop[d];
                cy = ground;
                rot = since < 200 ? Math.sin(since / 30.0) * 0.08 * (1 - since / 200.0) : 0;
                v = r.a[d];
            }
            boolean winner = t >= stop[1] && ((d == 0) == r.win);
            if (winner && ((int) (t / 140)) % 2 == 0) {
                g.fill((int) (dx - s * 0.75), (int) (ground - s * 0.75), (int) (dx + s * 0.75), (int) (ground + s * 0.75), HudOverlay.argb(0xFFE060, 0.25 * a));
            }
            die(g, dx, cy, s, v, rot, d == 0 ? 0xF4F1E8 : 0xC8202A, d == 0 ? 0x202028 : 0xFFFFFF, a);
            if (d == 0) {
                int fs = (int) (s * 0.4);
                HudOverlay.face(g, f, r.player, (int) (dx - fs / 2.0), (int) (y + 4), fs, a, 0x0A0C1C);
            } else {
                HudOverlay.centered(g, f, "HOUSE", dx, y + 4 + s * 0.2, 1.3f, HudOverlay.argb(0xFF8080, a));
            }
            HudOverlay.centered(g, f, who[d], dx, ground + s * 0.75, 1.0f, HudOverlay.argb(0xC8D0E8, a));
            if (t >= stop[d]) HudOverlay.centered(g, f, String.valueOf(r.a[d]), dx, ground + s * 0.75 + 12, 1.6f, HudOverlay.argb(0xFFFFFF, a));
        }
        HudOverlay.centered(g, f, "VS", x + w / 2, ground, 2.2f, HudOverlay.argb(0xFFD700, a * (0.7 + 0.3 * Math.sin(t / 150.0))));
    }

    // ------------------------------------------------ 4: HIGH CARD
    private static void card(GuiGraphicsExtractor g, Font f, double cx, double cy, double cw, double ch, int rank, int suit, double flipP, double a) {
        double sx = Math.abs(Math.cos(Math.PI * flipP));
        boolean face = flipP >= 0.5;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) cx, (float) cy);
        m.scale((float) Math.max(0.02, sx), 1f);
        int hw = (int) (cw / 2), hh = (int) (ch / 2);
        g.fill(-hw + 2, -hh + 3, hw + 2, hh + 3, HudOverlay.argb(0x000000, 0.35 * a));
        g.fill(-hw, -hh, hw, hh, HudOverlay.argb(face ? 0xFAFAF5 : 0x3A1E6E, a));
        if (!face) {
            g.fill(-hw + 3, -hh + 3, hw - 3, hh - 3, HudOverlay.argb(0x5A2EA0, a));
            for (int yy = -hh + 6; yy < hh - 6; yy += 6) {
                for (int xx = -hw + 6 + ((yy / 6) % 2 == 0 ? 0 : 3); xx < hw - 6; xx += 6) {
                    g.fill(xx, yy, xx + 2, yy + 2, HudOverlay.argb(0xFFD700, 0.6 * a));
                }
            }
        } else {
            int sc = suit < 2 ? 0xD01020 : 0x101018;
            g.text(f, RANKS[rank], -hw + 3, -hh + 3, HudOverlay.argb(sc, a), false);
            g.text(f, SUITS[suit], -hw + 3, -hh + 12, HudOverlay.argb(sc, a), false);
            HudOverlay.centered(g, f, SUITS[suit], 0, -ch * 0.08, (float) (cw / 18.0), HudOverlay.argb(sc, a));
            HudOverlay.centered(g, f, RANKS[rank], 0, ch * 0.24, (float) (cw / 26.0), HudOverlay.argb(sc, a));
        }
        m.popMatrix();
    }

    private static void drawCard(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double ch = h * 0.66, cw = ch * 0.68;
        double cy = y + h * 0.5;
        long[] flip = {1500, 3300};
        long[] in = {200, 450};
        for (int i = 0; i < 2; i++) {
            double targetX = x + w * (i == 0 ? 0.3 : 0.7);
            double sl = HudOverlay.easeOutBack(HudOverlay.clamp01((t - in[i]) / 350.0));
            double cx = (x + w / 2) + (targetX - (x + w / 2)) * sl;
            double ccy = cy - (1 - sl) * h * 0.6;
            double fp = HudOverlay.clamp01((t - flip[i]) / 380.0);
            boolean win = t >= flip[1] + 380 && ((i == 0) == r.win);
            if (win && ((int) (t / 140)) % 2 == 0) {
                g.fill((int) (cx - cw / 2 - 4), (int) (ccy - ch / 2 - 4), (int) (cx + cw / 2 + 4), (int) (ccy + ch / 2 + 4), HudOverlay.argb(0xFFE060, 0.5 * a));
            }
            if (t >= in[i]) card(g, f, cx, ccy, cw, ch, r.a[i], r.a[2 + i], fp, a);
            String lab = i == 0 ? r.player : "DEALER";
            HudOverlay.centered(g, f, lab, targetX, cy + ch / 2 + 9, 1.0f, HudOverlay.argb(0xC8D0E8, a));
        }
        int fs = (int) (h * 0.14);
        HudOverlay.face(g, f, r.player, (int) (x + w * 0.3 - fs / 2.0), (int) (y + 1), fs, a, 0x0A0C1C);
        HudOverlay.centered(g, f, "HIGHER CARD WINS", x + w / 2, y + 6, 1.0f, HudOverlay.argb(0xFFD700, a));
        if (t > 2100 && t < flip[1]) {
            HudOverlay.centered(g, f, "...", x + w * 0.7, cy, 3f, HudOverlay.argb(0xFFFFFF, a * (0.5 + 0.5 * Math.sin(t / 80.0))));
        }
    }

    // ------------------------------------------------ 5: PLINKO
    private static void drawPlinko(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double sx = Math.min(w * 0.085, h * 0.095), sy = h * 0.083;
        double cx = x + w / 2, y0 = y + h * 0.1;
        for (int j = 0; j < 8; j++) {
            for (int k = 0; k <= j + 1; k++) {
                double px = cx + (k - (j + 1) / 2.0) * sx;
                double py = y0 + j * sy;
                HudOverlay.disc(g, px, py, Math.max(1.5, sx * 0.09), 0xC8D0E8, a);
            }
        }
        double slotY = y0 + 8 * sy + sy * 0.15;
        long land = PLINKO_T0 + 8 * PLINKO_ROW;
        for (int s = 0; s < 9; s++) {
            double sxc = cx + (s - 4) * sx;
            double m = PLINKO_MULT[s];
            int c = m >= 10 ? 0xFF4FD8 : m >= 3 ? 0xFFB347 : m >= 2 ? 0x55FF88 : 0x6A1A2E;
            boolean hit = t >= land && s == r.a[0];
            double al = hit && ((int) (t / 120)) % 2 == 0 ? 1 : 0.8;
            g.fill((int) (sxc - sx * 0.46), (int) slotY, (int) (sxc + sx * 0.46), (int) (slotY + sy * 1.2), HudOverlay.argb(hit ? 0xFFFFFF : c, a * al));
            String lab = m > 0 ? "x" + fmtMult(m) : "0";
            HudOverlay.centered(g, f, lab, sxc, slotY + sy * 0.6, (float) Math.max(0.5, sx / 26.0), HudOverlay.argb(hit ? 0x000000 : 0xFFFFFF, a));
        }
        // ball
        double bx, by;
        int[] mv = r.b;
        if (t < PLINKO_T0) {
            bx = cx;
            by = y0 - sy + (t / PLINKO_T0) * sy * 0.6 - sy * 0.3;
        } else {
            double rows = (t - PLINKO_T0) / PLINKO_ROW;
            int j = (int) Math.min(8, Math.floor(rows));
            double q = Math.min(1, rows - j);
            int rights = 0;
            for (int k = 0; k < j && k < 8; k++) rights += mv[k];
            double xj = cx + (rights - j / 2.0) * sx;
            double yj = y0 + (j - 1) * sy + sy * 0.55;
            if (j >= 8) {
                bx = xj;
                by = Math.min(slotY + sy * 0.4, yj + q * sy * 0.6);
            } else {
                double xn = cx + (rights + mv[j] - (j + 1) / 2.0) * sx;
                double yn = yj + sy;
                bx = xj + (xn - xj) * q;
                by = yj + (yn - yj) * q - Math.sin(Math.PI * q) * sy * 0.45;
            }
        }
        HudOverlay.disc(g, bx, by, Math.max(2.5, sx * 0.22), 0xFFD700, a);
        HudOverlay.disc(g, bx - 1, by - 1, Math.max(1, sx * 0.08), 0xFFFFFF, a);
        HudOverlay.centered(g, f, "DROP!", cx, y + 3, 1.0f, HudOverlay.argb(0x55FF88, a));
    }

    // ------------------------------------------------ 6: SCRATCH CARD
    private static void drawScratch(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double ts = Math.min(w * 0.18, h * 0.27);
        double gap = Math.max(3, ts * 0.08);
        double gw = 3 * ts + 2 * gap;
        double gx = x + (w - gw) / 2, gy = y + (h - gw) / 2 + 4;
        g.fill((int) (gx - 8), (int) (gy - 16), (int) (gx + gw + 8), (int) (gy + gw + 8), HudOverlay.argb(0xB8860B, a));
        g.fill((int) (gx - 6), (int) (gy - 14), (int) (gx + gw + 6), (int) (gy + gw + 6), HudOverlay.argb(0x1E5A3A, a));
        HudOverlay.centered(g, f, r.tAt != null && !allScratched(r) ? "CLICK THE TILES TO SCRATCH" : "MATCH 3 TO WIN", gx + gw / 2, gy - 8, 1.0f, HudOverlay.argb(0xFFD700, a));
        int winSym = -1;
        if (r.win) {
            int[] cnt = new int[5];
            for (int s : r.a) cnt[s]++;
            for (int k = 0; k < 5; k++) if (cnt[k] >= 3) winSym = k;
        }
        for (int i = 0; i < 9; i++) {
            double tx = gx + (i % 3) * (ts + gap), ty = gy + (i / 3) * (ts + gap);
            g.fill((int) tx, (int) ty, (int) (tx + ts), (int) (ty + ts), HudOverlay.argb(0xF4F1E8, a));
            boolean glow = t >= PLAY_MS - 900 && r.a[i] == winSym && ((int) (t / 130)) % 2 == 0;
            if (glow) g.fill((int) tx, (int) ty, (int) (tx + ts), (int) (ty + ts), HudOverlay.argb(0xFFE060, 0.6 * a));
            sym(g, f, r, r.a[i], tx + ts / 2, ty + ts / 2, ts * 0.8, a);
            double st = r.tAt != null ? r.tAt[i] : SCRATCH_T0 + r.b[i] * SCRATCH_STEP;
            double rem = 1 - HudOverlay.clamp01((t - st) / SCRATCH_DUR);
            if (rem > 0) {
                double left = tx + ts * (1 - rem);
                g.fill((int) left, (int) ty, (int) (tx + ts), (int) (ty + ts), HudOverlay.argb(0xA8ACB6, a));
                for (int k = 0; k < 4; k++) {
                    double yy = ty + ts * (0.2 + 0.2 * k);
                    g.fill((int) left, (int) yy, (int) (tx + ts), (int) yy + 1, HudOverlay.argb(0xD0D4DC, a));
                }
                if (rem < 0.999) {
                    for (int k = 0; k < 6; k++) {
                        double yy = ty + ts * k / 6.0;
                        int jag = (int) ((k % 2) * 3);
                        g.fill((int) left - jag, (int) yy, (int) left, (int) (yy + ts / 6.0), HudOverlay.argb(0xA8ACB6, a));
                    }
                    double coinY = ty + ts * (0.5 + 0.35 * Math.sin((t - st) / 30.0));
                    HudOverlay.disc(g, left, coinY, Math.max(3, ts * 0.13), 0xFFC83C, a);
                    for (int k = 0; k < 3; k++) {
                        g.fill((int) (left + 2 + k * 3), (int) (coinY + k * 2 - 3), (int) (left + 4 + k * 3), (int) (coinY + k * 2 - 1), HudOverlay.argb(0xD0D4DC, a));
                    }
                } else {
                    HudOverlay.centered(g, f, "?", tx + ts / 2, ty + ts / 2, (float) (ts / 14.0), HudOverlay.argb(0x7A7F8A, a));
                }
            }
        }
    }

    // ------------------------------------------------ 7: CRASH
    private static void drawCrash(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double gx = x + 22, gy = y + 6, gw = w - 30, gh = h - 22;
        g.fill((int) gx, (int) gy, (int) (gx + gw), (int) (gy + gh), HudOverlay.argb(0x070914, a));
        for (int i = 1; i <= 4; i++) {
            double yy = gy + gh - gh * i / 4.0;
            g.fill((int) gx, (int) yy, (int) (gx + gw), (int) yy + 1, HudOverlay.argb(0x2A3060, a));
            double mv = Math.pow(10, i / 4.0);
            g.text(f, "x" + String.format(Locale.ROOT, "%.1f", mv), (int) (gx - 21), (int) yy - 4, HudOverlay.argb(0x7F8CC0, a), false);
        }
        double lineM = r.interactive ? (r.cash > 0 ? r.cash : 0) : 2.0;
        if (lineM > 0) {
            double y2 = gy + gh - gh * Math.min(1, Math.log10(lineM));
            for (int xx = (int) gx; xx < gx + gw; xx += 6) g.fill(xx, (int) y2, xx + 3, (int) y2 + 1, HudOverlay.argb(0x55FF88, 0.8 * a));
            g.text(f, r.interactive ? "YOU CASHED" : "x2 CASH-OUT", (int) (gx + gw - 66), (int) (y2 - 10), HudOverlay.argb(0x55FF88, a), false);
        }
        long tc = crashTime(r.v);
        boolean crashed = t >= tc;
        double tEnd = Math.min(t, tc);
        double tx = 0, ty = 0;
        int lineCol = crashed ? 0xFF3030 : 0xFFD700;
        double prevX = gx, prevY = gy + gh;
        for (double tt = CRASH_T0; tt <= tEnd; tt += 40) {
            double m = Math.exp(CRASH_K * (tt - CRASH_T0) / 1000.0);
            double px = gx + gw * (tt - CRASH_T0) / (4500.0 - CRASH_T0);
            double py = gy + gh - gh * Math.min(1, Math.log10(m));
            for (int s = 0; s <= 4; s++) {
                double qx = prevX + (px - prevX) * s / 4.0, qy = prevY + (py - prevY) * s / 4.0;
                g.fill((int) qx, (int) qy, (int) qx + 2, (int) qy + 2, HudOverlay.argb(lineCol, a));
            }
            g.fill((int) px, (int) py + 2, (int) px + 2, (int) (gy + gh), HudOverlay.argb(lineCol, 0.10 * a));
            prevX = px;
            prevY = py;
            tx = px;
            ty = py;
        }
        double mNow = t < CRASH_T0 ? 1.0 : Math.exp(CRASH_K * (tEnd - CRASH_T0) / 1000.0);
        if (crashed) mNow = r.v;
        if (t >= CRASH_T0 && !crashed) {
            g.fill((int) tx - 2, (int) ty - 6, (int) tx + 3, (int) ty + 2, HudOverlay.argb(0xFFFFFF, a));
            g.fill((int) tx - 1, (int) ty - 9, (int) tx + 2, (int) ty - 6, HudOverlay.argb(0xE53935, a));
            int fl = 3 + (int) ((t / 50) % 3);
            g.fill((int) tx - 1, (int) ty + 2, (int) tx + 2, (int) ty + 2 + fl, HudOverlay.argb(0xFF8A1A, a));
        }
        if (crashed) {
            double et = (t - tc) / 1000.0;
            Random q = new Random(r.seed + 9);
            for (int i = 0; i < 30; i++) {
                double an = q.nextDouble() * Math.PI * 2;
                double sp = 30 + q.nextDouble() * 90;
                double ex = tx + Math.cos(an) * sp * et, ey = ty + Math.sin(an) * sp * et + 60 * et * et;
                g.fill((int) ex, (int) ey, (int) ex + 3, (int) ey + 3, HudOverlay.argb(i % 2 == 0 ? 0xFF8A1A : 0xFFE060, a * Math.max(0, 1 - et)));
            }
        }
        boolean cashed = r.interactive ? r.cash > 0 : (r.win && t >= crashTime(2.0));
        int numCol = crashed && !cashed ? 0xFF3030 : (cashed ? 0x55FF88 : 0xFFFFFF);
        HudOverlay.centered(g, f, "x" + String.format(Locale.ROOT, "%.2f", mNow), gx + gw * 0.35, gy + gh * 0.3, 3.0f, HudOverlay.argb(numCol, a));
        if (cashed) HudOverlay.centered(g, f, "CASHED OUT @ x" + String.format(Locale.ROOT, "%.2f", r.interactive ? r.cash : 2.0), gx + gw * 0.35, gy + gh * 0.3 + 18, 1.1f, HudOverlay.argb(0x55FF88, a));
        else if (r.interactive && !crashed && t >= CRASH_T0) HudOverlay.centered(g, f, "CASH OUT BEFORE IT CRASHES!", gx + gw * 0.35, gy + gh * 0.3 + 18, 1.0f, HudOverlay.argb(0xFFD700, a * (0.6 + 0.4 * Math.sin(t / 90.0))));
        if (crashed) HudOverlay.centered(g, f, "CRASHED!", gx + gw * 0.35, gy + gh * 0.3 + (cashed ? 30 : 18), 1.3f, HudOverlay.argb(0xFF3030, a));
    }

    // ------------------------------------------------ 8: MYSTERY BOXES
    private static void drawBoxes(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        int coinBox = r.a[0], picked = r.a[1], coinSlot = r.a[2], swaps = r.a[3];
        double bw = Math.min(w * 0.2, h * 0.38), bh = bw * 0.85;
        double ground = y + h * 0.78;
        double[] slotX = {x + w * 0.2, x + w * 0.5, x + w * 0.8};
        int k = (int) Math.floor((t - BOX_SWAP0) / BOX_SWAP);
        double q = t < BOX_SWAP0 ? 0 : (t - BOX_SWAP0) / BOX_SWAP - k;
        if (k < 0) {
            k = 0;
            q = 0;
        }
        boolean swapping = t >= BOX_SWAP0 && k < swaps;
        int tbl = swaps * 2;
        int kk = Math.min(k, swaps);
        for (int b = 0; b < 3; b++) {
            int from = r.b[tbl + kk * 3 + b];
            double bx = slotX[from], by = ground;
            if (swapping) {
                int to = r.b[tbl + (k + 1) * 3 + b];
                if (to != from) {
                    double e = HudOverlay.easeInOut(q);
                    bx = slotX[from] + (slotX[to] - slotX[from]) * e;
                    by = ground - Math.sin(Math.PI * e) * bh * (from < to ? 0.6 : -0.25);
                }
            }
            double lift = 0;
            if (t < 700 && b == coinBox) lift = Math.sin(Math.min(1, t / 350.0) * Math.PI / 2) * (t > 500 ? (700 - t) / 200.0 : 1);
            int finalSlot = r.b[tbl + swaps * 3 + b];
            if (t >= 3600 && finalSlot == picked) lift = HudOverlay.clamp01((t - 3600) / 300.0);
            if (!r.win && t >= 4100 && finalSlot == coinSlot) lift = HudOverlay.clamp01((t - 4100) / 300.0);
            boolean showCoin = b == coinBox && lift > 0.05;
            if (showCoin) {
                HudOverlay.disc(g, bx, ground - bh * 0.2, bw * 0.18, 0xB8860B, a);
                HudOverlay.disc(g, bx, ground - bh * 0.2, bw * 0.15, 0xFFD700, a);
                HudOverlay.centered(g, f, "$", bx, ground - bh * 0.2, (float) (bw / 40.0), HudOverlay.argb(0x8A6A10, a));
            }
            double topY = by - bh - lift * bh * 0.9;
            g.fill((int) (bx - bw / 2 + 2), (int) (by + 2), (int) (bx + bw / 2 + 2), (int) (by + 4), HudOverlay.argb(0x000000, 0.3 * a));
            g.fill((int) (bx - bw / 2), (int) topY, (int) (bx + bw / 2), (int) (topY + bh), HudOverlay.argb(0x8B5A2B, a));
            g.fill((int) (bx - bw / 2), (int) topY, (int) (bx + bw / 2), (int) (topY + bh * 0.28), HudOverlay.argb(0x6B3F1B, a));
            g.fill((int) (bx - bw * 0.08), (int) topY, (int) (bx + bw * 0.08), (int) (topY + bh), HudOverlay.argb(0xFFD700, a));
            g.fill((int) (bx - bw / 2), (int) (topY + bh * 0.5), (int) (bx + bw / 2), (int) (topY + bh * 0.5) + 2, HudOverlay.argb(0xFFD700, a));
            HudOverlay.centered(g, f, "?", bx, topY + bh * 0.68, (float) (bw / 30.0), HudOverlay.argb(0xFFF3A0, a));
        }
        if (t >= 3000 && t < 3600) {
            double pp = (t - 3000) / 500.0;
            double hx = pp < 0.8 || picked < 0 ? x + w * (0.2 + 0.6 * (0.5 + 0.5 * Math.sin(pp * 9))) : slotX[picked];
            int fs = (int) (bw * 0.35);
            HudOverlay.face(g, f, r.player, (int) (hx - fs / 2.0), (int) (ground - bh * 2.0), fs, a, 0x0A0C1C);
            for (int row = 0; row < 6; row++) {
                g.fill((int) (hx - 6 + row), (int) (ground - bh * 2.0 + fs + 2 + row), (int) (hx + 6 - row), (int) (ground - bh * 2.0 + fs + 3 + row), HudOverlay.argb(0xFFFFFF, a));
            }
        } else if (t >= 3600 && picked >= 0) {
            int fs = (int) (bw * 0.35);
            HudOverlay.face(g, f, r.player, (int) (slotX[picked] - fs / 2.0), (int) (y + 2), fs, a, 0x0A0C1C);
        }
        String bt = t < 3000 ? "FOLLOW THE GOLD COIN" : (picked < 0 ? "PICK A BOX!" : "WHICH BOX?");
        HudOverlay.centered(g, f, bt, x + w / 2, y + 6, picked < 0 && t >= 3000 ? 1.4f : 1.0f, HudOverlay.argb(0xFFD700, a));
    }

    // ------------------------------------------------ 9: ROULETTE
    private static void drawRoulette(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double R = Math.min(w, h) * 0.46;
        double cx = x + w * 0.42, cy = y + h / 2;
        double sp = Math.PI * 2 / 19;
        double wr = roulWheel(t);
        HudOverlay.disc(g, cx, cy, R * 1.06, 0x5A3A1A, a);
        HudOverlay.disc(g, cx, cy, R, 0x2A1A0A, a);
        for (double rr = R * 0.62; rr <= R * 0.94; rr += 3.5) {
            int n = Math.max(12, (int) (2 * Math.PI * rr / 3.5));
            for (int i = 0; i < n; i++) {
                double an = i * Math.PI * 2 / n;
                double loc = (an - wr) / sp;
                int p = Math.floorMod((int) Math.floor(loc), 19);
                double edge = loc - Math.floor(loc);
                int c = edge < 0.06 ? 0xC0A060 : p == 0 ? 0x1E9E3E : (p % 2 == 1 ? 0xD01828 : 0x141418);
                int px = (int) (cx + Math.cos(an) * rr), py = (int) (cy + Math.sin(an) * rr);
                g.fill(px, py, px + 3, py + 3, HudOverlay.argb(c, a));
            }
        }
        HudOverlay.disc(g, cx, cy, R * 0.58, 0x3A2A14, a);
        for (int i = 0; i < 4; i++) {
            double an = wr + i * Math.PI / 2;
            for (double rr = 0; rr < R * 0.5; rr += 2) {
                g.fill((int) (cx + Math.cos(an) * rr), (int) (cy + Math.sin(an) * rr), (int) (cx + Math.cos(an) * rr) + 2, (int) (cy + Math.sin(an) * rr) + 2, HudOverlay.argb(0xC0A060, a));
            }
        }
        int fs = (int) (R * 0.36);
        HudOverlay.face(g, f, r.player, (int) (cx - fs / 2.0), (int) (cy - fs / 2.0), fs, a, 0x3A2A14);
        double p = HudOverlay.clamp01(t / ROUL_STOP);
        double br = t >= ROUL_STOP ? R * 0.78 : R * (0.98 - 0.2 * HudOverlay.clamp01((p - 0.6) / 0.4));
        double ba = roulBall(r, t);
        double hop = t < ROUL_STOP && p > 0.75 ? Math.abs(Math.sin(t / 45.0)) * R * 0.04 * (1 - p) * 4 : 0;
        HudOverlay.disc(g, cx + Math.cos(ba) * (br + hop), cy + Math.sin(ba) * (br + hop), Math.max(2, R * 0.05), 0xFFFFFF, a);
        double lx = x + w * 0.86;
        int betC = Math.max(0, r.choice);
        int[] betCol = {0xD01828, 0x202028, 0x1E9E3E};
        String[] betName = {"BET: RED", "BET: BLACK", "BET: GREEN"};
        g.fill((int) (lx - 28), (int) (y + h * 0.2), (int) (lx + 28), (int) (y + h * 0.2 + 18), HudOverlay.argb(betCol[betC], a));
        HudOverlay.centered(g, f, betName[betC], lx, y + h * 0.2 + 9, 1.0f, HudOverlay.argb(0xFFFFFF, a));
        g.text(f, "RED x2", (int) (lx - 24), (int) (y + h * 0.2 + 24), HudOverlay.argb(0xFF8080, a), false);
        g.text(f, "0  x14", (int) (lx - 24), (int) (y + h * 0.2 + 34), HudOverlay.argb(0x55FF88, a), false);
        if (t >= ROUL_STOP) {
            int idx = r.a[0];
            String res = idx == 0 ? "GREEN 0!" : (idx % 2 == 1 ? "RED " + idx : "BLACK " + idx);
            int c = idx == 0 ? 0x55FF88 : (idx % 2 == 1 ? 0xFF4040 : 0xC8C8D0);
            HudOverlay.centered(g, f, res, lx, y + h * 0.65, 1.5f, HudOverlay.argb(c, a));
            HudOverlay.centered(g, f, r.win ? "YOUR BET WINS" : "YOUR BET LOSES", lx, y + h * 0.65 + 14, 0.9f, HudOverlay.argb(r.win ? 0x55FF88 : 0xFF4040, a));
        }
    }

    // ------------------------------------------------ 10: HORSE RACE
    private static double horseProg(Run r, int i, double t) {
        double ft = r.a[i];
        if (t < 700) return 0;
        double tt = (t - 700) / (ft - 700);
        double base = tt < 1 ? tt + 0.07 * Math.sin(tt * Math.PI * 3 + i * 1.7) * tt * (1 - tt) : 1 + (tt - 1) * 0.6;
        return Math.max(0, Math.min(1.12, base));
    }

    private static void drawHorse(GuiGraphicsExtractor g, Font f, Run r, double x, double y, double w, double h, double t, double a) {
        double lane = (h - 10) / 4.0;
        double sx = x + w * 0.1, fx = x + w * 0.88;
        g.fill((int) x, (int) (y + 6), (int) (x + w), (int) (y + h - 4), HudOverlay.argb(0x2E6A2A, a));
        for (int i = 0; i <= 4; i++) g.fill((int) x, (int) (y + 6 + i * lane), (int) (x + w), (int) (y + 6 + i * lane) + 1, HudOverlay.argb(0xF0F0F0, 0.6 * a));
        for (int yy = (int) (y + 6); yy < y + h - 4; yy += 4) {
            g.fill((int) fx, yy, (int) fx + 2, yy + 2, HudOverlay.argb(((yy / 4) % 2 == 0) ? 0xFFFFFF : 0x101010, a));
            g.fill((int) fx + 2, yy + 2, (int) fx + 4, yy + 4, HudOverlay.argb(((yy / 4) % 2 == 0) ? 0xFFFFFF : 0x101010, a));
        }
        g.fill((int) sx, (int) (y + 6), (int) sx + 1, (int) (y + h - 4), HudOverlay.argb(0xFFFFFF, 0.5 * a));
        int[] bodyCol = {0xC8902A, 0x6B3F1B, 0x8A8A90, 0x2A2A2E};
        int[] cap = {0xFFD700, 0x3CC8FF, 0xFF5A5A, 0xB060FF};
        double u = Math.max(2, lane / 9.0);
        for (int i = 0; i < 4; i++) {
            double pr = horseProg(r, i, t);
            double hx = sx + (fx - sx) * pr;
            double hy = y + 6 + i * lane + lane * 0.62;
            double ph = t / 70.0 + i;
            if (t > 700 && pr < 1.1) {
                for (int d = 1; d <= 3; d++) {
                    HudOverlay.disc(g, hx - u * (3 + d * 2.5), hy + u * 2, u * (0.6 + d * 0.3), 0xB89A6A, a * 0.4 * (1 - d / 4.0));
                }
            }
            for (int leg = 0; leg < 4; leg++) {
                double lx = hx + (leg - 1.5) * u * 1.4;
                double sw = Math.sin(ph + leg * Math.PI / 2) * u * 0.8 * (t > 700 ? 1 : 0);
                g.fill((int) (lx + sw), (int) (hy + u), (int) (lx + sw) + Math.max(1, (int) (u * 0.5)), (int) (hy + u * 2.6), HudOverlay.argb(bodyCol[i], a));
            }
            g.fill((int) (hx - u * 3), (int) (hy - u), (int) (hx + u * 3), (int) (hy + u * 1.2), HudOverlay.argb(bodyCol[i], a));
            g.fill((int) (hx + u * 2.4), (int) (hy - u * 2.6), (int) (hx + u * 3.6), (int) (hy - u * 0.3), HudOverlay.argb(bodyCol[i], a));
            g.fill((int) (hx + u * 3.2), (int) (hy - u * 2.8), (int) (hx + u * 4.8), (int) (hy - u * 1.6), HudOverlay.argb(bodyCol[i], a));
            g.fill((int) (hx - u * 4), (int) (hy - u * 0.8), (int) (hx - u * 3), (int) (hy + u * 0.6), HudOverlay.argb(0x201008, a));
            if (i == Math.max(0, r.choice)) {
                int fs = (int) Math.max(6, u * 3);
                HudOverlay.face(g, f, r.player, (int) (hx - fs / 2.0), (int) (hy - u - fs), fs, a, 0x2E6A2A);
            } else {
                g.fill((int) (hx - u), (int) (hy - u * 3), (int) (hx + u), (int) (hy - u), HudOverlay.argb(cap[i], a));
            }
            g.text(f, String.valueOf(i + 1), (int) (x + 3), (int) (hy - 6), HudOverlay.argb(cap[i], a), true);
        }
        if (t >= 200 && t < 900) {
            String c = t < 400 ? "3" : t < 600 ? "2" : t < 800 ? "1" : "GO!";
            HudOverlay.centered(g, f, c, x + w / 2, y + h / 2, 3f, HudOverlay.argb(0xFFFFFF, a));
        }
        if (t >= 3700) {
            int winner = r.b[0];
            int mineH = Math.max(0, r.choice);
            HudOverlay.centered(g, f, "#" + (winner + 1) + " WINS" + (winner == mineH ? " - " + r.player : ""), x + w / 2, y + 1, 1.2f,
                HudOverlay.argb(winner == mineH ? 0x55FF88 : 0xFF4040, a));
        }
    }

    // ================================================================ interactive helpers
    /** {ax, ay, aw, ah}: the game area inside the panel on a w x h screen (same maths as render). */
    static double[] area(int w, int h) {
        int pw = (int) Math.min(w * 0.66, h * 1.15);
        int ph = (int) Math.min(h * 0.74, pw * 0.8);
        int cx = w / 2, cy = (int) (h * 0.47);
        int x1 = cx - pw / 2, y1 = cy - ph / 2;
        int hh = 16;
        return new double[]{x1 + 8, y1 + hh + 6, pw - 16, ph - hh - 22};
    }

    static int panelBottom(int w, int h) {
        int pw = (int) Math.min(w * 0.66, h * 1.15);
        int ph = (int) Math.min(h * 0.74, pw * 0.8);
        return (int) (h * 0.47) + ph / 2;
    }

    /** {x, y, w, h} of box slot s while resting. */
    static double[] boxRect(double[] ar, int s) {
        double bw = Math.min(ar[2] * 0.2, ar[3] * 0.38), bh = bw * 0.85;
        double ground = ar[1] + ar[3] * 0.78;
        double sx = ar[0] + ar[2] * (0.2 + 0.3 * s);
        return new double[]{sx - bw / 2, ground - bh, bw, bh};
    }

    /** {x, y, size} of scratch tile i. */
    static double[] tileRect(double[] ar, int i) {
        double ts = Math.min(ar[2] * 0.18, ar[3] * 0.27);
        double gap = Math.max(3, ts * 0.08);
        double gw = 3 * ts + 2 * gap;
        double gx = ar[0] + (ar[2] - gw) / 2, gy = ar[1] + (ar[3] - gw) / 2 + 4;
        return new double[]{gx + (i % 3) * (ts + gap), gy + (i / 3) * (ts + gap), ts};
    }

    /** Win chance for a game where you made a pick (real odds), or your fixed win chance. */
    static boolean rollPick(int game, int choice) {
        if (!realOdds) return RNG.nextInt(100) < winChance;
        double p = switch (game) {
            case 2 -> 0.5;
            case 9 -> choice == 2 ? 1 / 19.0 : 9 / 19.0;
            case 10 -> 0.25;
            default -> REAL[game];
        };
        return RNG.nextDouble() < p;
    }

    static long newSeed() {
        return RNG.nextLong();
    }

    static double playBalance = 1e9;
    static final double[] BETS = {1e6, 5e6, 1e7, 2.5e7, 5e7, 1e8, 2.5e8, 5e8, 1e9, 2.5e9, 5e9, 1e10, 1e11};

    // ================================================================ settings file
    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("payanim_gamble.properties");
    }

    static void load() {
        try {
            Path f = file();
            if (!Files.exists(f)) {
                save();
                return;
            }
            Properties p = new Properties();
            try (var in = Files.newInputStream(f)) {
                p.load(in);
            }
            enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
            mode = Integer.parseInt(p.getProperty("mode", "-1"));
            winChance = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("winChance", "50"))));
            minAmount = Double.parseDouble(p.getProperty("minAmount", "1000000"));
            maxAmount = Double.parseDouble(p.getProperty("maxAmount", String.valueOf(AnimConfig.INF)));
            if (maxAmount < minAmount) maxAmount = minAmount;
            realOdds = Boolean.parseBoolean(p.getProperty("realOdds", "true"));
            boost = Boolean.parseBoolean(p.getProperty("boost", "true"));
            for (int i = 0; i < COUNT; i++) on[i] = Boolean.parseBoolean(p.getProperty(KEYS[i] + ".on", "true"));
            others = Boolean.parseBoolean(p.getProperty("others", "true"));
            playBalance = Double.parseDouble(p.getProperty("playBalance", "1000000000"));
            for (int i = 0; i < COUNT; i++) {
                try {
                    setAmount(i, Double.parseDouble(p.getProperty(KEYS[i] + ".min", "0")), Double.parseDouble(p.getProperty(KEYS[i] + ".max", "0")));
                } catch (NumberFormatException e) {
                    setAmount(i, 0, 0);
                }
            }
            if (mode < -1 || mode >= COUNT) mode = -1;
        } catch (Exception e) {
            PayParser.LOGGER.warn("[PayAnim] Could not read payanim_gamble.properties, using defaults", e);
        }
    }

    static void save() {
        try {
            Properties p = new Properties();
            p.setProperty("enabled", String.valueOf(enabled));
            p.setProperty("mode", String.valueOf(mode));
            p.setProperty("winChance", String.valueOf(winChance));
            p.setProperty("minAmount", String.valueOf(minAmount));
            p.setProperty("maxAmount", String.valueOf(maxAmount));
            p.setProperty("realOdds", String.valueOf(realOdds));
            p.setProperty("boost", String.valueOf(boost));
            for (int i = 0; i < COUNT; i++) p.setProperty(KEYS[i] + ".on", String.valueOf(on[i]));
            p.setProperty("others", String.valueOf(others));
            p.setProperty("playBalance", String.valueOf(playBalance));
            for (int i = 0; i < COUNT; i++) {
                p.setProperty(KEYS[i] + ".min", String.valueOf(gMin[i]));
                p.setProperty(KEYS[i] + ".max", String.valueOf(gMax[i]));
            }
            try (var out = Files.newOutputStream(file())) {
                p.store(out, "PayAnim gamble settings");
            }
        } catch (Exception e) {
            PayParser.LOGGER.warn("[PayAnim] Could not save payanim_gamble.properties", e);
        }
    }

    static int indexOf(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        for (int i = 0; i < COUNT; i++) if (KEYS[i].equals(k)) return i;
        return -1;
    }
}
