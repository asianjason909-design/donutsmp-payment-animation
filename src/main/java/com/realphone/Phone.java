package com.realphone;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Phone state + per-tick logic. */
public final class Phone {
    public enum Page { LOCK, HOME, CONTACTS, CALLING, INCALL, INCOMING, CAMERA, PHOTOS, CLOCK, WEATHER, MAPS, SETTINGS, MUSIC, MESSAGES, THREAD, CHESS, CHESSPICK, PASSCODE, SECURITY, YOUTUBE, RUNNER }

    public static boolean held;
    // screen power: it switches on a moment after you raise the phone and off as you put it away
    public static boolean screenOn;
    public static float screenLevel, prevScreenLevel;     // 0 = black glass, 1 = fully lit
    public static int wakeDelay;
    public static boolean touchMode;
    public static boolean zoomHeld;
    public static float raise, prevRaise;      // 0 = hidden below screen, 1 = held up
    public static float zoom, prevZoom;        // 0 normal, 1 zoomed
    public static float swayX, swayY, prevSwayX, prevSwayY;
    private static float lastYaw, lastPitch;

    public static Page page = Page.LOCK;
    public static boolean unlocked;
    public static int pageTicks;

    // FaceTime
    public static String callName = "";
    public static UUID callUuid;
    public static int callTicks;
    public static boolean muted;

    // Settings / toast / music
    public static int wallpaper;
    public static boolean soundsOn = true;
    public static String toastText = "";
    public static int toastTicks;
    public static int song = -1, songStep, songTick;
    public static boolean songPaused;
    public static int musicScroll;

    // Notification banner at the top of the screen (kind: "message", "facetime", "call")
    public static String notifKind = "", notifTitle = "", notifBody = "";
    public static java.util.UUID notifUuid;
    public static int notifTicks, notifAge;
    public static String notifId, notifExtra = "";
    public static boolean callOnline;          // a real call with another player (not the demo contact)
    public static String callId;
    public static int deleteArm = -1, deleteArmTicks;
    public static int delPhotoArm = -1, delPhotoTicks;
    public static final StringBuilder search = new StringBuilder();     // the search bar text on FaceTime / Messages / Chess
    public static int scroll, threadScroll;      // mouse-wheel scrolling of lists / chat history
    public static int clock;                  // counts game ticks while the mod is running
    public static final String[] SONG_NAMES = {"Twinkle Twinkle", "Little Lamb", "Ode to Joy", "Calm Blocks"};
    private static final int[][] SONGS = {
        {12,12,19,19,21,21,19,-1,17,17,16,16,14,14,12,-1,19,19,17,17,16,16,14,-1,19,19,17,17,16,16,14,-1,12,12,19,19,21,21,19,-1,17,17,16,16,14,14,12,-1},
        {16,14,12,14,16,16,16,-1,14,14,14,-1,16,19,19,-1,16,14,12,14,16,16,16,16,14,14,16,14,12,-1,-1,-1},
        {16,16,17,19,19,17,16,14,12,12,14,16,16,14,14,-1,16,16,17,19,19,17,16,14,12,12,14,16,14,12,12,-1},
        {12,16,19,16,14,17,21,17,16,19,23,19,17,21,24,21,19,16,12,-1,-1,-1,-1,-1}
    };
    public static int songLength() { return song < 0 ? 1 : SONGS[song].length; }

    public static void toast(String s) { toastText = s; toastTicks = 60; }

    public static void play(int i) { Media.stop(); songPaused = false; song = i; songStep = 0; songTick = 0; }
    public static void stopSong() { song = -1; songPaused = false; }

    // Camera
    public static final List<Photo> photos = new ArrayList<>();
    public static int viewing = -1;
    public static float flash;
    /** Frames left to hide the phone before a screenshot is taken (so photos don't contain the phone). */
    public static int hideFrames;
    private static int captureCountdown = -1;
    private static boolean videoCapture;
    /** Index of the photo being sent to a friend (the friend picker is shared with Chess); -1 = none. */
    public static int photoSendIdx = -1;
    private static int photoId;

