package com.realphone;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import org.joml.Matrix3x2f;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;

/**
 * Talks to the MCEF Modern browser library (a real Chromium browser for Minecraft) by name at runtime.
 * Nothing here is needed to compile, so the mod builds and runs fine without MCEF Modern installed.
 * Method names and signatures come from MCEF Modern's public API (net.dimaskama.mcef.api).
 */
final class YouTubeBridge {
    private static Method mInitialize, mGetFuture, mGetStage, mGetPercentage, mCreateBrowser;
    private static Method mResize, mSetFocus, mClicked, mReleased, mScrolled, mMoved, mKeyDown, mKeyUp, mChar, mView, mClose, mCef;
    private static Method mLoadUrl, mFrameRate, mGoBack, mCanGoBack, mReload, mRunJs;
    static int volume = 10;           // 0..10, applied to every video/audio in the page
    private static int lastVolSent = -1, volTimer;
    private static boolean linked;

    private static Object init;       // MCEFApi.Initialization
    private static Object browser;    // MCEFBrowser
    private static int frames;
    private static boolean pageRequested;
    private static String failure;

    private YouTubeBridge() {}

    static boolean isOpen() { return browser != null; }

    private static void link() throws ReflectiveOperationException {
        if (linked) return;
        Class<?> api = Class.forName("net.dimaskama.mcef.api.MCEFApi");
        Class<?> ini = Class.forName("net.dimaskama.mcef.api.MCEFApi$Initialization");
        Class<?> br = Class.forName("net.dimaskama.mcef.api.MCEFBrowser");
        Class<?> cef = Class.forName("org.cef.browser.CefBrowser");
        mInitialize = api.getMethod("initialize");
        mCreateBrowser = api.getMethod("createBrowser", String.class, boolean.class);
        mGetFuture = ini.getMethod("getFuture");
        mGetStage = ini.getMethod("getStage");
        mGetPercentage = ini.getMethod("getPercentage");
        mResize = br.getMethod("resize", int.class, int.class);
        mSetFocus = br.getMethod("setFocus", boolean.class);
        mClicked = br.getMethod("onMouseClicked", MouseButtonEvent.class, boolean.class);
        mReleased = br.getMethod("onMouseReleased", MouseButtonEvent.class);
        mScrolled = br.getMethod("onMouseScrolled", int.class, int.class, double.class);
        mMoved = br.getMethod("onMouseMoved", int.class, int.class);
        mKeyDown = br.getMethod("onKeyPressed", KeyEvent.class);
        mKeyUp = br.getMethod("onKeyReleased", KeyEvent.class);
        mChar = br.getMethod("onCharTyped", CharacterEvent.class);
        mView = br.getMethod("getTextureView");
        mClose = br.getMethod("close");
        mCef = br.getMethod("getCefBrowser");
        mLoadUrl = cef.getMethod("loadURL", String.class);
        mFrameRate = cef.getMethod("setWindowlessFrameRate", int.class);
        mGoBack = cef.getMethod("goBack");
        mCanGoBack = cef.getMethod("canGoBack");
        mReload = cef.getMethod("reload");
        mRunJs = cef.getMethod("executeJavaScript", String.class, String.class, int.class);
        linked = true;
    }

