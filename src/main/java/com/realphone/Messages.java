package com.realphone;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Messages app. Private messages sent to you (and the server's "you sent..." echo of the ones you send)
 * are pulled out of chat and kept here. Replying sends the normal /msg command, so it works on any server.
 * Conversations are saved, so they are still there after you leave and rejoin.
 */
public final class Messages {
    public record Msg(boolean mine, String text) {}

    public static final class Convo {
        public final String name;
        public final List<Msg> msgs = new ArrayList<>();
        Convo(String n) { name = n; }
    }

    private record Sent(String name, String text, int tick) {}

    public static final LinkedHashMap<String, Convo> threads = new LinkedHashMap<>();
    public static String open;
    public static final StringBuilder input = new StringBuilder();
    public static int unread;
    public static boolean learning;                     // waiting for a friend to send "test"
    private static final ArrayDeque<Sent> SENT = new ArrayDeque<>();

    private Messages() {}

    private static boolean isOnline(String name) {
        for (PlayerInfo pi : Phone.contacts()) if (pi.getProfile().name().equalsIgnoreCase(name)) return true;
        return false;
    }

    private static boolean plausible(String name) {
        return ChatParse.hasLearned() || isOnline(name) || get(name) != null;
    }

    /** @return true if the chat line was a private message (so it should be hidden from chat). */
    public static boolean handleIncoming(String raw) {
        String s = raw.replaceAll("\u00a7.", "").trim();
        if (s.isEmpty()) return false;
        if (PhoneNet.containsSignal(s)) return PhoneNet.onLine(s);     // call / chess signals: always hidden

        ChatParse.Result r = ChatParse.parse(s);
        if (learning && r.dir() != ChatParse.Dir.ECHO) {
            if (r.dir() == ChatParse.Dir.INCOMING && r.body().toLowerCase(Locale.ROOT).contains("test")) {
                learning = false;
                Phone.toast("Messages already work here");
            } else if (r.dir() == ChatParse.Dir.NONE && ChatParse.learnFrom(s)) {
                learning = false;
                r = ChatParse.parse(s);
                Phone.toast("Learned! Messages show here now");
                Sfx.play("unlock");
            }
        }
        switch (r.dir()) {
            case INCOMING -> {
                if (!plausible(r.name())) return false;
                incoming(r.name(), r.body());
                return true;
            }
            case ECHO -> {
                if (!plausible(r.name())) return false;
                if (!alreadyHave(r.name(), true, r.body())) add(r.name(), true, r.body());
                return true;
            }
            default -> {
                return hideSentEcho(s);          // unknown format, but it is clearly the echo of what we just sent
            }
        }
    }

    private static void incoming(String name, String body) {
        add(name, false, body);
        boolean viewing = Phone.held && Phone.page == Phone.Page.THREAD && name.equalsIgnoreCase(open);
        if (!viewing) {
            unread++;
            Phone.push("message", name, body, null);
        }
    }

    private static boolean hideSentEcho(String s) {
        while (!SENT.isEmpty() && Phone.clock - SENT.peekFirst().tick() > 200) SENT.removeFirst();
        String low = s.toLowerCase(Locale.ROOT);
        for (Sent x : SENT) {
            if (low.contains(x.text().toLowerCase(Locale.ROOT)) && low.contains(x.name().toLowerCase(Locale.ROOT))) {
                SENT.remove(x);
                return true;
            }
        }
        return false;
    }

    private static boolean alreadyHave(String name, boolean mine, String text) {
        Convo c = get(name);
        if (c == null || c.msgs.isEmpty()) return false;
        Msg last = c.msgs.get(c.msgs.size() - 1);
        return last.mine() == mine && last.text().equals(text);
    }

    public static void add(String name, boolean mine, String text) {
        String key = name.toLowerCase(Locale.ROOT);
        Convo c = threads.remove(key);
        if (c == null) c = new Convo(name);
        c.msgs.add(new Msg(mine, text));
        if (c.msgs.size() > 100) c.msgs.remove(0);
        threads.put(key, c);
        Store.saveMessages();
    }

    public static Convo get(String name) {
        return name == null ? null : threads.get(name.toLowerCase(Locale.ROOT));
    }

    public static void open(String name) {
        open = name;
        input.setLength(0);
        unread = 0;
    }

    public static void send() {
        Minecraft mc = Minecraft.getInstance();
        String text = input.toString().trim();
        if (open == null || text.isEmpty() || mc.player == null) return;
        PhoneNet.ensureLoaded();
        SENT.add(new Sent(open, text, Phone.clock));
        mc.player.connection.sendCommand(PhoneNet.cmd + " " + open + " " + text);
        add(open, true, text);
        input.setLength(0);
        Sfx.play("send");
    }
}