    private Phone() {}

    public static boolean hidden() { return hideFrames > 0 || captureCountdown >= 0; }

    public static void toggle() {
        held = !held;
        if (held) {
            Sfx.play("pickup");
            page = Page.LOCK;                       // it will wake up on the lock screen
            pageTicks = 0;
            Security.reset();
            screenOn = false;                       // black while the phone comes up...
            screenLevel = prevScreenLevel = 0f;
            wakeDelay = 7;                          // ...then the screen turns on
        } else {
            Sfx.play("putaway");
            touchMode = false;
            if (page == Page.CALLING || page == Page.INCALL) endCall();
            // Putting the phone away switches it off and locks it. Music keeps playing:
            // it runs on its own thread (your songs) / the tick (note block songs), not on the screen.
            unlocked = false;
            page = Page.LOCK;
            pageTicks = 0;
            viewing = -1;
            Security.reset();
            screenOn = false;                       // screen goes dark as the phone is lowered
            wakeDelay = 0;
            Sfx.play("tap", 0.8f, 0.5f);            // side button click
        }
    }

    /** Turns the screen on (side button click, fade in, then Face ID if it is set up). */
    public static void wake() {
        if (screenOn) return;
        screenOn = true;
        Sfx.play("tap", 1.5f, 0.5f);
        Security.startFaceScan();
    }

    // page transition (app opening / closing animation)
    public static Page prevPage = Page.LOCK;
    private static long pageChangedAt;
    public static float openX, openY;
    public static boolean torch;

    /** 0 right after a page change, 1 when the animation is finished (about a quarter second). */
    public static float transition() {
        return Math.min(1f, (System.nanoTime() - pageChangedAt) / 260_000_000f);
    }

    // battery: drains slowly while the screen is on, charges while the phone is away
    private static float batteryLevel = 100f;

    public static int battery() { return Math.max(1, Math.round(batteryLevel)); }

    public static void go(Page p) {
        if (p != page) {
            prevPage = page;
            pageChangedAt = System.nanoTime();
            if (page == Page.HOME && p != Page.LOCK && p != Page.PASSCODE) Sfx.play("open");
        }
        search.setLength(0);
        scroll = 0;
        threadScroll = 0; page = p; pageTicks = 0; viewing = -1; }

    public static void unlock() { unlocked = true; go(Page.HOME); Sfx.play("unlock"); }

    public static void lock() { unlocked = false; go(Page.LOCK); Sfx.play("lock"); }

    // ---- FaceTime ----
    public static void startCall(String name, UUID uuid) {
        callName = name; callUuid = uuid; callTicks = 0; muted = false;
        callOnline = uuid != null;
        callId = null;
        if (callOnline) { callId = PhoneNet.newId(); PhoneNet.send(name, "call|" + callId); }
        go(Page.CALLING);
    }

    /** Shows a banner at the top of the screen. Calls ring until you answer (Y) or dismiss (N). */
    public static void push(String kind, String title, String body, java.util.UUID uuid) {
        notifKind = kind; notifTitle = title; notifBody = body; notifUuid = uuid;
        notifId = null; notifExtra = "";
        notifAge = 0;
        boolean quiet = kind.equals("message") || kind.equals("info");
        notifTicks = quiet ? 140 : 600;
        Sfx.play(kind.equals("facetime") || kind.equals("call") ? "ring" : "notify");
    }

    public static boolean notifIsCall() { return notifKind.equals("facetime") || notifKind.equals("call"); }

    /** Calls and chess challenges have accept / decline buttons; messages and info banners don't. */
    public static boolean notifHasButtons() { return !(notifKind.equals("message") || notifKind.equals("info")); }

