package com.realphone;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** Touch mode: frees the cursor so you can tap the phone. The world keeps running behind it. */
public class PhoneScreen extends Screen {
    public PhoneScreen() { super(Component.literal("Phone")); }

    private float pressX, pressY;
    private boolean pressed;

    @Override public boolean isPauseScreen() { return false; }

    /** No dimming / blur behind the phone. */
    @Override public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        PhoneRenderer.draw(g, width, height, partialTick, true);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (AppPages.bannerClick(event.x(), event.y())) return true;
        float s = PhoneRenderer.lastScale;
        float lx = ((float) event.x() - PhoneRenderer.lastCx) / s;
        float ly = ((float) event.y() - PhoneRenderer.lastCy) / s;
        if (Phone.page == Phone.Page.RUNNER) {                     // tap or swipe, decided when the button is released
            pressX = lx; pressY = ly; pressed = true;
            return true;
        }
        if (Phone.page == Phone.Page.YOUTUBE) {                    // the home bar still works; everything else goes to the web page
            if (!PhoneRenderer.tapHits(lx, ly)) YouTubeApp.mouseClicked(event, doubleClick);
            return true;
        }
        PhoneRenderer.tap(lx, ly);
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        int dir = scrollY > 0 ? -1 : 1;           // wheel up = earlier in the list
        switch (Phone.page) {
            case YOUTUBE -> YouTubeApp.scrolled(x, y, scrollY);
            case MUSIC -> Phone.musicScroll = Math.max(0, Phone.musicScroll + dir);
            case THREAD -> Phone.threadScroll = Math.max(0, Phone.threadScroll - dir * 14);
            case CONTACTS, MESSAGES, CHESSPICK, PHOTOS -> Phone.scroll = Math.max(0, Phone.scroll + dir);
            default -> {}
        }
        return true;
    }

    @Override
    public void mouseMoved(double x, double y) {
        if (Phone.page == Phone.Page.YOUTUBE) YouTubeApp.mouseMoved(x, y);
        super.mouseMoved(x, y);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (Phone.page == Phone.Page.RUNNER && pressed) {
            pressed = false;
            float s = PhoneRenderer.lastScale;
            float lx = ((float) event.x() - PhoneRenderer.lastCx) / s, ly = ((float) event.y() - PhoneRenderer.lastCy) / s;
            float dx = lx - pressX, dy = ly - pressY;
            if (dx * dx + dy * dy > 36) RunnerGame.swipe(dx, dy);
            else if (RunnerGame.running() || !PhoneRenderer.tapHits(lx, ly)) RunnerGame.tap(lx, ly);
            return true;
        }
        if (Phone.page == Phone.Page.YOUTUBE) YouTubeApp.mouseReleased(event);
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (Phone.page == Phone.Page.YOUTUBE && YouTubeApp.open) { YouTubeApp.key(event, false); return true; }
        return super.keyReleased(event);
    }

    /** Drop a picture on the game window for a wallpaper, or an MP3 / OGG / WAV file for the Music app. */
    @Override
    public void onFilesDrop(List<Path> files) {
        int pics = 0, songs = 0;
        for (Path p : files) {
            String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (Media.isAudio(p)) { if (Media.importFile(p)) songs++; }
            else if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".bmp") || n.endsWith(".gif")) {
                if (Wallpaper.importFile(p)) pics++;
            }
        }
        if (pics > 0) { Phone.toast("Wallpaper set"); Sfx.play("unlock"); Phone.go(Phone.Page.SETTINGS); }
        else if (songs > 0) { Phone.toast(songs + (songs == 1 ? " song added" : " songs added")); Sfx.play("notify"); Phone.go(Phone.Page.MUSIC); }
        else { Phone.toast("Can't use that file"); Sfx.play("error", 1.2f, 0.4f); }
    }

    private static boolean searchPage() {
        return Phone.page == Phone.Page.CONTACTS || Phone.page == Phone.Page.MESSAGES || Phone.page == Phone.Page.CHESSPICK;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (Phone.page == Phone.Page.YOUTUBE && YouTubeApp.open) { YouTubeApp.chr(event); return true; }
        if (searchPage()) {
            int cp = event.codepoint();
            if (Phone.search.length() < 16 && (Character.isLetterOrDigit(cp) || cp == '_') && cp < 128) {
                Phone.search.appendCodePoint(cp);
                Sfx.play("key", 1f, 0.5f);
            }
            return true;
        }
        if (Phone.page == Phone.Page.THREAD && Messages.input.length() < 120) {
            int cp = event.codepoint();
            if (cp >= 32 && cp != 127) { Messages.input.appendCodePoint(cp); Sfx.play("key", 1f, 0.5f); }
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int k = event.key();
        if (Phone.page == Phone.Page.RUNNER && k != GLFW.GLFW_KEY_ESCAPE && RunnerGame.key(k)) return true;
        if (Phone.page == Phone.Page.THREAD) {          // typing a message: letters must not trigger shortcuts
            if (k == GLFW.GLFW_KEY_BACKSPACE) { int n = Messages.input.length(); if (n > 0) { Messages.input.setLength(n - 1); Sfx.play("key_delete", 1f, 0.5f); } return true; }
            if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) { Messages.send(); return true; }
            if (k == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(event);
            return true;
        }
        if (searchPage()) {                                // typing in the search bar: letters must not trigger shortcuts
            if (k == GLFW.GLFW_KEY_BACKSPACE) { int n = Phone.search.length(); if (n > 0) { Phone.search.setLength(n - 1); Sfx.play("key_delete", 1f, 0.5f); } return true; }
            if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) { AppPages.searchEnter(); return true; }
            if (k == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(event);
            return true;
        }
        if (Phone.page == Phone.Page.YOUTUBE && YouTubeApp.open) {      // typing in the web page; Esc leaves touch mode
            if (k == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(event);
            YouTubeApp.key(event, true);
            return true;
        }
        if (Phone.page == Phone.Page.PASSCODE) {          // passcode keypad: number keys and backspace
            if (k >= GLFW.GLFW_KEY_0 && k <= GLFW.GLFW_KEY_9) { Security.digit((char) ('0' + (k - GLFW.GLFW_KEY_0))); return true; }
            if (k >= GLFW.GLFW_KEY_KP_0 && k <= GLFW.GLFW_KEY_KP_9) { Security.digit((char) ('0' + (k - GLFW.GLFW_KEY_KP_0))); return true; }
            if (k == GLFW.GLFW_KEY_BACKSPACE) { Security.backspace(); return true; }
            if (k == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(event);
            return true;
        }
        if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_SPACE) {
            if (Phone.page == Phone.Page.LOCK) Security.tryUnlock();
            else if (Phone.page == Phone.Page.CAMERA) Phone.shutter();
            return true;
        }
        if (k == GLFW.GLFW_KEY_H) { if (Phone.unlocked || !Security.hasPasscode()) { Phone.go(Phone.Page.HOME); Sfx.play("close"); } return true; }
        if (k == GLFW.GLFW_KEY_L) { Phone.lock(); return true; }
        if (RealPhoneMod.ZOOM.matches(event)) { Phone.zoomHeld = !Phone.zoomHeld; return true; }
        if (RealPhoneMod.ACCEPT.matches(event)) { Phone.acceptNotification(); return true; }
        if (RealPhoneMod.DECLINE.matches(event)) { Phone.declineNotification(); return true; }
        if (RealPhoneMod.TOGGLE.matches(event)) { onClose(); Phone.toggle(); return true; }
        return super.keyPressed(event);   // Esc closes
    }

    @Override
    public void removed() { Phone.touchMode = false; Phone.zoomHeld = false; }
}
