package com.donutpay.payanim;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * The 7 animations and the price range each one plays for (saved in config/payanim_ranges.properties).
 * A payment plays the enabled animation whose range [min, max) contains it. If ranges overlap, the animation with the
 * higher "min" wins (a tie goes to the one lower in the list), so lowering BLACK HOLE's min to $1B makes it win from $1B up.
 */
final class AnimConfig {
    static final int COUNT = 7;
    static final String[] KEYS = {"toast", "wheel", "vault", "moon", "slots", "meteor", "blackhole"};
    static final String[] NAMES = {"TOP-RIGHT BOX", "PRIZE WHEEL", "VAULT HEIST", "TO THE MOON", "SLOT MACHINE", "GOLD METEOR", "BLACK HOLE"};
    static final String[] DESC = {
        "Small box in the top-right: face, name, amount.",
        "Spinning prize wheel, payer's face in the hub.",
        "Bank vault cracked open, gold bar pyramid.",
        "Launch pad, blast off, flight to the Moon.",
        "Slot reels land on three of the payer's face.",
        "Gold meteor crash, throne, crown, coin geyser.",
        "Black hole swallows the payer, big bang."
    };
    static final int[] COLORS = {0x55FF55, 0xB066FF, 0xFFC83C, 0x55FFAA, 0xFF66CC, 0xFF7A1A, 0x8FB8FF};
    /** HudOverlay show level for each animation (-1 = the small top-right box). */
    static final int[] LEVEL = {-1, 0, 5, 1, 2, 3, 4};
    static final double INF = 1.0e15;

    static final double[] DEF_MIN = {1e6, 1e8, 5e8, 1e9, 1e10, 1e11, 1e12};
    static final double[] DEF_MAX = {1e8, 5e8, 1e9, 1e10, 1e11, 1e12, INF};

    /** The values the < > buttons step through. */
    static final double[] STEPS = {
        1e6, 2.5e6, 5e6, 1e7, 2.5e7, 5e7, 7.5e7, 1e8, 2.5e8, 5e8, 7.5e8,
        1e9, 2.5e9, 5e9, 7.5e9, 1e10, 2.5e10, 5e10, 7.5e10, 1e11, 2.5e11, 5e11, 7.5e11, 1e12, INF
    };

    static final double[] min = DEF_MIN.clone();
    static final double[] max = DEF_MAX.clone();
    static final boolean[] on = {true, true, true, true, true, true, true};
    /** Master switch: false = no pay animations at all (the gamble can still run). */
    static boolean master = true;

    private AnimConfig() {}

    // ------------------------------------------------------------ choosing the animation for a payment
    static int pick(double amount) {
        int best = -1;
        for (int i = 0; i < COUNT; i++) {
            if (!on[i]) continue;
            if (amount < min[i] || amount >= max[i]) continue;
            if (best < 0 || min[i] > min[best] || (min[i] == min[best] && i > best)) best = i;
        }
        return best;
    }

    static int indexOf(String key) {
        String k = key.toLowerCase(java.util.Locale.ROOT).replace("-", "").replace("_", "");
        switch (k) {
            case "box", "toast", "topright" -> k = "toast";
            case "rocket", "moon", "tothemoon" -> k = "moon";
            case "bh", "blackhole", "hole" -> k = "blackhole";
            case "slot", "slots", "slotmachine" -> k = "slots";
            case "wheel", "prizewheel" -> k = "wheel";
            case "vault", "heist" -> k = "vault";
            case "meteor", "goldmeteor" -> k = "meteor";
            default -> { }
        }
        for (int i = 0; i < COUNT; i++) if (KEYS[i].equals(k)) return i;
        return -1;
    }

    // ------------------------------------------------------------ editing
    static int nearestStep(double v) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < STEPS.length; i++) {
            double d = Math.abs(Math.log10(Math.max(1, STEPS[i])) - Math.log10(Math.max(1, v)));
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    static void stepMin(int i, int dir) {
        int idx = Math.max(0, Math.min(STEPS.length - 2, nearestStep(min[i]) + dir));
        min[i] = STEPS[idx];
        if (max[i] <= min[i]) max[i] = STEPS[Math.min(STEPS.length - 1, idx + 1)];
    }

    static void stepMax(int i, int dir) {
        int idx = Math.max(1, Math.min(STEPS.length - 1, nearestStep(max[i]) + dir));
        max[i] = STEPS[idx];
        if (min[i] >= max[i]) min[i] = STEPS[idx - 1];
    }

    static boolean setRange(int i, double lo, double hi) {
        if (!(lo > 0) || !(hi > lo)) return false;
        min[i] = lo;
        max[i] = Math.min(hi, INF);
        return true;
    }

    static void reset() {
        for (int i = 0; i < COUNT; i++) {
            min[i] = DEF_MIN[i];
            max[i] = DEF_MAX[i];
            on[i] = true;
        }
    }

    // ------------------------------------------------------------ text
    static String fmt(double v) {
        return v >= INF / 10 ? "NO LIMIT" : PayParser.format(v);
    }

    static String range(int i) {
        return PayParser.format(min[i]) + "  ->  " + fmt(max[i]);
    }

    /** How much of this animation's range actually plays it (the rest is taken over by another animation). */
    static double shareOf(int i) {
        if (!on[i]) return 0;
        int total = 0, mine = 0;
        double lo = Math.log10(Math.max(1, min[i]));
        double hi = Math.log10(Math.min(1e12, Math.max(min[i] * 1.0001, max[i] >= INF / 10 ? 1e12 : max[i])));
        for (int s = 0; s < 40; s++) {
            double amt = Math.pow(10, lo + (hi - lo) * (s + 0.5) / 40.0);
            if (amt >= max[i]) continue;
            total++;
            if (pick(amt) == i) mine++;
        }
        return total == 0 ? 1 : mine / (double) total;
    }

    // ------------------------------------------------------------ saving
    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("payanim_ranges.properties");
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
            master = Boolean.parseBoolean(p.getProperty("animations.on", "true"));
            for (int i = 0; i < COUNT; i++) {
                try {
                    min[i] = Double.parseDouble(p.getProperty(KEYS[i] + ".min", String.valueOf(DEF_MIN[i])));
                    max[i] = Double.parseDouble(p.getProperty(KEYS[i] + ".max", String.valueOf(DEF_MAX[i])));
                    on[i] = Boolean.parseBoolean(p.getProperty(KEYS[i] + ".on", "true"));
                    if (!(min[i] > 0) || !(max[i] > min[i])) {
                        min[i] = DEF_MIN[i];
                        max[i] = DEF_MAX[i];
                    }
                } catch (NumberFormatException e) {
                    min[i] = DEF_MIN[i];
                    max[i] = DEF_MAX[i];
                }
            }
        } catch (Exception e) {
            PayParser.LOGGER.warn("[PayAnim] Could not read payanim_ranges.properties, using defaults", e);
        }
    }

    static void save() {
        try {
            Properties p = new Properties();
            p.setProperty("animations.on", String.valueOf(master));
            for (int i = 0; i < COUNT; i++) {
                p.setProperty(KEYS[i] + ".min", String.valueOf(min[i]));
                p.setProperty(KEYS[i] + ".max", String.valueOf(max[i]));
                p.setProperty(KEYS[i] + ".on", String.valueOf(on[i]));
            }
            try (var out = Files.newOutputStream(file())) {
                p.store(out, "PayAnim price ranges: an animation plays for min <= amount < max (1.0E15 = no limit)");
            }
        } catch (Exception e) {
            PayParser.LOGGER.warn("[PayAnim] Could not save payanim_ranges.properties", e);
        }
    }
}
