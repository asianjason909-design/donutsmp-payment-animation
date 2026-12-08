package com.donutpay.payanim;

import net.minecraft.client.Minecraft;

final class SceneManager {
    /** Payments above this are always ignored. */
    static final double MAX = 1.0e12;

    private SceneManager() {}

    static void play(double amount, String payer) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (!(amount > 0) || amount > MAX) return;
        int idx = AnimConfig.pick(amount);
        if (idx < 0) return;
        if (AnimConfig.LEVEL[idx] < 0) {
            HudOverlay.toast(payer, amount);
        } else {
            HudOverlay.start(payer, amount, AnimConfig.LEVEL[idx]);
        }
    }

    static void tick(Minecraft mc) {
        HudOverlay.tick(mc);
    }
}
