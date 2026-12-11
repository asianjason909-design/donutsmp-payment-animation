package com.realphone;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multiplayer without any server support.
 *
 * A vanilla server rejects custom network packets, so the phone talks to a friend through the
 * server's private-message command (/msg). Signals are short letters-and-digits-only words such as
 * "phn1cab12" (no symbols, so chat filters leave them alone). The receiving phone reads them out of
 * chat (you never see them) and the sending phone hides its own echo.
 * Both players need this mod; nothing is needed on the server.
 */
public final class PhoneNet {
    private static final String TAG = "phn1";
    private static final Pattern SIGNAL = Pattern.compile("phn1([a-z])([a-z0-9]{4})([a-z0-9]*)", Pattern.CASE_INSENSITIVE);
    private static final String[] CMDS = {"msg", "w", "tell", "m"};
    public static String cmd = "msg";
    private static boolean loaded;

    private static final Map<String, Character> KIND = new HashMap<>();
    private static final Map<Character, String> KIND_NAME = new HashMap<>();
    static {
        String[][] k = {{"call", "c"}, {"ans", "a"}, {"dec", "d"}, {"end", "e"}, {"cx", "x"}, {"cy", "y"}, {"cn", "n"}, {"cm", "m"}, {"cr", "r"}, {"pa", "p"}, {"pb", "q"}};
        for (String[] e : k) { KIND.put(e[0], e[1].charAt(0)); KIND_NAME.put(e[1].charAt(0), e[0]); }
    }

    private static final ArrayDeque<String[]> QUEUE = new ArrayDeque<>();
    private record Sent(String payload, int tick) {}
    private static final ArrayDeque<Sent> RECENT = new ArrayDeque<>();
    private static int cooldown;
    private static final Random RND = new Random();

    // chess challenge we sent and are waiting on
    private static String pendingGid, pendingName;
    private static boolean pendingMyWhite;

