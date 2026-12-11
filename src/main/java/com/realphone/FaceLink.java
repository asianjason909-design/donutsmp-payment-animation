package com.realphone;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import javax.sound.sampled.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * Connects the phone to a friend's phone directly (voice, live camera, photos), with no group and no server help.
 * The two players swap their addresses through the hidden private-message signal ("pa" = offer, "pb" = answer).
 */
final class FaceLink {
    static final Identifier REMOTE = Identifier.fromNamespaceAndPath("realphone", "call/remote");
    static final Identifier SELF = Identifier.fromNamespaceAndPath("realphone", "call/self");

    static boolean camOn = true;
    static boolean hasRemote, hasSelf;
    static int remoteW, remoteH, selfW, selfH;
    static String status = "";

    private static Link link;
    private static String peer = "", session = "";
    private static boolean forCall, dataSent;
    private static byte[] pendingPhoto;
    private static int age, closeIn = -1;
    private static boolean decodingRemote;
    private static volatile boolean audioOn;

    private FaceLink() {}

    static boolean connected() { return link != null && link.connected(); }

    // ------------------------------------------------------------------ starting
    /** The caller's side, once the friend has answered. */
    static void startCall(String name, String id) {
        open(name, id, true);
        discoverThenOffer();
    }

    static void sendPhoto(String name, int idx) {
        if (idx < 0 || idx >= Phone.photos.size()) return;
        byte[] jpg = Store.photoAsJpeg(Phone.photos.get(idx).file());
        if (jpg == null) { Phone.toast("Couldn't read that photo"); return; }
        if (link != null && forCall) { Phone.toast("Finish the call first"); return; }
        byte[] msg = new byte[jpg.length + 1];
        msg[0] = 1;
        System.arraycopy(jpg, 0, msg, 1, jpg.length);
        open(name, PhoneNet.newId(), false);
        pendingPhoto = msg;
        Phone.toast("Sending photo to " + name + "...");
        discoverThenOffer();
    }

    private static void open(String name, String id, boolean call) {
        close();
        try {
            link = new Link(id);
        } catch (Exception e) {
            link = null;
            Phone.toast("Couldn't open a connection");
            return;
        }
        peer = name; session = id; forCall = call; dataSent = false; age = 0; closeIn = -1;
        status = "Connecting...";
        final Link mine = link;
        mine.onConnected = () -> Minecraft.getInstance().execute(() -> connectedNow(mine));
        mine.onData = d -> Minecraft.getInstance().execute(() -> gotData(name, d));
        mine.onVideo = FaceLink::gotVideo;
        mine.onAudio = FaceLink::gotAudio;
        mine.onBye = () -> Minecraft.getInstance().execute(() -> { if (mine == link && !forCall) close(); });
    }

