package com.donutpay.payanim;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * Sound lookup.
 *  get("coin")                         -> custom sound shipped in the mod: assets/payanim/sounds/coin.ogg
 *  vanilla("block.anvil.land")         -> any normal Minecraft sound by its id (silently nothing if the id doesn't exist)
 */
final class Sfx {
    private static final Map<String, SoundEvent> CUSTOM = new HashMap<>();
    private static final Map<String, SoundEvent> VANILLA = new HashMap<>();

    private Sfx() {}

    static SoundEvent get(String name) {
        return CUSTOM.computeIfAbsent(name,
            n -> SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("payanim", n)));
    }

    static SoundEvent vanilla(String id) {
        return VANILLA.computeIfAbsent(id,
            n -> SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("minecraft", n)));
    }
}
