package com.donutpay.payanim;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

final class SceneManager {
    /** Only payments from > $0 up to and including $1T get an animation. */
    static final double MAX = 1.0e12;
static final double MIN = 1.0e6;
    private record Active(Ctx ctx, Tiers.Tier tier) {}

    private static final List<Active> ACTIVE = new ArrayList<>();

    private SceneManager() {}

    static int tierFor(double amount) {
        if (amount < 10) return 0;
        return (int) Math.min(12, Math.floor(Math.log10(amount)));
    }

    static void play(double amount, String payer) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
if (amount < MIN || amount > MAX) return;
        int tier = tierFor(amount);
        double progress;
        if (tier == 0) progress = Math.min(1.0, amount / 10.0);
        else if (tier == 12) progress = 0;
        else progress = Math.min(1.0, Math.log10(amount) - tier);

        Tiers.Tier t = Tiers.ALL[tier];
        mc.player.sendSystemMessage(
            Component.literal("$ PAYMENT! " + payer + " paid you " + PayParser.format(amount) + "  [" + t.name() + "]")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));

        if (ACTIVE.size() >= 10) ACTIVE.remove(0);
        ACTIVE.add(new Active(new Ctx(mc, mc.level, tier, amount, progress), t));
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            ACTIVE.clear();
            return;
        }
        Iterator<Active> it = ACTIVE.iterator();
        while (it.hasNext()) {
            Active a = it.next();
            Ctx c = a.ctx();
            if (c.age >= a.tier().duration()) {
                it.remove();
                continue;
            }
            c.level = mc.level;
            c.x = mc.player.getX();
            c.y = mc.player.getY();
            c.z = mc.player.getZ();
            c.yaw = mc.player.getYRot();
            try {
                a.tier().scene().accept(c);
            } catch (Throwable e) {
                PayParser.LOGGER.error("[PayAnim] Scene '{}' crashed, removing it", a.tier().name(), e);
                it.remove();
                continue;
            }
            c.age++;
        }
    }
}