    private static void discoverThenOffer() {
        final Link mine = link;
        if (mine == null) return;
        Thread t = new Thread(() -> {
            String code = mine.discover();
            Minecraft.getInstance().execute(() -> {
                if (mine != link) return;
                if (code == null) { fail("Can't find a route to the internet link"); return; }
                PhoneNet.send(peer, "pa|" + session + "|" + code);
            });
        }, "realphone-discover");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ signals from the friend
    static void onOffer(String from, String id, String code) {
        if (!code.matches("[a-z0-9]{10,20}")) return;
        boolean isCall = Phone.callOnline && id.equals(Phone.callId) && from.equalsIgnoreCase(Phone.callName);
        if (!isCall) {
            boolean known = false;
            for (PlayerInfo pi : Phone.contacts()) if (pi.getProfile().name().equalsIgnoreCase(from)) known = true;
            if (!known || (link != null && forCall)) return;
        }
        if (link != null && session.equals(id)) return;            // we already did this one
        open(from, id, isCall);
        if (link == null) return;
        final Link mine = link;
        try { mine.connect(code); } catch (Exception e) { fail("Bad address from " + from); return; }
        Thread t = new Thread(() -> {
            String mineCode = mine.discover();
            Minecraft.getInstance().execute(() -> {
                if (mine != link) return;
                if (mineCode == null) { fail("Can't find a route to the internet link"); return; }
                PhoneNet.send(from, "pb|" + id + "|" + mineCode);
            });
        }, "realphone-discover");
        t.setDaemon(true);
        t.start();
    }

    static void onAnswer(String from, String id, String code) {
        if (link == null || !session.equals(id) || !code.matches("[a-z0-9]{10,20}")) return;
        try { link.connect(code); } catch (Exception e) { fail("Bad address from " + from); }
    }

    // ------------------------------------------------------------------ connected
    private static void connectedNow(Link l) {
        if (l != link) return;
        status = "Live";
        if (forCall) startAudio();
        else if (pendingPhoto != null && !dataSent) { dataSent = true; l.sendData(pendingPhoto); }
    }

    private static void gotData(String from, byte[] d) {
        if (d.length < 2 || d[0] != 1 || d.length > 700_000) return;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(d, 1, d.length - 1));
            if (img == null || img.getWidth() > 2000 || img.getHeight() > 2000) return;
            byte[] png = Store.toPng(img, 640);
            Phone.addPhotoPng(png);
            Phone.push("info", from, "Sent you a photo - open Photos", null);
            Sfx.play("notify");
        } catch (Exception | LinkageError ignored) {}
        if (!forCall) closeIn = 80;
    }

    private static void gotVideo(byte[] jpg) {
        if (decodingRemote || !Phone.callOnline) return;
        decodingRemote = true;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpg));
            if (img == null || img.getWidth() > 1000) return;
            byte[] png = Store.toPng(img, img.getWidth());
            NativeImage ni = NativeImage.read(new ByteArrayInputStream(png));
            Minecraft.getInstance().execute(() -> {
                Minecraft.getInstance().getTextureManager().register(REMOTE, new DynamicTexture(() -> "realphone call", ni));
                remoteW = ni.getWidth(); remoteH = ni.getHeight(); hasRemote = true;
            });
        } catch (Exception | LinkageError ignored) {
        } finally { decodingRemote = false; }
    }

    /** One of our own camera frames (small JPEG): sent to the friend and shown in the self view. */
    static void onLocalFrame(byte[] jpg) {
        Link l = link;
        if (l != null && l.connected() && camOn && forCall) l.sendVideo(jpg);
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpg));
            if (img == null) return;
            byte[] png = Store.toPng(img, img.getWidth());
            NativeImage ni = NativeImage.read(new ByteArrayInputStream(png));
            Minecraft.getInstance().execute(() -> {
                Minecraft.getInstance().getTextureManager().register(SELF, new DynamicTexture(() -> "realphone self", ni));
                selfW = ni.getWidth(); selfH = ni.getHeight(); hasSelf = true;
            });
        } catch (Exception | LinkageError ignored) {}
    }

    // ------------------------------------------------------------------ per tick
    static void tick() {
        if (link == null) return;
        age++;
        if (!link.connected()) {
            if (age > 500) fail("Couldn't connect to " + peer + " (they need the mod too)");
            return;
        }
        if (forCall) {
            if (Phone.page == Phone.Page.INCALL && camOn && age % 6 == 0) Phone.requestVideoFrame();
        } else {
            if (pendingPhoto != null && dataSent && !link.sendingData() && closeIn < 0) {
                Phone.toast("Photo sent to " + peer);
                Sfx.play("connect");
                closeIn = 40;
            }
            if (age > 1200) fail("Sending the photo took too long");
        }
        if (closeIn >= 0 && --closeIn < 0) close();
    }

    private static void fail(String message) {
        boolean wasCall = forCall;
        close();
        status = wasCall ? "No video link" : "";
        Phone.toast(message);
    }

    /** The call is over: closes the link only if it belongs to the call (a photo may still be going out). */
    static void endCall() { if (link != null && forCall) close(); }

    /** Ends everything (call over, or the transfer is done). */
    static void close() {
        stopAudio();
        Link l = link;
        link = null;
        if (l != null) { l.bye(); l.close(); }
        pendingPhoto = null;
        if (hasRemote || hasSelf) {
            hasRemote = hasSelf = false;
            Minecraft.getInstance().execute(() -> { release(REMOTE); release(SELF); });
        }
        status = "";
    }

    private static void release(Identifier id) {
        try { Minecraft.getInstance().getTextureManager().getClass().getMethod("release", Identifier.class).invoke(Minecraft.getInstance().getTextureManager(), id); }
        catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------ voice (16 kHz, mu-law)
    private static final AudioFormat FMT = new AudioFormat(16000f, 16, 1, true, false);
    private static TargetDataLine mic;
    private static SourceDataLine spk;

    private static void startAudio() {
        stopAudio();
        try {
            spk = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, FMT));
            spk.open(FMT, 8000);
            spk.start();
        } catch (Exception | LinkageError e) { spk = null; }
        try {
            mic = (TargetDataLine) AudioSystem.getLine(new DataLine.Info(TargetDataLine.class, FMT));
            mic.open(FMT, 6400);
            mic.start();
        } catch (Exception | LinkageError e) {
            mic = null;
            Phone.toast("No microphone found - you can still hear them");
        }
        audioOn = true;
        final TargetDataLine m = mic;
        if (m == null) return;
        Thread t = new Thread(() -> {
            byte[] pcm = new byte[640], out = new byte[320];
            while (audioOn && mic == m) {
                int n = m.read(pcm, 0, 640);
                if (n <= 0) continue;
                Link l = link;
                if (l == null || Phone.muted) continue;
                int samples = n / 2;
                for (int i = 0; i < samples; i++) out[i] = lin2ulaw((short) ((pcm[2 * i] & 0xFF) | (pcm[2 * i + 1] << 8)));
                l.sendAudio(out, samples);
            }
        }, "realphone-mic");
        t.setDaemon(true);
        t.start();
    }

    private static void stopAudio() {
        audioOn = false;
        TargetDataLine m = mic; mic = null;
        SourceDataLine s = spk; spk = null;
        try { if (m != null) { m.stop(); m.close(); } } catch (Throwable ignored) {}
        try { if (s != null) { s.stop(); s.close(); } } catch (Throwable ignored) {}
    }

    private static void gotAudio(byte[] u) {
        SourceDataLine s = spk;
        if (s == null || !Phone.callOnline) return;
        byte[] pcm = new byte[u.length * 2];
        for (int i = 0; i < u.length; i++) {
            short v = ulaw2lin(u[i]);
            pcm[2 * i] = (byte) v;
            pcm[2 * i + 1] = (byte) (v >> 8);
        }
        if (s.available() >= pcm.length) s.write(pcm, 0, pcm.length);      // a full buffer means we're behind: drop
    }

    static byte lin2ulaw(short pcm) {
        int v = pcm, sign = 0;
        if (v < 0) { v = -v; sign = 0x80; }
        if (v > 32635) v = 32635;
        v += 0x84;
        int exp = 7;
        for (int mask = 0x4000; (v & mask) == 0 && exp > 0; mask >>= 1) exp--;
        int mant = (v >> (exp + 3)) & 0x0F;
        return (byte) ~(sign | (exp << 4) | mant);
    }

    static short ulaw2lin(byte b) {
        int u = ~b & 0xFF;
        int sign = u & 0x80, exp = (u >> 4) & 7, mant = u & 15;
        int v = (((mant << 3) + 0x84) << exp) - 0x84;
        return (short) (sign != 0 ? -v : v);
    }
}
