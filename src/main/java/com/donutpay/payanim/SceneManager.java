package com.donutpay.payanim;

import net.minecraft.client.Minecraft;

final class SceneManager {
    /** Payments above this never play anything. */
    static final double MAX = 1.0e12;

    private SceneManager() {}

    /** Every payment comes through here. real = false for !testpay (doesn't count on the leaderboard). */
    static void onPayment(double amount, String payer, boolean real) {
        FaceCache.get(payer);
        if (real && amount > 0) Leaderboard.record(payer, amount);
        play(amount, payer, !real);
    }

    static void play(double amount, String payer, boolean test) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (!(amount > 0) || amount > MAX) return;
        if (GambleGames.wants(amount)) {
            GambleGames.start(payer, amount, test);
            return;
        }
        if (AnimConfig.master) playAnimation(amount, payer);
    }

    /** Normal animation for this amount (also used for the gamble win celebration). */
    static void playAnimation(double amount, String payer) {
        int idx = AnimConfig.pick(Math.min(amount, MAX));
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
