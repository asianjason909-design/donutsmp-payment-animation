package com.donutpay.payanim;

import net.minecraft.client.Minecraft;

final class SceneManager {
    /** Only payments from $1M up to and including $1T get the overlay. */
    static final double MIN = 1.0e6;
    static final double MAX = 1.0e12;

    private SceneManager() {}

    static int tierFor(double amount) {
        if (amount < 10) return 0;
        return (int) Math.min(12, Math.floor(Math.log10(amount)));
    }

    static void play(double amount, String payer) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (amount < MIN || amount > MAX) return;
        HudOverlay.start(payer, amount, tierFor(amount));
    }

    static void tick(Minecraft mc) {
        HudOverlay.tick(mc);
    }
}