    private PhoneNet() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("net.txt");
    }

    public static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) {
                String s = Files.readString(file()).trim();
                for (String c : CMDS) if (c.equals(s)) cmd = s;
            }
        } catch (Exception ignored) {}
    }

    public static void cycleCmd() {
        ensureLoaded();
        for (int i = 0; i < CMDS.length; i++) {
            if (CMDS[i].equals(cmd)) { cmd = CMDS[(i + 1) % CMDS.length]; break; }
        }
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), cmd);
        } catch (Exception ignored) {}
    }

    public static String newId() {
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) sb.append(chars.charAt(RND.nextInt(chars.length())));
        return sb.toString();
    }

    public static boolean containsSignal(String s) { return SIGNAL.matcher(s).find(); }

    /** Queues a signal such as "call|ab12" or "cm|ab12|1234" for a friend. Sent about every 0.7 s so servers don't flag spam. */
    public static void send(String name, String body) {
        String[] p = body.split("\\|");
        Character k = KIND.get(p[0]);
        if (k == null || p.length < 2) return;
        String payload = TAG + k + p[1] + (p.length > 2 ? p[2] : "");
        QUEUE.add(new String[]{name, payload});
    }

    public static void tick() {
        while (!RECENT.isEmpty() && Phone.clock - RECENT.peekFirst().tick() > 400) RECENT.removeFirst();
        if (cooldown > 0) { cooldown--; return; }
        String[] m = QUEUE.poll();
        if (m == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) { QUEUE.clear(); return; }
        ensureLoaded();
        RECENT.add(new Sent(m[1].toLowerCase(Locale.ROOT), Phone.clock));
        mc.player.connection.sendCommand(cmd + " " + m[0] + " " + m[1]);
        cooldown = 14;
    }

    private static boolean wasSentByUs(String payload) {
        String low = payload.toLowerCase(Locale.ROOT);
        for (Sent s : RECENT) if (s.payload().equals(low)) return true;
        return false;
    }

    private static String firstOtherPlayer(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        for (PlayerInfo pi : Phone.contacts()) {
            String n = pi.getProfile().name();
            if (low.contains(n.toLowerCase(Locale.ROOT))) return n;
        }
        return null;
    }

    /** A chat line that contains a phone signal. Always returns true so the line is hidden from chat. */
    public static boolean onLine(String line) {
        Matcher sm = SIGNAL.matcher(line);
        if (!sm.find()) return false;
        String kindName = KIND_NAME.get(Character.toLowerCase(sm.group(1).charAt(0)));
        if (kindName == null) return true;
        String id = sm.group(2).toLowerCase(Locale.ROOT), data = sm.group(3);
        String payload = sm.group(0);

        ChatParse.Result r = ChatParse.parse(line);
        String from = null;
        if (r.dir() == ChatParse.Dir.INCOMING) from = r.name();
        else if (r.dir() == ChatParse.Dir.NONE && !wasSentByUs(payload)) from = firstOtherPlayer(line.substring(0, sm.start()));
        if (from == null) return true;                  // the echo of a signal we sent ourselves

        String[] p = data.isEmpty() ? new String[]{kindName, id} : new String[]{kindName, id, data};
        try { handle(from, p); } catch (RuntimeException ignored) {}
        return true;
    }

    private static void handle(String from, String[] p) {
        String id = p[1];
        switch (p[0]) {
            case "call" -> {
                if (Phone.callOnline && (Phone.page == Phone.Page.CALLING || Phone.page == Phone.Page.INCALL)) { send(from, "dec|" + id); return; }
                Phone.push("facetime", from, "FaceTime Video  -  Y accept / N decline", null);
                Phone.notifId = id;
            }
            case "ans" -> {
                if (Phone.callOnline && id.equals(Phone.callId) && Phone.page == Phone.Page.CALLING) Phone.acceptCall();
            }
            case "dec" -> {
                if (Phone.callOnline && id.equals(Phone.callId)) Phone.remoteHungUp(from + " declined");
            }
            case "end" -> {
                if (Phone.callOnline && id.equals(Phone.callId)) Phone.remoteHungUp("Call ended");
                else if (Phone.notifKind.equals("facetime") && id.equals(Phone.notifId) && Phone.notifTicks > 0) {
                    Phone.notifTicks = 0;
                    Phone.toast("Missed FaceTime from " + from);
                    Sfx.play("hangup");
                }
            }
            case "cx" -> {
                if (p.length < 3) return;
                Phone.push("chess", from, "Chess challenge  -  Y accept / N decline", null);
                Phone.notifId = id;
                Phone.notifExtra = p[2].toLowerCase(Locale.ROOT);     // the colour the challenger plays
            }
            case "cy" -> {
                if (id.equals(pendingGid) && from.equalsIgnoreCase(pendingName)) {
                    ChessGame.startOnline(from, id, pendingMyWhite);
                    pendingGid = null;
                    Phone.push("info", from, "Chess game started - open Chess", null);
                }
            }
            case "cn" -> {
                if (id.equals(pendingGid)) { pendingGid = null; Phone.push("info", from, "Declined your chess challenge", null); }
            }
            case "cm" -> {
                if (p.length >= 3) ChessGame.onlineMove(id, Integer.parseInt(p[2]));
            }
            case "cr" -> ChessGame.onlineResign(id);
            case "pa" -> { if (p.length >= 3) FaceLink.onOffer(from, id, p[2].toLowerCase(Locale.ROOT)); }
            case "pb" -> { if (p.length >= 3) FaceLink.onAnswer(from, id, p[2].toLowerCase(Locale.ROOT)); }
            default -> {}
        }
    }

    // ---------------------------------------------------------------- chess
    public static void chessChallenge(String name) {
        pendingGid = newId();
        pendingName = name;
        pendingMyWhite = RND.nextBoolean();
        send(name, "cx|" + pendingGid + "|" + (pendingMyWhite ? "w" : "b"));
        Phone.toast("Challenge sent to " + name);
    }

    public static void chessAccept(String name, String gid, boolean challengerIsWhite) {
        ChessGame.startOnline(name, gid, !challengerIsWhite);
        send(name, "cy|" + gid);
    }

    public static void chessDecline(String name, String gid) {
        send(name, "cn|" + gid);
    }
}
