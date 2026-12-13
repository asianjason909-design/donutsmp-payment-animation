package com.donutpay.payanim;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;

/**
 * Menu sounds: an open whoosh, a close whoosh, and calm looping music that fades in while the
 * PayAnim menu (or the gamble play screen) is open and fades out when you leave it.
 */
final class MenuAudio {
    /** Loudest the music gets (0-1, also follows your Master volume). */
    static final float MUSIC_VOLUME = 0.45f;

    private static Music current;

    private MenuAudio() {}

    static boolean menuOpen() {
        Screen s = Minecraft.getInstance().gui.screen();
        return s instanceof PayAnimMenu || s instanceof GamblePlayScreen;
    }

    /** Call when a menu screen opens: starts the music (or brings it back if it was fading out). */
    static void enter() {
        try {
            if (current == null || current.isStopped()) {
                current = new Music();
                Minecraft.getInstance().getSoundManager().play(current);
            }
        } catch (Throwable e) {
            PayParser.LOGGER.warn("[PayAnim] Could not start the menu music", e);
        }
    }

    static void openSound() {
        HudOverlay.uiSound("menu_open", 1f, 0.8f);
    }

    static void closeSound() {
        HudOverlay.uiSound("menu_close", 1f, 0.8f);
    }

    /** The music track. Its volume glides toward 1 while a menu is open and toward 0 after; at 0 it stops. */
    static final class Music extends AbstractTickableSoundInstance {
        private float level = 0.02f;
        private int grace = 10; // the screen is set right after init(), give it a moment

        Music() {
            super(Sfx.get("menu_music"), SoundSource.MASTER, SoundInstance.createUnseededRandom());
            this.looping = true;
            this.delay = 0;
            this.relative = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.x = 0;
            this.y = 0;
            this.z = 0;
            this.volume = level * MUSIC_VOLUME;
        }

        @Override
        public void tick() {
            boolean open = menuOpen() || grace > 0;
            if (grace > 0) grace--;
            if (open) level = Math.min(1f, level + 1f / 30f);   // ~1.5 s fade in
            else level = Math.max(0f, level - 1f / 24f);        // ~1.2 s fade out
            float eased = level * level * (3 - 2 * level);
            this.volume = Math.max(0.001f, eased * MUSIC_VOLUME);
            if (!open && level <= 0f) {
                this.stop();
                if (current == this) current = null;
            }
        }

        /** Lets the track start while still nearly silent. */
        public boolean canStartSilent() {
            return true;
        }
    }
}
