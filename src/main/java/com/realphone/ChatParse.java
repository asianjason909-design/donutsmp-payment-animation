package com.realphone;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out whether a chat line is a private message TO you, an echo of one you sent, or neither.
 * Servers format these differently, so it knows many formats and can also learn your server's format
 * (Messages > Setup).
 */
final class ChatParse {
    enum Dir { INCOMING, ECHO, NONE }

    record Result(Dir dir, String name, String body) {}

    private static final Result NONE = new Result(Dir.NONE, null, "");
    private static final int CI = Pattern.CASE_INSENSITIVE;
    private static final String ARR = "(?:->|\\u2192|\\u00bb|\\u279c|\\u27a4|>>|>)";
    private static final String SEP = "[\\]\\):\\u00bb>\\-]*";

    private static final Pattern E1 = Pattern.compile("you\\s+whisper(?:ed)?\\s+to\\s+(\\w{3,16})\\s*" + SEP + "\\s*(.*)", CI);
    private static final Pattern E2 = Pattern.compile("\\b(?:you|me)\\s*" + ARR + "\\s*(\\w{3,16})\\s*" + SEP + "\\s*(.*)", CI);
    private static final Pattern E3 = Pattern.compile("^\\W*(?:(?:msg|pm|dm|whisper)\\W+)?to\\s+(\\w{3,16})\\s*[:\\u00bb>\\-]+\\s*(.*)", CI);
    private static final Pattern I1 = Pattern.compile("(\\w{3,16})\\s+whispers?(?:\\s+to\\s+you)?\\s*" + SEP + "\\s*(.*)", CI);
    private static final Pattern I2 = Pattern.compile("(\\w{3,16})\\s*" + ARR + "\\s*(?:you|me)\\b\\s*" + SEP + "\\s*(.*)", CI);
    private static final Pattern I3 = Pattern.compile("^\\W*(?:(?:msg|pm|dm|whisper)\\W+)?from\\s+(\\w{3,16})\\s*[:\\u00bb>\\-]+\\s*(.*)", CI);

    private static Pattern learned;
    private static boolean loaded;

    private ChatParse() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("format.properties");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) {
                Properties p = new Properties();
                p.load(Files.newBufferedReader(file()));
                learned = build(p.getProperty("mid", ""), p.getProperty("after", ""));
            }
        } catch (Exception ignored) {}
    }

    private static Pattern build(String mid, String after) {
        if (mid.trim().length() < 2) return null;
        return Pattern.compile("(\\w{3,16})" + Pattern.quote(mid) + "(.*)" + Pattern.quote(after));
    }

    static boolean hasLearned() { load(); return learned != null; }

    private static Result res(Dir d, Matcher m) {
        String name = m.group(1);
        String low = name.toLowerCase(Locale.ROOT);
        if (low.equals("you") || low.equals("me")) return null;
        return new Result(d, name, m.group(2).trim());
    }

    static Result parse(String s) {
        load();
        Matcher m;
        if (learned != null && (m = learned.matcher(s)).find() && m.start() <= 40) {
            Result r = res(Dir.INCOMING, m);
            if (r != null) return r;
        }
        Result r;
        if ((m = E1.matcher(s)).find() && m.start() <= 32 && (r = res(Dir.ECHO, m)) != null) return r;
        if ((m = E2.matcher(s)).find() && m.start() <= 32 && (r = res(Dir.ECHO, m)) != null) return r;
        if ((m = E3.matcher(s)).find() && (r = res(Dir.ECHO, m)) != null) return r;
        if ((m = I2.matcher(s)).find() && m.start() <= 32 && (r = res(Dir.INCOMING, m)) != null) return r;
        if ((m = I1.matcher(s)).find() && m.start() <= 32 && (r = res(Dir.INCOMING, m)) != null) return r;
        if ((m = I3.matcher(s)).find() && (r = res(Dir.INCOMING, m)) != null) return r;
        return NONE;
    }

    /**
     * Learns the format from a line like "<something> Steve <separator> test <something>" where Steve is online
     * and "test" is the word a friend was asked to send. Returns true if a format was learned.
     */
    static boolean learnFrom(String s) {
        String low = s.toLowerCase(Locale.ROOT);
        for (PlayerInfo pi : Phone.contacts()) {
            String n = pi.getProfile().name();
            int i = s.indexOf(n);
            if (i < 0) continue;
            int t = low.indexOf("test", i + n.length());
            if (t < 0) continue;
            String mid = s.substring(i + n.length(), t);
            String after = s.substring(t + 4);
            if (mid.trim().length() < 2 || mid.length() > 24 || after.length() > 12) continue;
            try {
                Files.createDirectories(file().getParent());
                Properties p = new Properties();
                p.setProperty("mid", mid);
                p.setProperty("after", after);
                try (var w = Files.newBufferedWriter(file())) { p.store(w, "Learned private message format"); }
            } catch (Exception ignored) {}
            learned = build(mid, after);
            loaded = true;
            return learned != null;
        }
        return false;
    }
}