    public static void acceptNotification() {
        if (notifTicks <= 0) return;
        String kind = notifKind, id = notifId, title = notifTitle, extra = notifExtra;
        notifTicks = 0;
        if (kind.equals("info")) return;
        if (!held) { held = true; Sfx.play("pickup"); }
        if (!screenOn) { wakeDelay = 0; wake(); }
        if (!Security.hasPasscode()) unlocked = true;
        boolean isCall = kind.equals("facetime") || kind.equals("call");
        if (!isCall && !unlocked) {                      // messages and chess need the phone unlocked
            go(Page.LOCK);
            Security.startFaceScan();
            toast("Unlock to continue");
            return;
        }
        switch (kind) {
            case "message" -> { Messages.open(title); go(Page.THREAD); }
            case "chess" -> {
                if (id != null) PhoneNet.chessAccept(title, id, "w".equals(extra));
                go(Page.CHESS);
            }
            default -> {
                callName = title; callUuid = notifUuid; callTicks = 0; muted = false;
                callOnline = id != null; callId = id;
                if (id != null) PhoneNet.send(title, "ans|" + id);
                Sfx.play("connect");
                go(Page.INCALL);
            }
        }
    }

    public static void declineNotification() {
        if (notifTicks <= 0) return;
        if (notifIsCall()) Sfx.play("hangup");
        if (notifId != null) {
            if (notifKind.equals("facetime") || notifKind.equals("call")) PhoneNet.send(notifTitle, "dec|" + notifId);
            else if (notifKind.equals("chess")) PhoneNet.chessDecline(notifTitle, notifId);
        }
        notifTicks = 0;
    }

    public static void acceptCall() {
        Sfx.play("connect"); callTicks = 0; go(Page.INCALL);
        if (callOnline && callId != null) FaceLink.startCall(callName, callId);      // voice + video link
    }

    public static void endCall() {
        if (callOnline && callId != null) PhoneNet.send(callName, "end|" + callId);
        callOnline = false; callId = null;
        FaceLink.endCall();
        Sfx.play("hangup");
        go(unlocked ? Page.HOME : Page.LOCK);
    }

    /** The other player declined or hung up. */
    public static void remoteHungUp(String message) {
        callOnline = false; callId = null;
        FaceLink.endCall();
        Sfx.play("hangup");
        toast(message);
        if (page == Page.CALLING || page == Page.INCALL) go(unlocked ? Page.HOME : Page.LOCK);
    }

    // ---- Camera ----
    public static void shutter() {
        if (captureCountdown >= 0) return;               // already taking one
        Sfx.play("shutter");
        flash = 1f;
        hideFrames = 2;
        captureCountdown = 2;
        hideWorldOverlays(true);                          // no hotbar, hands or HUD in the picture
    }

    // ---- tick ----
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        prevRaise = raise; prevZoom = zoom; prevSwayX = swayX; prevSwayY = swayY;
        prevScreenLevel = screenLevel;
        if (held && !screenOn && wakeDelay > 0 && --wakeDelay == 0) wake();
        screenLevel = screenOn ? Math.min(1f, screenLevel + 0.22f) : Math.max(0f, screenLevel - 0.3f);
        raise += ((held ? 1f : 0f) - raise) * 0.28f;
        if (Math.abs((held ? 1f : 0f) - raise) < 0.002f) raise = held ? 1f : 0f;
        float zt = zoomHeld ? 1f : 0f;
        zoom += (zt - zoom) * 0.3f;

        if (mc.player != null) {
            float yaw = mc.player.getYRot(), pitch = mc.player.getXRot();
            float dy = net.minecraft.util.Mth.wrapDegrees(yaw - lastYaw), dp = pitch - lastPitch;
            lastYaw = yaw; lastPitch = pitch;
            swayX += (-dy * 0.35f - swayX) * 0.2f;
            swayY += (-dp * 0.35f - swayY) * 0.2f;
            swayX = net.minecraft.util.Mth.clamp(swayX, -14f, 14f);
            swayY = net.minecraft.util.Mth.clamp(swayY, -10f, 10f);
        }

