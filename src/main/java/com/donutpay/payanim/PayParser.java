package com.donutpay.payanim;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns a chat line like "Steve paid you $5.5K" into (player, amount). */
final class PayParser {
    static final Logger LOGGER = LoggerFactory.getLogger("payanim");

    record Payment(String player, double amount) {}

    // Anchored at the start so a player typing "X paid you $1T" in chat (which has a prefix) is ignored.
    private static final String DEFAULT_REGEX =
        "(?i)^\\s*(?<player>\\w{3,16})\\s+(?:has\\s+)?(?:paid|sent)\\s+you\\s+[^0-9\\s]{0,3}\\s*(?<amount>[0-9][0-9,]*(?:\\.[0-9]+)?)(?<suffix>[kmbt])?(?![a-z])";

    private static Pattern pattern = Pattern.compile(DEFAULT_REGEX);
    private static final Pattern BARE = Pattern.compile("(?i)^\\$?([0-9][0-9,]*(?:\\.[0-9]+)?)([kmbt])?$");

    private PayParser() {}

    /** Optional override: config/payanim_regex.txt with named groups player, amount, (suffix). */
    static void loadConfig() {
        try {
            Path file = FabricLoader.getInstance().getConfigDir().resolve("payanim_regex.txt");
            if (!Files.exists(file)) {
                Files.writeString(file, DEFAULT_REGEX + "\n");
            }
            String line = Files.readString(file).trim();
            if (!line.isEmpty()) {
                pattern = Pattern.compile(line);
            }
            LOGGER.info("[PayAnim] Using payment regex: {}", pattern.pattern());
        } catch (Exception e) {
            LOGGER.warn("[PayAnim] Could not load regex config, using default", e);
            pattern = Pattern.compile(DEFAULT_REGEX);
        }
    }

    static Payment parse(String text) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.contains(" paid ") || lower.contains("sent you")) {
                LOGGER.info("[PayAnim] Possible payment line did not match: {}", text);
            }
            return null;
        }
        String player = group(m, "player");
        String amount = group(m, "amount");
        String suffix = group(m, "suffix");
        if (amount == null) return null;
        Double value = toAmount(amount, suffix);
        if (value == null) return null;
        return new Payment(player == null ? "Someone" : player, value);
    }

    /** Parses "5", "$5.5K", "2m", "1,000" etc. Returns null if it is not an amount. */
    static Double parseBare(String text) {
        Matcher m = BARE.matcher(text.trim());
        if (!m.matches()) return null;
        return toAmount(m.group(1), m.group(2));
    }

    private static Double toAmount(String number, String suffix) {
        try {
            BigDecimal v = new BigDecimal(number.replace(",", ""));
            if (suffix != null && !suffix.isEmpty()) {
                v = v.multiply(switch (suffix.toLowerCase(Locale.ROOT)) {
                    case "k" -> new BigDecimal("1000");
                    case "m" -> new BigDecimal("1000000");
                    case "b" -> new BigDecimal("1000000000");
                    case "t" -> new BigDecimal("1000000000000");
                    default -> BigDecimal.ONE;
                });
            }
            return v.doubleValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String group(Matcher m, String name) {
        try {
            return m.group(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String format(double a) {
        String[] units = {"", "K", "M", "B", "T"};
        int i = 0;
        double v = a;
        while (v >= 1000 && i < 4) {
            v /= 1000;
            i++;
        }
        String s = (v == Math.rint(v))
            ? String.valueOf((long) v)
            : String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
        return "$" + s + units[i];
    }
}
