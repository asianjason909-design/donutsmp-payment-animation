package com.realphone;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Properties;

/** Passcode and Face ID for the lock screen. The passcode is stored only as a salted hash on this computer. */
public final class Security {
    public enum Mode { UNLOCK, SET_NEW, SET_CONFIRM, VERIFY_REMOVE, VERIFY_CHANGE }

    public static Mode mode = Mode.UNLOCK;
    public static final StringBuilder entry = new StringBuilder();
    public static String message = "";
    public static int shake, lockTicks, failures;

    public static boolean faceId;
    public static int faceState, faceTicks;       // 0 idle, 1 scanning, 2 recognised, 3 failed

    private static String hash, salt, owner, first;
    private static boolean loaded;

    private Security() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("security.properties");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) {
                Properties p = new Properties();
                p.load(Files.newBufferedReader(file()));
                hash = p.getProperty("hash"); salt = p.getProperty("salt"); owner = p.getProperty("owner");
                faceId = "true".equals(p.getProperty("face"));
            }
        } catch (Exception ignored) {}
    }

    private static void save() {
        try {
            if (hash == null) { Files.deleteIfExists(file()); return; }
            Files.createDirectories(file().getParent());
            Properties p = new Properties();
            p.setProperty("hash", hash); p.setProperty("salt", salt);
            p.setProperty("face", Boolean.toString(faceId));
            if (owner != null) p.setProperty("owner", owner);
            try (var w = Files.newBufferedWriter(file())) { p.store(w, "Realistic Phone security"); }
        } catch (Exception ignored) {}
    }

    public static boolean hasPasscode() {
        load();
        return hash != null && !hash.isEmpty();
    }

    private static String digest(String code, String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((s + ":" + code).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean check(String code) {
        return hasPasscode() && digest(code, salt).equals(hash);
    }

    private static void setPasscode(String code) {
        byte[] r = new byte[8];
        new SecureRandom().nextBytes(r);
        StringBuilder sb = new StringBuilder();
        for (byte b : r) sb.append(String.format("%02x", b));
        salt = sb.toString();
        hash = digest(code, salt);
        save();
    }

    public static void begin(Mode m) {
        mode = m; entry.setLength(0); first = null; message = ""; shake = 0;
    }

    public static String title() {
        return switch (mode) {
            case UNLOCK -> lockTicks > 0 ? "Phone Unavailable" : "Enter Passcode";
            case SET_NEW -> "Enter a new passcode";
            case SET_CONFIRM -> "Re-enter your passcode";
            case VERIFY_REMOVE, VERIFY_CHANGE -> "Enter your passcode";
        };
    }

    /** Lock screen tap: go to the keypad if a passcode is set, otherwise just unlock. */
    public static void tryUnlock() {
        if (hasPasscode()) { begin(Mode.UNLOCK); Phone.go(Phone.Page.PASSCODE); Sfx.play("swipe"); }
        else Phone.unlock();
    }

    public static void digit(char d) {
        if (lockTicks > 0 || entry.length() >= 4) return;
        entry.append(d);
        Sfx.play("key", 1f, 0.6f);
        if (entry.length() == 4) submit();
    }

    public static void backspace() {
        if (entry.length() > 0) entry.setLength(entry.length() - 1);
    }

    public static void cancel() {
        entry.setLength(0);
        Sfx.play("tap");
        Phone.go(mode == Mode.UNLOCK ? Phone.Page.LOCK : Phone.Page.SECURITY);
        if (mode == Mode.UNLOCK) startFaceScan();
    }

    private static void fail(String msg) {
        message = msg; shake = 20; entry.setLength(0);
        Sfx.play("error");
    }

    private static void submit() {
        String code = entry.toString();
        switch (mode) {
            case UNLOCK -> {
                if (check(code)) { failures = 0; entry.setLength(0); Phone.unlock(); }
                else {
                    failures++;
                    if (failures >= 5) { failures = 0; lockTicks = 600; fail("Try again in 30 seconds"); }
                    else fail("Wrong passcode");
                }
            }
            case SET_NEW -> { first = code; mode = Mode.SET_CONFIRM; entry.setLength(0); message = ""; }
            case SET_CONFIRM -> {
                if (code.equals(first)) {
                    setPasscode(code);
                    entry.setLength(0);
                    Sfx.play("unlock");
                    Phone.toast("Passcode on");
                    Phone.go(Phone.Page.SECURITY);
                } else { mode = Mode.SET_NEW; first = null; fail("Passcodes didn't match"); }
            }
            case VERIFY_REMOVE -> {
                if (check(code)) {
                    hash = null; salt = null; faceId = false; owner = null; save();
                    entry.setLength(0);
                    Phone.toast("Passcode off");
                    Phone.go(Phone.Page.SECURITY);
                } else fail("Wrong passcode");
            }
            case VERIFY_CHANGE -> {
                if (check(code)) begin(Mode.SET_NEW); else fail("Wrong passcode");
            }
        }
    }

    // ------------------------------------------------------------ Face ID
    public static void setFaceId(boolean on) {
        load();
        if (on && !hasPasscode()) { Phone.toast("Set a passcode first"); Sfx.play("error", 1.2f, 0.4f); return; }
        Minecraft mc = Minecraft.getInstance();
        faceId = on;
        owner = on && mc.player != null ? mc.player.getUUID().toString() : null;
        save();
        if (on) { Sfx.play("connect"); Phone.toast("Face ID set up"); }
        else Sfx.play("tap");
    }

    public static void startFaceScan() {
        if (hasPasscode() && faceId && !Phone.unlocked && Phone.page == Phone.Page.LOCK) { faceState = 1; faceTicks = 0; }
        else faceState = 0;
    }

    /** Called when the phone is put away. */
    public static void reset() {
        faceState = 0; entry.setLength(0); mode = Mode.UNLOCK; message = ""; first = null;
    }

    public static void tick() {
        if (shake > 0) shake--;
        if (lockTicks > 0 && --lockTicks == 0) message = "";
        if (faceState == 0) return;
        faceTicks++;
        if (!Phone.held || Phone.page != Phone.Page.LOCK) { if (faceState != 2) faceState = 0; }
        if (faceState == 1 && faceTicks >= 26) {
            Minecraft mc = Minecraft.getInstance();
            boolean ok = mc.player != null && mc.player.getUUID().toString().equals(owner);
            faceState = ok ? 2 : 3;
            faceTicks = 0;
            Sfx.play(ok ? "connect" : "error", 1f, 0.5f);
        } else if (faceState == 2 && faceTicks >= 18) {
            faceState = 0;
            if (Phone.held && Phone.page == Phone.Page.LOCK) Phone.unlock();
        } else if (faceState == 3 && faceTicks >= 60) {
            faceState = 0;
        }
    }
}
