package com.donutpay.payanim;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/** Who paid you the most (real payments only, not !testpay). Saved in config/payanim_leaderboard.properties. */
final class Leaderboard {
    static final class Stat {
        String name = "";
        double total;
        int count;
        double best;
        long last;
    }

    private static final Map<String, Stat> DATA = new HashMap<>();

    private Leaderboard() {}

    static void record(String name, double amount) {
        if (name == null || name.isEmpty() || !(amount > 0)) return;
        Stat s = DATA.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new Stat());
        s.name = name;
        s.total += amount;
        s.count++;
        s.best = Math.max(s.best, amount);
        s.last = System.currentTimeMillis();
        save();
    }

    static List<Stat> top(int n) {
        List<Stat> all = new ArrayList<>(DATA.values());
        all.sort((a, b) -> {
            int c = Double.compare(b.total, a.total);
            return c != 0 ? c : Long.compare(a.last, b.last);
        });
        return all.size() > n ? new ArrayList<>(all.subList(0, n)) : all;
    }

    static double grandTotal() {
        double t = 0;
        for (Stat s : DATA.values()) t += s.total;
        return t;
    }

    static int payments() {
        int c = 0;
        for (Stat s : DATA.values()) c += s.count;
        return c;
    }

    static int payers() {
        return DATA.size();
    }

    static void reset() {
        DATA.clear();
        save();
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("payanim_leaderboard.properties");
    }

    static void load() {
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            Properties p = new Properties();
            try (var in = Files.newInputStream(f)) {
                p.load(in);
            }
            for (String key : p.stringPropertyNames()) {
                if (!key.endsWith(".name")) continue;
                String id = key.substring(0, key.length() - 5);
                Stat s = new Stat();
                s.name = p.getProperty(key);
                s.total = parse(p.getProperty(id + ".total"));
                s.count = (int) parse(p.getProperty(id + ".count"));
                s.best = parse(p.getProperty(id + ".best"));
                s.last = (long) parse(p.getProperty(id + ".last"));
                if (s.total > 0) DATA.put(id, s);
            }
        } catch (Exception e) {
            PayParser.LOGGER.warn("[PayAnim] Could not read the leaderboard", e);
        }
    }

    private static double parse(String s) {
        try {
            return s == null ? 0 : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static void save() {
        try {
            Properties p = new Properties();
            for (Map.Entry<String, Stat> e : DATA.entrySet()) {
                Stat s = e.getValue();
                p.setProperty(e.getKey() + ".name", s.name);
                p.setProperty(e.getKey() + ".total", String.valueOf(s.total));
                p.setProperty(e.getKey() + ".count", String.valueOf(s.count));
                p.setProperty(e.getKey() + ".best", String.valueOf(s.best));
                p.setProperty(e.getKey() + ".last", String.valueOf(s.last));
            }
            try (var out = Files.newOutputStream(file())) {
                p.store(out, "PayAnim leaderboard: total paid to you per player");
            }
        } catch (Exception e) {
            PayParser.LOGGER.warn("[PayAnim] Could not save the leaderboard", e);
        }
    }
}