    private static Object call(Method m, Object target, Object... args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() != null ? e.getCause() : e;
        }
    }

    /** Draws the page into the given rectangle (phone units). Returns a status text (title|subtitle) while it isn't ready. */
    static String draw(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (failure != null) return failure;
        try {
            link();
            if (browser == null) {
                if (init == null) init = call(mInitialize, null);          // first time: downloads the browser engine
                CompletableFuture<?> f = (CompletableFuture<?>) call(mGetFuture, init);
                if (f.isCompletedExceptionally()) {
                    failure = "YouTube couldn't start|Check logs/latest.log";
                    return failure;
                }
                if (!f.isDone()) {
                    float pct = (Float) call(mGetPercentage, init);
                    String stage = String.valueOf(call(mGetStage, init));
                    String label = switch (stage) {
                        case "DOWNLOADING" -> "Downloading";
                        case "EXTRACTING" -> "Unpacking";
                        case "INSTALL" -> "Installing";
                        default -> "Starting";
                    };
                    return "First-time setup|" + label + (pct >= 0 ? " " + (int) pct + "%" : "...");
                }
                Object api = f.getNow(null);
                browser = call(mCreateBrowser, api, "about:blank", false);
                call(mResize, browser, YouTubeApp.PX_W, YouTubeApp.PX_H);
                call(mSetFocus, browser, true);
                try { call(mFrameRate, call(mCef, browser), 30); } catch (Throwable ignored) {}
                frames = 0;
                pageRequested = false;
            }
            frames++;
            if (!pageRequested && frames > 30) {
                pageRequested = true;
                mobileMode();
                call(mLoadUrl, call(mCef, browser), "https://m.youtube.com");
            }
            if (pageRequested && (volume != lastVolSent || ++volTimer > 60)) { volTimer = 0; lastVolSent = volume; applyVolume(); }
            GpuTextureView view = (GpuTextureView) call(mView, browser);
            if (view == null) return "YouTube|Loading...";
            g.guiRenderState.addGuiElement(new BlitRenderState(
                    RenderPipelines.GUI_TEXTURED,
                    TextureSetup.singleTexture(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)),
                    new Matrix3x2f(g.pose()),
                    x, y, x + w, y + h,
                    0.0F, 1.0F, 0.0F, 1.0F,
                    0xFFFFFFFF,
                    g.scissorStack.peek()
            ));
            return null;
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            failure = "YouTube needs an update|MCEF Modern version differs";
            return failure;
        } catch (Throwable t) {
            failure = "YouTube error|" + t.getClass().getSimpleName();
            return failure;
        }
    }

    /** Ask for the phone version of the site (best effort; the normal site is used if this isn't possible). */
    private static void mobileMode() {
        devtools("Emulation.setUserAgentOverride",
                "{\"userAgent\":\"Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Mobile Safari/537.36\"}");
        devtools("Emulation.setTouchEmulationEnabled", "{\"enabled\":true,\"maxTouchPoints\":5}");   // the page accepts finger swipes
    }

    /** Sends a Chrome DevTools command to the page. Returns false if this browser build doesn't allow it. */
    private static boolean devtools(String method, String json) {
        try {
            Object cef = call(mCef, browser);
            Object dt = cef.getClass().getMethod("getDevToolsClient").invoke(cef);
            Method m = dt.getClass().getMethod("executeDevToolsMethod", String.class, String.class);
            m.setAccessible(true);
            m.invoke(dt, method, json);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void js(String code) {
        try { call(mRunJs, call(mCef, browser), code, "https://m.youtube.com", 0); } catch (Throwable ignored) {}
    }

    private static String url() {
        try { return String.valueOf(call(mCef, browser).getClass().getMethod("getURL").invoke(call(mCef, browser))); }
        catch (Throwable t) { return ""; }
    }

    static boolean onShorts() { return browser != null && url().contains("/shorts"); }

    private static long lastSwipe;

    /**
     * Shorts don't scroll with a mouse wheel on the phone site, they need a finger swipe.
     * So one wheel notch = one real (trusted) swipe, sent through DevTools. dir 1 = next short, -1 = previous.
     */
    static void swipe(int dir) {
        long now = System.currentTimeMillis();
        if (now - lastSwipe < 450) return;            // one wheel notch often sends several events
        lastSwipe = now;
        final int x = YouTubeApp.PX_W / 2, from = YouTubeApp.PX_H / 2 + dir * 170, to = YouTubeApp.PX_H / 2 - dir * 170;
        Thread t = new Thread(() -> {
            boolean ok = devtools("Input.dispatchTouchEvent", "{\"type\":\"touchStart\",\"touchPoints\":[{\"x\":" + x + ",\"y\":" + from + "}]}");
            if (ok) {
                for (int i = 1; i <= 8; i++) {
                    int y = from + (to - from) * i / 8;
                    devtools("Input.dispatchTouchEvent", "{\"type\":\"touchMove\",\"touchPoints\":[{\"x\":" + x + ",\"y\":" + y + "}]}");
                    try { Thread.sleep(12); } catch (InterruptedException e) { return; }
                }
                devtools("Input.dispatchTouchEvent", "{\"type\":\"touchEnd\",\"touchPoints\":[]}");
            } else {
                // fallback: scroll the Shorts list one screen and press the arrow key YouTube listens for
                js("(function(d){var el=document.elementFromPoint(innerWidth/2,innerHeight/2);"
                        + "while(el&&!(el.scrollHeight>el.clientHeight+10&&/(auto|scroll)/.test(getComputedStyle(el).overflowY)))el=el.parentElement;"
                        + "(el||document.scrollingElement).scrollBy({top:d*innerHeight,behavior:'smooth'});"
                        + "document.dispatchEvent(new KeyboardEvent('keydown',{key:d>0?'ArrowDown':'ArrowUp',code:d>0?'ArrowDown':'ArrowUp',keyCode:d>0?40:38,bubbles:true}));"
                        + "})(" + dir + ")");
            }
        }, "realphone-swipe");
        t.setDaemon(true);
        t.start();
    }

    /** Switches between the phone site and the full (computer) site, staying on the same video. */
    static boolean desktop;

    static void toggleDesktop() {
        if (browser == null) return;
        desktop = !desktop;
        String u = url();
        if (u.isEmpty() || !u.contains("youtube.com")) u = "https://m.youtube.com/";
        u = u.replace("://m.youtube.com", "://www.youtube.com").replaceAll("[?&](app|persist_app)=[a-z0-9]+", "");
        if (!desktop) u = u.replace("://www.youtube.com", "://m.youtube.com");
        u += (u.contains("?") ? "&" : "?") + "app=" + (desktop ? "desktop" : "m") + "&persist_app=1";
        try { call(mLoadUrl, call(mCef, browser), u); } catch (Throwable ignored) {}
    }

    /** Pushes the volume (and the LIVE fix) into the page; re-applied every couple of seconds so new videos obey it too. */
    private static void applyVolume() {
        js("window.__rpVol=" + (volume / 10.0) + ";if(!window.__rpTimer){window.__rpTimer=setInterval(function(){"
                + "document.querySelectorAll('video,audio').forEach(function(m){try{m.volume=window.__rpVol;}catch(e){}});},400);}"
                + "document.querySelectorAll('video,audio').forEach(function(m){try{m.volume=window.__rpVol;}catch(e){}});"
                + LIVE_FIX);
    }

    /**
     * Live videos on the phone site can come in a format this built-in browser can't play.
     * If a video fails with "format not supported", reopen it on the full YouTube site, which offers other formats.
     */
    private static final String LIVE_FIX =
            "if(!window.__rpLive){window.__rpLive=1;setInterval(function(){var v=document.querySelector('video');"
            + "if(v&&v.error&&(v.error.code==3||v.error.code==4)&&location.hostname.indexOf('m.')==0&&!window.__rpMoved){window.__rpMoved=1;"
            + "var u=location.href.replace('://m.youtube.com','://www.youtube.com');location.href=u+(u.indexOf('?')<0?'?':'&')+'app=desktop';}},1500);}";

    static void setVolume(int v) { volume = Math.max(0, Math.min(10, v)); lastVolSent = -1; }

    /** Goes back one page inside the phone's browser. Returns false when there is nowhere to go back to. */
    static boolean goBack() {
        if (browser == null) return false;
        try {
            Object cef = call(mCef, browser);
            if (!(Boolean) call(mCanGoBack, cef)) return false;
            call(mGoBack, cef);
            return true;
        } catch (Throwable t) { return false; }
    }

    static void reload() {
        if (browser == null) return;
        try { call(mReload, call(mCef, browser)); } catch (Throwable ignored) {}
    }

    static void mouseMove(int x, int y) { run(mMoved, x, y); }

    static void mouseClick(MouseButtonEvent e, boolean doubled) { run(mClicked, e, doubled); }

    static void mouseRelease(MouseButtonEvent e) { run(mReleased, e); }

    static void scroll(int x, int y, double amount) {
        if (onShorts()) { swipe(amount < 0 ? 1 : -1); return; }
        run(mScrolled, x, y, amount);
    }

    static void key(KeyEvent e, boolean down) { run(down ? mKeyDown : mKeyUp, e); }

    static void chr(CharacterEvent e) { run(mChar, e); }

    private static void run(Method m, Object... args) {
        if (browser == null || m == null) return;
        try { call(m, browser, args); } catch (Throwable ignored) {}
    }

    /** Closes the page (stops any video and its sound). */
    static void close() {
        if (browser != null) {
            try { call(mClose, browser); } catch (Throwable ignored) {}
            browser = null;
        }
        pageRequested = false;
    }
}
