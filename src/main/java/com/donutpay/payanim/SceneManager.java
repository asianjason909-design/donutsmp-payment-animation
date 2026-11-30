package com.donutpay.payanim;

import net.minecraft.client.Minecraft;

final class SceneManager {
    /** Below this: ignored. */
    static final double MIN = 1.0e6;
    /** From MIN up to (not including) this: small top-right toast. At or above: full-screen show. */
    static final double BIG = 1.0e8;
    /** Above this: ignored. */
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
        if (amount < BIG) {
            HudOverlay.toast(payer, amount);
        } else {
            HudOverlay.start(payer, amount, tierFor(amount));
        }
    }

    static void tick(Minecraft mc) {
        HudOverlay.tick(mc);
    }
}
