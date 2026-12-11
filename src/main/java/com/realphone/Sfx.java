package com.realphone;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

import java.util.HashMap;
import java.util.Map;

/** All phone sound effects. Files live in assets/realphone/sounds, mapped in sounds.json. */
public final class Sfx {
    private static final Map<String, SoundEvent> CACHE = new HashMap<>();

    private Sfx() {}

    public static void play(String name) { play(name, 1.0f, 1.0f); }

    /** Plays a vanilla note block harp note (0..24, 12 = middle). */
    public static void note(int n) {
        if (!Phone.soundsOn) return;
        float pitch = (float) Math.pow(2.0, (n - 12) / 12.0);
        float vol = 0.9f * Media.volume;
        if (vol <= 0.001f) return;
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_HARP.value(), pitch, vol));
    }

    public static void play(String name, float pitch, float volume) {
        if (!Phone.soundsOn) return;
        SoundEvent ev = CACHE.computeIfAbsent(name,
                n -> SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("realphone", n)));
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(ev, pitch, volume));
    }
}