        pageTicks++;
        batteryLevel = screenOn ? Math.max(4f, batteryLevel - 1f / (20 * 75)) : Math.min(100f, batteryLevel + 1f / (20 * 15));
        if (page != Page.RUNNER || !held) RunnerGame.pause();
        if (flash > 0) flash = Math.max(0, flash - 0.12f);
        if (toastTicks > 0) toastTicks--;
        if (notifTicks > 0) {
            notifTicks--; notifAge++;
            if (notifIsCall() && notifAge % 76 == 0 && notifTicks > 0) Sfx.play("ring");
        }
        ChessGame.tick();
        PhoneNet.tick();
        FaceLink.tick();
        Security.tick();
        if (deleteArmTicks > 0 && --deleteArmTicks == 0) deleteArm = -1;
        if (delPhotoTicks > 0 && --delPhotoTicks == 0) delPhotoArm = -1;
        clock++;
        if (page != Page.YOUTUBE) YouTubeApp.closeIfOpen();      // leaving YouTube stops the video
        if (song >= 0 && !songPaused) {
            if (songTick-- <= 0) {
                int[] notes = SONGS[song];
                if (songStep >= notes.length) { song = -1; }
                else { int n = notes[songStep++]; if (n >= 0) Sfx.note(n); songTick = 5; }
            }
        }
        if (hideFrames > 0) hideFrames--;

        if (page == Page.INCOMING && pageTicks % 76 == 1) Sfx.play("ring");
        if (page == Page.CALLING) {
            if (pageTicks % 80 == 1) Sfx.play("ringback");
            // No networking yet: the call "connects" after a few rings so you can see the UI.
            if (!callOnline && pageTicks > 150) acceptCall();
            if (callOnline && pageTicks > 600) { remoteHungUp("No answer"); }
        }
        if (page == Page.INCALL) callTicks++;

