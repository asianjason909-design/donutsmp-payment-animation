package com.donutpay.payanim;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

import java.util.HashMap;
import java.util.Map;

/** Custom (non-Minecraft) sounds shipped inside the mod: assets/payanim/sounds/NAME.ogg */
final class Sfx {
    private static final Map<String, SoundEvent> CACHE = new HashMap<>();

    private Sfx() {}

    static SoundEvent get(String name) {
        return CACHE.computeIfAbsent(name,
            n -> SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("payanim", n)));
    }
}