        if (captureCountdown >= 0) {
            if (captureCountdown == 0) { capture(); captureCountdown = -1; }
            else captureCountdown--;
        }
    }

    /** Grabs one small frame of what the camera sees (without HUD or phone) for the live FaceTime video. */
    static void requestVideoFrame() {
        if (captureCountdown >= 0) return;
        hideFrames = 2;
        captureCountdown = 2;
        videoCapture = true;
        hideWorldOverlays(true);
    }

    private static void captureVideo() {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.takeScreenshot(mainTarget(mc), (NativeImage img) -> {
            byte[] jpg = null;
            try { jpg = Store.screenshotJpeg(img, 256, 0.5f); } catch (Exception | LinkageError ignored) {}
            img.close();
            if (jpg != null) FaceLink.onLocalFrame(jpg);
        });
    }

    /** A photo that arrived from a friend: keep it in the phone's private storage and show it in Photos. */
    public static void addPhotoPng(byte[] png) throws java.io.IOException {
        Minecraft mc = Minecraft.getInstance();
        String file = Store.savePhoto(png);
        NativeImage ni = NativeImage.read(new java.io.ByteArrayInputStream(png));
        Identifier id = Identifier.fromNamespaceAndPath("realphone", "photo/" + (photoId++));
        mc.getTextureManager().register(id, new DynamicTexture(() -> "realphone photo", ni));
        photos.add(new Photo(id, ni.getWidth(), ni.getHeight(), file));
    }

    private static void capture() {
        try { if (videoCapture) captureVideo(); else captureRaw(); }
        finally { videoCapture = false; hideWorldOverlays(false); }
    }

    // ---- hiding everything except what the camera sees ----
    private static boolean overlayWasHidden;

    /**
     * Hides (or restores) the hotbar, hearts, crosshair, chat and your hand, so a photo only shows the world.
     * Looked up by name so a renamed method in a future Minecraft version can't stop the mod from compiling.
     */
    private static void hideWorldOverlays(boolean hide) {
        Minecraft mc = Minecraft.getInstance();
        Object hud = mc.gui.hud;
        if (hide) overlayWasHidden = mc.gui.hud.isHidden();
        boolean target = hide || overlayWasHidden;
        if (mc.gui.hud.isHidden() != target) {
            if (!call(hud, "setHidden", boolean.class, target)) {
                if (!call(hud, "toggleHidden") && !call(hud, "toggle")) setBooleanField(hud, target);
            }
            if (hide && mc.gui.hud.isHidden() != target) toast("Couldn't hide the HUD for the photo");
        }
        call(mc.gameRenderer, "setRenderHand", boolean.class, !hide);      // hand (best effort)
    }

    private static boolean call(Object target, String name, Class<?> argType, Object arg) {
        try { target.getClass().getMethod(name, argType).invoke(target, arg); return true; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    private static boolean call(Object target, String name) {
        try { target.getClass().getMethod(name).invoke(target); return true; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    private static void setBooleanField(Object target, boolean value) {
        for (java.lang.reflect.Field f : target.getClass().getDeclaredFields()) {
            if (f.getType() == boolean.class && f.getName().toLowerCase().contains("hid")) {
                try { f.setAccessible(true); f.setBoolean(target, value); return; }
                catch (ReflectiveOperationException | RuntimeException ignored) {}
            }
        }
    }

    /** Takes a screenshot of the game and keeps it ONLY in memory as a texture. */
    private static void captureRaw() {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.takeScreenshot(mainTarget(mc), (NativeImage img) -> {
            int fullW = img.getWidth(), fullH = img.getHeight();
            byte[] small = null;
            try { small = Store.downscale(img); } catch (Exception | LinkageError ignored) {}
            final byte[] data = small;
            mc.execute(() -> {
                try {
                    Identifier id = Identifier.fromNamespaceAndPath("realphone", "photo/" + (photoId++));
                    NativeImage use = img;
                    int uw = fullW, uh = fullH;
                    String file = null;
                    if (data != null) {                 // keep a small copy: saved to the phone's private storage
                        use = NativeImage.read(new java.io.ByteArrayInputStream(data));
                        uw = use.getWidth(); uh = use.getHeight();
                        file = Store.savePhoto(data);
                        img.close();
                    }
                    mc.getTextureManager().register(id, new DynamicTexture(() -> "realphone photo", use));
                    photos.add(new Photo(id, uw, uh, file));
                } catch (Exception e) {
                    toast("Couldn't save the photo");
                }
            });
        });
    }

    public static void deletePhoto(int idx) {
        if (idx < 0 || idx >= photos.size()) return;
        Photo ph = photos.remove(idx);
        Store.deletePhotoFile(ph.file());
        Wallpaper.onPhotoRemoved(ph.texture());
        Minecraft.getInstance().getTextureManager().release(ph.texture());
        viewing = -1;
        delPhotoArm = -1;
        toast("Photo deleted");
        Sfx.play("putaway");
    }

    /** In 26.2 the main render target lives on the game renderer; look it up by name so a rename is easy to spot. */
    private static com.mojang.blaze3d.pipeline.RenderTarget mainTarget(Minecraft mc) {
        Object gr = mc.gameRenderer;
        try {
            try { return (com.mojang.blaze3d.pipeline.RenderTarget) gr.getClass().getMethod("mainRenderTarget").invoke(gr); }
            catch (NoSuchMethodException e) { return (com.mojang.blaze3d.pipeline.RenderTarget) gr.getClass().getField("mainRenderTarget").get(gr); }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not find the main render target", e);
        }
    }

    public static List<PlayerInfo> contacts() {
        Minecraft mc = Minecraft.getInstance();
        List<PlayerInfo> out = new ArrayList<>();
        if (mc.getConnection() == null || mc.player == null) return out;
        for (PlayerInfo pi : mc.getConnection().getOnlinePlayers()) {
            if (!pi.getProfile().id().equals(mc.player.getUUID())) out.add(pi);
        }
        return out;
    }
}
