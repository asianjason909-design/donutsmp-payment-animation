package com.donutpay.payanim;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.joml.Matrix3x2fStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Screen-only effects (nobody else sees them):
 *  - $1M to $99.99M  : small toast in the top-right (name + amount)
 *  - $100M   : prize wheel      - $1B   : coin storm      - $10B : slot machine
 *  - $100B   : rocket + fireworks                           - $1T  : galaxy + lightning
 */
final class HudOverlay {
    static final int FIRST_TIER = 8; // tier 8 = $100M (first full overlay)
    /** $500M up to (not including) $1B plays the special vault heist show. */
    static final double VAULT_MIN = 5.0e8;
    static final double VAULT_MAX = 1.0e9;

    private static final String STAR = "\u2605";
    private static final String[] HEAD = {
        "MASSIVE PAYMENT", "OUT OF THIS WORLD", "LEGENDARY PAYMENT", "MYTHIC PAYMENT", "ULTIMATE PAYMENT", "THE VAULT IS OPEN"
    };
    private static final int[] COLOR = {0xB066FF, 0x55FFAA, 0xFF66CC, 0xFF7A1A, 0xFFFFFF, 0xFFC83C};
    private static final long[] DURATION = {5000, 7500, 7000, 7000, 10000, 9000};
    private static final long TOAST_MS = 4500;

    private record Cue(long at, SoundEvent sound, float pitch, float vol) {}
    private record Pending(long at, SoundEvent sound, float pitch, float vol) {}

    private static final class Show {
        final String player;
        final double amount;
        final int level;
        final long seed;
        final Cue[] cues;
        long start;
        int nextCue;

        Show(String player, double amount, int level) {
            this.player = player;
            this.amount = amount;
            this.level = level;
            this.seed = Double.doubleToLongBits(amount) * 0x9E3779B97F4A7C15L + 99L;
            this.cues = cues(level);
        }
    }

    private static final class Toast {
        final String name;
        final double amount;
        final long start;

        Toast(String name, double amount) {
            this.name = name;
            this.amount = amount;
            this.start = System.currentTimeMillis();
        }
    }

    private static final Deque<Show> QUEUE = new ArrayDeque<>();
    private static final List<Toast> TOASTS = new ArrayList<>();
    private static final List<Pending> PENDING = new ArrayList<>();
    private static Show active;

    private HudOverlay() {}

    static void register() {
        HudElementRegistry.attachElementBefore(
            VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath("payanim", "overlay"),
            (graphics, tickCounter) -> render(graphics));
    }

    /** Full-screen show. tier = floor(log10(amount)); 8 = $100M ... 12 = $1T */
    static void start(String player, double amount, int tier) {
        int level = (amount >= VAULT_MIN && amount < VAULT_MAX) ? 5 : Math.max(0, Math.min(4, tier - FIRST_TIER));
        if (QUEUE.size() >= 8) return;
        QUEUE.add(new Show(player, amount, level));
    }

    /** Small top-right notification. */
    static void toast(String name, double amount) {
        if (TOASTS.size() >= 6) TOASTS.remove(0);
        TOASTS.add(new Toast(name, amount));
        // layered sounds: custom + Minecraft, more layers for bigger payments
        later(0, Sfx.get("coin"), 1f, 1f);
        later(0, Sfx.vanilla("entity.experience_orb.pickup"), 1.6f, 0.5f);
        later(120, Sfx.vanilla("block.note_block.bell"), 1.5f, 0.5f);
        if (amount >= 5e6) later(200, Sfx.get("sparkle"), 1.2f, 0.5f);
        if (amount >= 1e7) {
            later(220, Sfx.get("cash"), 1f, 0.7f);
            later(260, Sfx.vanilla("block.amethyst_block.chime"), 1.3f, 0.6f);
        }
        if (amount >= 3e7) {
            later(400, Sfx.get("magic_chime"), 1f, 0.6f);
            later(450, Sfx.vanilla("entity.player.levelup"), 1.2f, 0.5f);
        }
        if (amount >= 7e7) {
            later(500, Sfx.get("coin_cascade"), 1f, 0.7f);
            later(600, Sfx.vanilla("ui.toast.challenge_complete"), 1f, 0.6f);
        }
    }

    private static void later(long delayMs, SoundEvent ev, float pitch, float vol) {
        PENDING.add(new Pending(System.currentTimeMillis() + delayMs, ev, pitch, vol));
    }

    private static void playNow(Minecraft mc, SoundEvent ev, float pitch, float vol) {
        mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(),
            ev, SoundSource.PLAYERS, vol, pitch, false);
    }

    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            QUEUE.clear();
            TOASTS.clear();
            PENDING.clear();
            active = null;
            return;
        }
        long now = System.currentTimeMillis();
        TOASTS.removeIf(t -> now - t.start >= TOAST_MS);
        for (Iterator<Pending> it = PENDING.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            if (p.at() <= now) {
                playNow(mc, p.sound(), p.pitch(), p.vol());
                it.remove();
            }
        }
        if (active != null && now - active.start >= DURATION[active.level]) active = null;
        if (active == null && !QUEUE.isEmpty()) {
            active = QUEUE.poll();
            active.start = now;
        }
        if (active != null) {
            long t = now - active.start;
            while (active.nextCue < active.cues.length && active.cues[active.nextCue].at() <= t) {
                Cue c = active.cues[active.nextCue++];
                playNow(mc, c.sound(), c.pitch(), c.vol());
            }
        }
    }

    /** custom sound from assets/payanim/sounds */
    private static void cs(List<Cue> l, long at, String name, float pitch, float vol) {
        l.add(new Cue(Math.max(0, at), Sfx.get(name), pitch, vol));
    }

    /** normal Minecraft sound by id */
    private static void vn(List<Cue> l, long at, String id, float pitch, float vol) {
        l.add(new Cue(Math.max(0, at), Sfx.vanilla(id), pitch, vol));
    }

    private static Cue[] cues(int level) {
        List<Cue> l = new ArrayList<>();
        switch (level) {
            case 0 -> { // $100M prize wheel
                cs(l, 0, "whoosh", 0.9f, 0.8f);
                vn(l, 0, "block.beacon.activate", 1.2f, 0.6f);
                cs(l, 100, "drum_roll", 1f, 0.7f);
                cs(l, 150, "horn", 0.9f, 0.6f);
                vn(l, 300, "entity.firework_rocket.launch", 1f, 0.7f);
                cs(l, 600, "sparkle_up", 1f, 0.7f);
                vn(l, 700, "ui.toast.in", 1f, 0.6f);
                long[] ticks = {900, 1000, 1100, 1230, 1380, 1560, 1780, 2050, 2400, 2850, 3400};
                for (int i = 0; i < ticks.length; i++) {
                    cs(l, ticks[i], "tick", 1.0f - i * 0.03f, 0.9f);
                    vn(l, ticks[i], "block.note_block.hat", 1.4f, 0.35f);
                    if (i % 2 == 0) vn(l, ticks[i], "block.note_block.bit", 0.8f + i * 0.07f, 0.3f);
                }
                cs(l, 3500, "cymbal", 1f, 0.7f);
                cs(l, 3500, "kick", 1f, 0.9f);
                vn(l, 3500, "entity.player.levelup", 1f, 0.8f);
                cs(l, 3600, "tada", 1f, 0.8f);
                vn(l, 3600, "entity.firework_rocket.twinkle", 1f, 0.8f);
                cs(l, 3700, "cheer_short", 1f, 0.7f);
                vn(l, 3700, "entity.villager.celebrate", 1f, 0.8f);
                cs(l, 3800, "coin_cascade", 1f, 0.8f);
                vn(l, 3800, "entity.firework_rocket.twinkle", 1.2f, 0.8f);
                vn(l, 4000, "entity.firework_rocket.twinkle", 1.4f, 0.8f);
                cs(l, 4200, "cash", 1f, 0.7f);
            }
            case 1 -> { // $1B rocket with the payer on board
                cs(l, 0, "horn", 1f, 0.6f);
                cs(l, 250, "rocket_ignite", 1f, 0.9f);
                cs(l, 300, "rocket", 1f, 0.8f);
                cs(l, 400, "whoosh_long", 0.9f, 0.6f);
                vn(l, 300, "entity.firework_rocket.launch", 0.8f, 0.8f);
                vn(l, 500, "entity.firework_rocket.launch", 0.9f, 0.7f);
                vn(l, 700, "entity.firework_rocket.launch", 1.0f, 0.6f);
                vn(l, 300, "entity.generic.explode", 0.5f, 0.5f);
                cs(l, 2500, "engine_loop", 1f, 0.5f);
                cs(l, 2700, "arp_up", 1f, 0.7f);
                cs(l, 3200, "star_twinkle", 1f, 0.7f);
                for (int k = 0; k < 6; k++) {
                    long b = 1500 + k * 900L;
                    cs(l, b - 420, "firework_whistle", 0.9f + 0.05f * k, 0.6f);
                    cs(l, b, "firework_boom", 1f, 0.9f);
                    vn(l, b, (k % 2 == 0) ? "entity.firework_rocket.large_blast" : "entity.firework_rocket.blast", 1f, 0.8f);
                    cs(l, b + 120, "crackle_long", 1f, 0.5f);
                    vn(l, b + 150, "entity.firework_rocket.twinkle", 1.1f, 0.6f);
                }
                cs(l, 4000, "magic_chime", 1f, 0.7f);
                cs(l, 4500, "engine_loop", 1f, 0.4f);
                cs(l, 5200, "chime_up", 1f, 0.7f);
                vn(l, 5200, "entity.player.levelup", 1f, 0.8f);
                cs(l, 5800, "cheer_short", 1f, 0.7f);
                cs(l, 6000, "tada", 1f, 0.7f);
                vn(l, 6000, "entity.villager.celebrate", 1f, 0.7f);
            }
            case 2 -> { // $10B slot machine
                cs(l, 0, "power_up", 1f, 0.8f);
                vn(l, 0, "block.note_block.pling", 0.8f, 0.7f);
                vn(l, 100, "block.note_block.pling", 1.0f, 0.7f);
                vn(l, 200, "block.note_block.pling", 1.26f, 0.7f);
                vn(l, 300, "block.note_block.pling", 1.5f, 0.7f);
                cs(l, 300, "slot_spin", 1f, 0.8f);
                cs(l, 1500, "slot_spin", 1f, 0.8f);
                for (int i = 0; i < 22; i++) {
                    vn(l, 320 + i * 120L, (i % 2 == 0) ? "block.note_block.bit" : "block.note_block.hat",
                        1.0f + 0.5f * (float) Math.sin(i * 0.6), 0.25f);
                }
                long[] locks = {1800, 2500, 3200};
                float[] pit = {1f, 1.15f, 1.3f};
                float[] bell = {1.0f, 1.26f, 1.5f};
                for (int i = 0; i < 3; i++) {
                    cs(l, locks[i], "slot_stop", pit[i], 0.9f);
                    vn(l, locks[i], "block.chest.close", 1f, 0.6f);
                    vn(l, locks[i], "block.note_block.bell", bell[i], 0.8f);
                }
                cs(l, 3900, "jackpot", 1f, 0.9f);
                cs(l, 3900, "cymbal", 1f, 0.7f);
                cs(l, 3900, "horn", 1f, 0.6f);
                cs(l, 3900, "kick", 1f, 0.9f);
                vn(l, 3900, "entity.player.levelup", 1f, 0.9f);
                vn(l, 3900, "ui.toast.challenge_complete", 1f, 0.8f);
                vn(l, 3900, "entity.firework_rocket.large_blast", 1f, 0.8f);
                vn(l, 4100, "entity.firework_rocket.large_blast", 1.1f, 0.8f);
                vn(l, 4300, "entity.firework_rocket.large_blast", 0.9f, 0.8f);
                cs(l, 4200, "coin_cascade", 1f, 0.9f);
                for (int i = 0; i < 6; i++) cs(l, 4300 + i * 150L, "coin", 0.9f + i * 0.1f, 0.8f);
                cs(l, 4400, "cheer_short", 1f, 0.7f);
                vn(l, 4400, "entity.villager.celebrate", 1f, 0.8f);
                for (int i = 0; i < 6; i++) cs(l, 4300 + i * 400L, "slot_bell", 1f, 0.5f);
                cs(l, 5500, "magic_chime", 1f, 0.6f);
                cs(l, 6200, "tada", 1f, 0.7f);
            }
            case 3 -> { // $100B coin storm
                cs(l, 0, "cash", 1f, 0.8f);
                cs(l, 0, "boom", 1.2f, 0.4f);
                vn(l, 0, "block.anvil.land", 0.6f, 0.6f);
                cs(l, 100, "whoosh", 0.9f, 0.7f);
                cs(l, 0, "coin_cascade", 1f, 0.9f);
                cs(l, 2000, "coin_cascade", 1.1f, 0.9f);
                cs(l, 4000, "coin_cascade", 0.9f, 0.9f);
                cs(l, 600, "money_counter", 1f, 0.7f);
                float[] pit = {1f, 1.25f, 0.9f, 1.5f, 1.1f, 1.35f, 0.95f, 1.6f, 1.2f, 1.45f, 1.05f, 1.3f};
                for (int i = 0; i < pit.length; i++) {
                    cs(l, 300 + i * 260L, "coin", pit[i], 0.8f);
                    vn(l, 360 + i * 260L, "entity.experience_orb.pickup", pit[i], 0.5f);
                }
                cs(l, 1200, "crowd", 1f, 0.8f);
                for (int k = 0; k < 5; k++) { // every time the big coin flips edge-on
                    long ft = 660 + k * 1319L;
                    cs(l, ft, "swoosh_short", 1f, 0.6f);
                    vn(l, ft, "block.note_block.chime", 1.2f, 0.6f);
                    vn(l, ft, "block.amethyst_block.chime", 1.3f, 0.6f);
                }
                for (int k = 1; k <= 6; k++) vn(l, k * 1000L, "entity.experience_orb.pickup", 0.8f + 0.15f * k, 0.5f);
                cs(l, 3500, "chime_up", 1f, 0.7f);
                vn(l, 3500, "ui.toast.challenge_complete", 1f, 0.8f);
                cs(l, 4500, "sparkle_up", 1f, 0.7f);
                cs(l, 5000, "cheer_short", 1f, 0.7f);
                cs(l, 5500, "tada", 1f, 0.8f);
                vn(l, 5500, "entity.villager.yes", 1f, 0.8f);
            }
            case 5 -> { // $500M-$999M vault heist
                // alarm + lasers (0 - 1.5 s)
                cs(l, 0, "stinger", 1f, 0.9f);
                cs(l, 0, "siren", 1f, 0.8f);
                cs(l, 0, "laser_hum", 1f, 0.5f);
                vn(l, 0, "entity.warden.sonic_boom", 1.2f, 0.5f);
                for (int i = 0; i < 6; i++) {
                    cs(l, i * 400L, "alarm_beep", (i % 2 == 0) ? 1f : 1.3f, 0.6f);
                    vn(l, i * 500L, "block.bell.use", 1.5f, 0.6f);
                }
                cs(l, 700, "zap", 1f, 0.6f);
                cs(l, 1000, "zap", 1.2f, 0.6f);
                cs(l, 1300, "zap", 0.9f, 0.6f);
                cs(l, 400, "riser", 1f, 0.6f);
                // lasers disabled
                cs(l, 1500, "zap", 0.8f, 0.8f);
                vn(l, 1500, "block.beacon.deactivate", 0.8f, 0.7f);
                // dial spinning + bolts retracting (1.5 - 3.4 s)
                cs(l, 1500, "gears", 1f, 0.8f);
                for (int i = 0; i < 19; i++) cs(l, 1500 + i * 100L, "tick", 0.9f + i * 0.04f, 0.5f);
                for (int i = 0; i < 8; i++) {
                    long b = 1800 + i * 200L;
                    cs(l, b, "vault_clunk", 0.9f + 0.03f * i, 0.9f);
                    vn(l, b, "block.piston.contract", 1.3f, 0.4f);
                    if (i % 2 == 0) vn(l, b, "block.chest.close", 0.7f, 0.6f);
                }
                // door opens (3.6 - 4.6 s)
                cs(l, 3500, "steam_hiss", 1f, 0.8f);
                vn(l, 3500, "block.fire.extinguish", 0.8f, 0.5f);
                cs(l, 3600, "door_creak", 1f, 0.8f);
                vn(l, 3600, "block.iron_door.open", 0.6f, 0.8f);
                vn(l, 3600, "block.chest.open", 0.7f, 0.8f);
                cs(l, 3700, "boom", 1f, 0.7f);
                cs(l, 3700, "cymbal", 1f, 0.7f);
                cs(l, 3700, "kick", 1f, 1f);
                vn(l, 3700, "entity.player.levelup", 0.9f, 0.9f);
                vn(l, 3700, "ui.toast.challenge_complete", 0.9f, 0.9f);
                vn(l, 3700, "entity.firework_rocket.large_blast", 0.9f, 0.9f);
                cs(l, 3800, "tada", 1f, 0.8f);
                cs(l, 4500, "vault_thud", 1f, 0.9f);
                vn(l, 4500, "block.anvil.land", 0.5f, 0.6f);
                // cash cannon
                for (int i = 0; i < 4; i++) cs(l, 3800 + i * 300L, "cash_blast", 1f - i * 0.05f, 0.8f);
                cs(l, 3900, "coin_cascade", 1f, 0.8f);
                cs(l, 5500, "coin_cascade", 1.1f, 0.8f);
                cs(l, 4000, "money_counter", 1f, 0.7f);
                for (int i = 0; i < 11; i++) vn(l, 3900 + i * 150L, "entity.experience_orb.pickup", 0.8f + (i % 5) * 0.2f, 0.4f);
                // gold bars stacking: clink gets higher as the pyramid grows
                for (int i = 0; i < 21; i++) {
                    long b = 4000 + i * 120L;
                    float pit = Math.min(2.0f, 0.8f + 0.06f * i);
                    cs(l, b + 100, "gold_clink", pit, 0.6f);
                    if (i % 3 == 0) vn(l, b + 100, "block.note_block.chime", pit, 0.5f);
                }
                // crown jewel + finale
                cs(l, 6600, "magic_chime", 1f, 0.8f);
                cs(l, 6600, "sparkle_up", 1f, 0.7f);
                vn(l, 6600, "entity.player.levelup", 1.1f, 0.8f);
                vn(l, 6600, "entity.firework_rocket.twinkle", 1.0f, 0.8f);
                vn(l, 6800, "entity.firework_rocket.twinkle", 1.2f, 0.8f);
                vn(l, 7000, "entity.firework_rocket.twinkle", 1.4f, 0.8f);
                cs(l, 6800, "cheer_short", 1f, 0.7f);
                cs(l, 7000, "crowd", 1f, 0.8f);
                cs(l, 7000, "airhorn_double", 1f, 0.7f);
                vn(l, 7000, "entity.villager.celebrate", 1f, 0.8f);
                cs(l, 7200, "jackpot", 1f, 0.9f);
                vn(l, 7200, "entity.firework_rocket.large_blast", 1f, 0.8f);
                vn(l, 7500, "entity.firework_rocket.large_blast", 1.1f, 0.8f);
                vn(l, 7800, "entity.firework_rocket.large_blast", 0.9f, 0.8f);
                cs(l, 7400, "gong", 1f, 0.6f);
                cs(l, 8000, "slot_bell", 1f, 0.6f);
            }
            default -> { // $1T galaxy
                cs(l, 0, "boom", 1f, 1f);
                cs(l, 0, "impact_hit", 1f, 0.9f);
                cs(l, 0, "cymbal", 1f, 0.6f);
                vn(l, 0, "entity.wither.spawn", 0.8f, 0.8f);
                vn(l, 0, "entity.generic.explode", 0.6f, 0.8f);
                cs(l, 100, "riser", 1f, 0.9f);
                cs(l, 200, "choir", 1f, 0.8f);
                vn(l, 300, "block.beacon.activate", 0.6f, 0.7f);
                vn(l, 400, "entity.ender_dragon.growl", 1f, 0.8f);
                for (int k = 0; k < 5; k++) cs(l, k * 1800L, "whoosh_long", 1f, 0.4f);
                long[] bolts = {1700, 3400, 5100, 6800, 8500};
                for (int i = 0; i < bolts.length; i++) {
                    long b = bolts[i];
                    if (i > 0) cs(l, b - 1700, "reverse_cymbal", 1f, 0.5f);
                    cs(l, b - 30, "zap", 1f, 0.8f);
                    cs(l, b, "boom", 0.9f + 0.1f * (i % 3), 0.9f);
                    vn(l, b, "entity.lightning_bolt.thunder", 1f, 1f);
                    vn(l, b + 20, "entity.lightning_bolt.impact", 1f, 0.8f);
                    cs(l, b + 150, "laser", 1f, 0.4f);
                }
                cs(l, 2000, "arp_up", 1f, 0.7f);
                cs(l, 4500, "arp_up", 1.1f, 0.7f);
                cs(l, 7000, "arp_up", 1.2f, 0.7f);
                cs(l, 2500, "sparkle_up", 1f, 0.7f);
                cs(l, 4200, "sparkle_up", 1.1f, 0.7f);
                cs(l, 5900, "sparkle_up", 1.2f, 0.7f);
                cs(l, 3400, "bell_toll", 1f, 0.8f);
                cs(l, 3400, "wobble", 1f, 0.7f);
                cs(l, 3400, "horn", 1f, 0.6f);
                cs(l, 5100, "dj_scratch", 1f, 0.6f);
                cs(l, 6800, "gong", 1f, 0.8f);
                cs(l, 8500, "airhorn_double", 1f, 0.8f);
                // finale
                cs(l, 8800, "tada", 1f, 0.9f);
                cs(l, 8800, "jackpot", 1f, 0.9f);
                cs(l, 8800, "crowd", 1f, 0.9f);
                cs(l, 8800, "cymbal", 1f, 0.7f);
                cs(l, 8800, "kick", 1f, 1f);
                cs(l, 8900, "cheer_short", 1f, 0.8f);
                cs(l, 9000, "coin_cascade", 1f, 0.9f);
                vn(l, 8800, "entity.ender_dragon.death", 1f, 0.9f);
                vn(l, 8800, "item.totem.use", 1f, 0.8f);
                vn(l, 8800, "entity.player.levelup", 1f, 0.9f);
                for (int i = 0; i < 4; i++) vn(l, 8800 + i * 200L, "entity.firework_rocket.large_blast", 0.9f + 0.1f * i, 0.9f);
            }
        }
        l.sort(Comparator.comparingLong(Cue::at));
        return l.toArray(new Cue[0]);
    }

    // ================================================================ render

    private static void render(GuiGraphicsExtractor g) {
        if (active != null) renderShow(g, active);
        renderToasts(g);
    }

    private static void renderShow(GuiGraphicsExtractor g, Show s) {
        Minecraft mc = Minecraft.getInstance();
        long dur = DURATION[s.level];
        double t = System.currentTimeMillis() - s.start;
        if (t < 0 || t >= dur) return;

        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        Font font = mc.font;
        int lv = s.level;
        double fade = Math.max(0.0, Math.min(1.0, Math.min(t / 350.0, (dur - t) / 600.0)));
        int accent = lv == 4 ? hsv((float) ((t / 1500.0) % 1.0), 0.55f, 1f) : COLOR[lv];

        g.fill(0, 0, w, h, argb(0x0B0616, (lv == 3 ? 0.50 : 0.60) * fade));

        switch (lv) {
            case 0 -> sceneWheel(g, font, w, h, t, fade, accent, s);
            case 1 -> sceneRocket(g, font, w, h, t, fade, s);
            case 2 -> sceneSlots(g, font, w, h, t, fade, accent, s);
            case 3 -> sceneCoins(g, font, w, h, t, fade, s);
            case 5 -> sceneVault(g, font, w, h, t, fade, s);
            default -> sceneGalaxy(g, font, w, h, t, fade, accent, s);
        }

        // small shake at the start of the two biggest levels
        double shakeX = 0, shakeY = 0;
        if (lv >= 3 && lv != 5 && t < 1200) {
            double k = (1 - t / 1200.0) * (lv - 1);
            shakeX = Math.sin(t / 37.0) * k;
            shakeY = Math.cos(t / 41.0) * k;
        }

        // header
        double popHead = easeOutBack(clamp01((t - 100) / 450.0));
        if (fade * popHead > 0.05) {
            centered(g, font, STAR + " " + HEAD[lv] + " " + STAR, w / 2.0 + shakeX, h * 0.14 + shakeY,
                (float) (2.4 * popHead), argb(accent, fade));
        }

        // big amount
        String amountText = PayParser.format(s.amount);
        double popAmt = easeOutBack(clamp01((t - 250) / 500.0));
        float amtScale = (float) (Math.min(7.0, (w * 0.5) / Math.max(1, font.width(amountText))) * popAmt);
        int amtColor = (lv >= 3 && lv != 5) ? hsv((float) ((t / 900.0) % 1.0), 0.5f, 1f) : 0xFFD700;
        if (fade * popAmt > 0.05) {
            centered(g, font, amountText, w / 2.0 + shakeX, h * 0.27 + shakeY, amtScale, argb(amtColor, fade));
        }

        // who paid
        double popFrom = easeOutBack(clamp01((t - 600) / 450.0));
        String from = "from " + s.player;
        float fromScale = (float) (Math.min(3.2, (w * 0.4) / Math.max(1, font.width(from))) * popFrom);
        if (fade * popFrom > 0.05) {
            centered(g, font, from, w / 2.0 + shakeX, h * 0.47 + shakeY, fromScale, argb(0xFFFFFF, fade));
        }
    }

    // ------------------------------------------------ level 0: $100M prize wheel (face in the middle)
    private static void sceneWheel(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, int accent, Show s) {
        marquee(g, w, h, t, fade, accent);
        double radius = Math.min(h * 0.24, w * 0.13);
        wheel(g, font, s.player, w * 0.17, h * 0.64, radius, t, fade, 1.0);
        confetti(g, w, h, t, fade, s.seed, 45);
        if (fade > 0.05 && t > 900) {
            String[] words = {"WHEEL", "OF", "MONEY!"};
            for (int i = 0; i < words.length; i++) {
                centered(g, font, words[i], w * 0.84, h * (0.52 + i * 0.11), 2.4f,
                    argb(i % 2 == 0 ? accent : 0xFFFFFF, fade));
            }
        }
    }

    // ------------------------------------------------ level 1: $1B "to the moon" - the payer rides the rocket
    private static void sceneRocket(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        // fireworks bursting around the rocket
        for (int k = 0; k < 6; k++) {
            double bt = t - (1500 + k * 900.0);
            if (bt < 0 || bt >= 1100) continue;
            Random r = new Random(s.seed + k * 31L);
            double bx = w * (0.10 + 0.80 * r.nextDouble());
            double by = h * (0.62 + 0.20 * r.nextDouble());
            int col = hsv(r.nextFloat(), 0.7f, 1f);
            double p = bt / 1100.0;
            double al = (1 - p) * fade;
            for (int ring = 0; ring < 2; ring++) {
                double rad = (ring == 0 ? 1.0 : 0.6) * (10 + 75 * p);
                int n = ring == 0 ? 32 : 20;
                for (int i = 0; i < n; i++) {
                    double a = i * Math.PI * 2 / n + ring * 0.3;
                    int x = (int) (bx + Math.cos(a) * rad);
                    int y = (int) (by + Math.sin(a) * rad);
                    g.fill(x, y, x + 4, y + 4, argb(ring == 0 ? col : 0xFFFFFF, al));
                }
            }
        }

        // the big rocket lifts off from below the screen and hovers
        int u = Math.max(3, h / 90);
        double ground = h + 14 * u;
        double apex = h * 0.72;
        double p = clamp01((t - 300) / 2400.0);
        double ease = 1 - Math.pow(1 - p, 3);
        double cy = ground - (ground - apex) * ease;
        double cx = w / 2.0;
        if (p < 1.0) cx += Math.sin(t / 20.0) * u * 0.4 * (1 - p);
        else cy += Math.sin(t / 260.0) * u * 0.4;
        drawRocket(g, font, s.player, (int) cx, (int) cy, u, t, fade);

        if (fade > 0.05 && t > 900) {
            float sc = (float) (2.6 + Math.sin(t / 130.0) * 0.2);
            centered(g, font, "TO THE", w * 0.20, h * 0.66, sc, argb(0xFF7A1A, fade));
            centered(g, font, "MOON!", w * 0.20, h * 0.78, sc, argb(0xFFFFFF, fade));
            centered(g, font, "TO THE", w * 0.80, h * 0.66, sc, argb(0xFF7A1A, fade));
            centered(g, font, "MOON!", w * 0.80, h * 0.78, sc, argb(0xFFFFFF, fade));
        }
    }

    private static void drawRocket(GuiGraphicsExtractor g, Font font, String player, int x, int y, int u, double t, double fade) {
        double flame = (6 + Math.sin(t / 45.0) * 1.5 + Math.sin(t / 23.0)) * u;
        // smoke trail
        for (int j = 0; j < 14; j++) {
            double yy = y + 11 * u + flame + j * 1.4 * u;
            double xx = x + Math.sin(j * 1.3 + t / 200.0) * u * (0.5 + j * 0.15);
            int sz = (int) (u * (1.2 + j * 0.25));
            g.fill((int) xx - sz / 2, (int) yy, (int) xx + sz / 2, (int) yy + sz,
                argb(0xC8C8D0, fade * (1 - j / 14.0) * 0.5));
        }
        // flame
        g.fill(x - 2 * u, y + 11 * u, x + 2 * u, y + 11 * u + (int) flame, argb(0xFF8A1A, fade));
        g.fill(x - u, y + 11 * u, x + u, y + 11 * u + (int) (flame * 0.6), argb(0xFFE060, fade));
        // fins + nozzle
        g.fill(x - 8 * u, y + 3 * u, x - 5 * u, y + 11 * u, argb(0xE53935, fade));
        g.fill(x + 5 * u, y + 3 * u, x + 8 * u, y + 11 * u, argb(0xE53935, fade));
        g.fill(x - 3 * u, y + 9 * u, x + 3 * u, y + 11 * u, argb(0x666670, fade));
        // body + shading + red band
        g.fill(x - 5 * u, y - 9 * u, x + 5 * u, y + 9 * u, argb(0xF2F2F2, fade));
        g.fill(x + 2 * u, y - 9 * u, x + 5 * u, y + 9 * u, argb(0xD0D0D8, fade));
        g.fill(x - 5 * u, y + 5 * u, x + 5 * u, y + 7 * u, argb(0xE53935, fade));
        // nose cone
        for (int r = 0; r < 7; r++) {
            int half = (int) (5 * u * (1 - r / 7.0));
            g.fill(x - half, y - 9 * u - (r + 1) * u, x + half, y - 9 * u - r * u, argb(0xE53935, fade));
        }
        // porthole with the payer's face inside
        int fr = Math.max(1, u / 2);
        g.fill(x - 4 * u - fr, y - 7 * u - fr, x + 4 * u + fr, y + u + fr, argb(0x555560, fade));
        g.fill(x - 4 * u, y - 7 * u, x + 4 * u, y + u, argb(0x14233B, fade));
        face(g, font, player, x - 3 * u, y - 6 * u, 6 * u, fade, 0x0B0616);
    }

    // ------------------------------------------------ level 2: $10B slot machine - the reels land on the payer's face
    private static void sceneSlots(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, int accent, Show s) {
        marquee(g, w, h, t, fade, accent);
        int reelW = (int) Math.min(w * 0.10, 64);
        int reelH = (int) (reelW * 1.25);
        int gap = Math.max(4, reelW / 6);
        int total = reelW * 3 + gap * 2;
        int x0 = w / 2 - total / 2;
        int y0 = (int) (h * 0.70) - reelH / 2;
        String[] sym = {"7", "$", STAR, "M", "FACE"};
        for (int i = 0; i < 3; i++) {
            int rx = x0 + i * (reelW + gap);
            long lock = 1800 + i * 700L;
            boolean locked = t >= lock;
            g.fill(rx - 3, y0 - 3, rx + reelW + 3, y0 + reelH + 3, argb(locked ? 0xFFD700 : accent, fade));
            g.fill(rx, y0, rx + reelW, y0 + reelH, argb(0x120A24, fade));
            String text = locked ? "FACE" : sym[((int) (t / 70.0) + i * 2) % sym.length];
            if (text.equals("FACE")) {
                int fs = (int) (reelW * 0.72);
                face(g, font, s.player, rx + (reelW - fs) / 2, y0 + (reelH - fs) / 2, fs, fade, 0x120A24);
            } else {
                centered(g, font, text, rx + reelW / 2.0, y0 + reelH / 2.0, reelW / 16f, argb(0xFFFFFF, fade));
            }
        }
        if (t > 3900 && fade > 0.05 && ((int) (t / 200.0)) % 2 == 0) {
            centered(g, font, "JACKPOT!!!", w / 2.0, h * 0.91, 3.2f, argb(0xFFD700, fade));
        }
    }

    // ------------------------------------------------ level 3: $100B coin storm + giant spinning face coin
    private static void sceneCoins(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        for (int i = 0; i < 12; i++) {
            g.fill(0, h - i * 6 - 6, w, h - i * 6, argb(0xFFB000, fade * 0.045 * (12 - i)));
        }
        Random r = new Random(s.seed);
        for (int i = 0; i < 80; i++) {
            double x0 = r.nextDouble();
            double sp = 0.35 + r.nextDouble() * 0.5;
            double ph = r.nextDouble();
            int sz = 6 + r.nextInt(7);
            double yy = (t / 1000.0 * sp + ph) % 1.0;
            int y = (int) (yy * (h + 30) - 20);
            int x = (int) (x0 * w + Math.sin(t / 300.0 + ph * 6.28) * 10);
            g.fill(x, y, x + sz, y + sz, argb(0xB8860B, fade));
            g.fill(x + 1, y + 1, x + sz - 1, y + sz - 1, argb(0xFFD700, fade));
            g.fill(x + 2, y + 2, x + sz / 2, y + sz / 2, argb(0xFFF3A0, fade * 0.9));
        }
        // a few falling face-coins
        Random r2 = new Random(s.seed + 5);
        for (int i = 0; i < 7; i++) {
            double x0 = r2.nextDouble();
            double sp = 0.18 + r2.nextDouble() * 0.2;
            double ph = r2.nextDouble();
            double yy = (t / 1000.0 * sp + ph) % 1.0;
            int y = (int) (yy * (h + 40) - 20);
            int x = (int) (x0 * w + Math.sin(t / 400.0 + ph * 6.28) * 14);
            g.fill(x - 2, y - 2, x + 16, y + 16, argb(0xFFD700, fade));
            face(g, font, s.player, x, y, 14, fade, 0x0B0616);
        }
        // giant gold coin spinning on its edge, payer's face on it
        double cr = Math.min(h * 0.17, w * 0.10);
        double sx = Math.abs(Math.cos(t / 420.0));
        double ccx = w / 2.0, ccy = h * 0.74;
        for (int dy = (int) -cr; dy <= cr; dy++) {
            double half = Math.sqrt(Math.max(0, cr * cr - dy * dy)) * sx;
            g.fill((int) (ccx - half), (int) ccy + dy, (int) (ccx + half) + 1, (int) ccy + dy + 1, argb(0xB8860B, fade));
            double inner = Math.sqrt(Math.max(0, (cr - 4) * (cr - 4) - dy * dy)) * sx;
            g.fill((int) (ccx - inner), (int) ccy + dy, (int) (ccx + inner) + 1, (int) ccy + dy + 1, argb(0xFFD700, fade));
        }
        if (sx > 0.18) {
            int fs = (int) (cr * 1.15);
            Matrix3x2fStack m = g.pose();
            m.pushMatrix();
            m.translate((float) ccx, (float) ccy);
            m.scale((float) sx, 1f);
            face(g, font, s.player, -fs / 2, -fs / 2, fs, fade, 0xFFD700);
            m.popMatrix();
        }
        if (fade > 0.05 && t > 900) {
            double pulse = 2.6 + Math.sin(t / 150.0) * 0.25;
            centered(g, font, "$ MONEY STORM $", w * 0.22, h * 0.80, (float) pulse, argb(0xFFD700, fade));
            centered(g, font, "$ MONEY STORM $", w * 0.78, h * 0.80, (float) pulse, argb(0xFFD700, fade));
        }
    }

    // ------------------------------------------------ level 4: $1T the payer becomes the center of a galaxy
    private static void sceneGalaxy(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, int accent, Show s) {
        if (t < 350) g.fill(0, 0, w, h, argb(0xFFFFFF, 0.7 * (1 - t / 350.0)));
        double cx = w / 2.0, cy = h * 0.66;
        double grow = clamp01(t / 1500.0);
        double maxR = Math.hypot(w, h) * 0.5 * grow;
        double spin = t / 2600.0;
        for (int arm = 0; arm < 5; arm++) {
            for (double rr = 8; rr < maxR; rr += 7) {
                for (int j = 0; j < 2; j++) {
                    double a = arm * 2 * Math.PI / 5 + rr * 0.03 + spin + j * 0.07;
                    int x = (int) (cx + Math.cos(a) * rr);
                    int y = (int) (cy + Math.sin(a) * rr * 0.62);
                    int c = hsv((float) (((rr / Math.max(1, maxR)) * 0.8 + t / 3500.0) % 1.0), 0.65f, 1f);
                    g.fill(x, y, x + 3, y + 3, argb(c, fade * 0.9));
                }
            }
        }
        shockwaves(g, w, h, cx, cy, t, fade, accent);

        // glowing aura + the payer's face as the star at the center
        int fs = (int) (h * 0.14);
        double pulse = Math.sin(t / 220.0) * 4;
        for (int i = 0; i < 5; i++) {
            int sz = (int) (fs / 2 + 8 + i * 9 + pulse);
            g.fill((int) cx - sz, (int) cy - sz, (int) cx + sz, (int) cy + sz, argb(accent, fade * 0.10));
        }
        g.fill((int) cx - fs / 2 - 3, (int) cy - fs / 2 - 3, (int) cx + fs / 2 + 3, (int) cy + fs / 2 + 3, argb(0xFFFFFF, fade));
        face(g, font, s.player, (int) cx - fs / 2, (int) cy - fs / 2, fs, fade, 0x0B0616);

        // five more faces orbiting like planets
        for (int i = 0; i < 5; i++) {
            double a = t / 900.0 + i * Math.PI * 2 / 5;
            int px = (int) (cx + Math.cos(a) * fs * 1.9);
            int py = (int) (cy + Math.sin(a) * fs * 0.8);
            g.fill(px - 9, py - 9, px + 9, py + 9, argb(accent, fade));
            face(g, font, s.player, px - 7, py - 7, 14, fade, 0x0B0616);
        }

        marquee(g, w, h, t, fade, accent);

        // lightning bolts
        long bolt = (long) (t / 1700.0);
        double bt = t % 1700.0;
        if (t > 600 && bt < 130) {
            Random r = new Random(s.seed + bolt * 17L);
            int x = (int) (w * (0.15 + 0.7 * r.nextDouble()));
            int y = 0;
            while (y < h * 0.5) {
                int nx = x + r.nextInt(31) - 15;
                int ny = y + 18;
                g.fill(Math.min(x, nx), y, Math.max(x, nx) + 3, ny, argb(0xFFFFFF, fade));
                x = nx;
                y = ny;
            }
        }
        if (fade > 0.05 && t > 900) {
            centered(g, font, "THE ULTIMATE PAYOUT", w / 2.0, h * 0.92, 2.8f, argb(accent, fade));
        }
    }

    // ------------------------------------------------ special: $500M - $999M  VAULT HEIST
    private static void sceneVault(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        final int BG = 0x0B0616;
        int u = Math.max(2, h / 120);
        double R = Math.min(h * 0.20, w * 0.11);
        double pop = easeOutBack(clamp01(t / 600.0));
        double Rv = R * Math.max(0.01, pop);

        // red alarm flashing around the screen + laser grid (first 3.5 s)
        if (t < 3500) {
            double pulse = 0.5 + 0.5 * Math.sin(t / 130.0);
            double a = fade * (0.25 + 0.20 * pulse) * (t < 3000 ? 1.0 : (3500 - t) / 500.0);
            int eb = Math.max(6, w / 40);
            g.fill(0, 0, w, eb, argb(0xFF0000, a));
            g.fill(0, h - eb, w, h, argb(0xFF0000, a));
            g.fill(0, 0, eb, h, argb(0xFF0000, a));
            g.fill(w - eb, 0, w, h, argb(0xFF0000, a));
        }
        if (t < 1700) {
            double life = t < 1500 ? 0.9 : (1700 - t) / 200.0 * 0.9;
            for (int i = 0; i < 6; i++) {
                int y = (int) (h * (0.50 + 0.07 * i));
                double flick = 0.7 + 0.3 * Math.sin(t / 40.0 + i);
                g.fill(0, y, w, y + 2, argb(0xFF2020, fade * life * flick));
            }
            int sx = (int) ((t * 0.35) % w);
            g.fill(sx, 0, sx + 3, h, argb(0xFF5050, fade * life * 0.3));
        }

        // shake the vault a little every time a bolt slams back
        double sh = 0;
        for (int i = 0; i < 8; i++) {
            double bt = t - (1800 + 200.0 * i);
            if (bt >= 0 && bt < 90) sh = 2.5 * Math.sin(bt * 0.8);
        }
        double cx = w * 0.20 + sh;
        double cy = h * 0.68 + sh * 0.5;

        double open = clamp01((t - 3600) / 1000.0);

        // golden light rays from the open vault
        if (t > 3600) {
            double len = Math.hypot(w, h) * 0.6 * (1 - Math.pow(1 - clamp01((t - 3600) / 800.0), 3));
            double ra = fade * 0.22 * (1 - 0.5 * clamp01((t - 6000) / 2000.0)) * (0.8 + 0.2 * Math.sin(t / 150.0));
            for (int i = 0; i < 12; i++) {
                double a = i * Math.PI * 2 / 12 + t / 1500.0;
                for (double rr = Rv * 0.6; rr < len; rr += 10) {
                    int sz = 3 + (int) (rr / 120);
                    g.fill((int) (cx + Math.cos(a) * rr), (int) (cy + Math.sin(a) * rr),
                        (int) (cx + Math.cos(a) * rr) + sz, (int) (cy + Math.sin(a) * rr) + sz, argb(0xFFD84A, ra));
                }
            }
        }

        // frame + the opening (dark until the door swings, then glowing gold)
        disc(g, cx, cy, Rv * 1.12, 0x4A4F5A, fade);
        disc(g, cx, cy, Rv * 1.02, 0x2B2F38, fade);
        disc(g, cx, cy, Rv * 0.98, 0x0A0A10, fade);
        if (open > 0) {
            for (int k = 0; k < 6; k++) {
                int[] ramp = {0xB8860B, 0xD9A515, 0xFFC83C, 0xFFD966, 0xFFE98A, 0xFFF6C0};
                disc(g, cx, cy, Rv * 0.98 * (1 - k * 0.15), ramp[k], fade * open);
            }
        }

        // cash cannon: bills shoot out of the vault and fall
        if (t > 3800) {
            Random rb = new Random(s.seed + 77);
            double sc = h / 360.0;
            int bw = Math.max(8, h / 36);
            int bh = Math.max(4, bw / 2);
            for (int i = 0; i < 70; i++) {
                double ang = -(0.2 + rb.nextDouble() * 1.0);
                double v = (300 + rb.nextDouble() * 300) * sc;
                double grav = 380 * sc;
                double tt = (t - (3800 + i * 50.0)) / 1000.0;
                if (tt < 0 || tt > 4.5) continue;
                double x = cx + Math.cos(ang) * v * tt;
                double y = cy + Math.sin(ang) * v * tt + 0.5 * grav * tt * tt;
                if (y > h + 20 || x > w + 20) continue;
                int bwv = (int) (bw * (0.4 + 0.6 * Math.abs(Math.cos(tt * 7 + i))));
                g.fill((int) x, (int) y, (int) x + bwv, (int) y + bh, argb(0x2E8B57, fade));
                g.fill((int) x + 1, (int) y + 1, (int) x + Math.max(2, bwv - 1), (int) y + Math.max(2, bh - 1), argb(0x9BE8A8, fade * 0.8));
            }
        }

        // the payer's face looks out of the vault
        if (t > 4000) {
            double fp = easeOutBack(clamp01((t - 4000) / 500.0));
            int fs = (int) (Rv * 1.1 * fp);
            if (fs >= 6) {
                g.fill((int) cx - fs / 2 - 3, (int) cy - fs / 2 - 3, (int) cx + fs / 2 + 3, (int) cy + fs / 2 + 3, argb(0xFFD700, fade));
                face(g, font, s.player, (int) cx - fs / 2, (int) cy - fs / 2, fs, fade, BG);
            }
        }

        // the door: closed with spinning wheel + bolts, then swings open on its left hinge
        double swing = clamp01((t - 3600) / 1000.0);
        double sxDoor = t < 3600 ? 1.0 : Math.max(0.03, Math.cos(swing * Math.PI / 2 * 0.98));
        double hinge = cx - Rv;
        discSq(g, cx, cy, Rv * 0.95, sxDoor, hinge, 0x6E7480, fade);
        discSq(g, cx, cy, Rv * 0.80, sxDoor, hinge, 0x8A909C, fade);
        discSq(g, cx, cy, Rv * 0.55, sxDoor, hinge, 0x6E7480, fade);
        discSq(g, cx, cy, Rv * 0.20, sxDoor, hinge, 0x3A3F48, fade);
        if (t < 3600) {
            int bu = Math.max(3, u * 2);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4 + Math.PI / 8;
                double ret = clamp01((t - (1800 + 200.0 * i)) / 220.0);
                double len = Rv * 0.20 * (1 - ret);
                for (double rr = Rv * 0.95; rr < Rv * 0.95 + len; rr += bu) {
                    int bx = (int) (cx + Math.cos(a) * rr);
                    int by = (int) (cy + Math.sin(a) * rr);
                    g.fill(bx - bu / 2, by - bu / 2, bx + bu / 2, by + bu / 2, argb(0xC8CED8, fade));
                }
            }
            double dp = clamp01((t - 1500) / 1900.0);
            double dial = dp < 1 ? (1 - Math.pow(1 - dp, 2)) * 6 * Math.PI : 6 * Math.PI;
            for (int i = 0; i < 6; i++) {
                double a = dial + i * Math.PI / 3;
                for (double rr = Rv * 0.12; rr < Rv * 0.5; rr += 3) {
                    int sx2 = (int) (cx + Math.cos(a) * rr);
                    int sy2 = (int) (cy + Math.sin(a) * rr);
                    g.fill(sx2 - 1, sy2 - 1, sx2 + 2, sy2 + 2, argb(0xE0C050, fade));
                }
                disc(g, cx + Math.cos(a) * Rv * 0.5, cy + Math.sin(a) * Rv * 0.5, Math.max(3, Rv * 0.07), 0xE0C050, fade);
            }
            disc(g, cx, cy, Rv * 0.12, 0xE0C050, fade);
        }

        // gold bar pyramid on the right, one bar every 120 ms
        int bw = Math.max(16, h / 14);
        int bh = bw * 2 / 5;
        double px = w * 0.80;
        double base = h * 0.93;
        int idx = 0;
        int rows = 6;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < rows - r; c++) {
                double lt = t - (4000 + idx * 120.0);
                idx++;
                if (lt < 0) continue;
                int drop = (int) (Math.max(0, 1 - lt / 200.0) * h * 0.35);
                int x = (int) (px - (rows - r) * bw / 2.0 + c * bw);
                int y = (int) (base - (r + 1) * bh) - drop;
                g.fill(x, y, x + bw - 1, y + bh - 1, argb(0xB8860B, fade));
                g.fill(x + 1, y + 1, x + bw - 2, y + bh - 2, argb(0xFFD700, fade));
                g.fill(x + 2, y + 1, x + bw / 2, y + 3, argb(0xFFF3A0, fade));
            }
        }
        // crown jewel: the face on top of the pyramid
        if (t > 6600) {
            double cp = easeOutBack(clamp01((t - 6600) / 500.0));
            int fs = (int) (h * 0.11 * cp);
            if (fs >= 6) {
                int fx = (int) px - fs / 2;
                int fy = (int) (base - rows * bh) - fs - 6;
                g.fill(fx - 3, fy - 3, fx + fs + 3, fy + fs + 3, argb(0xFFD700, fade));
                face(g, font, s.player, fx, fy, fs, fade, BG);
            }
        }

        // twinkling sparkles
        if (t > 4000) {
            Random rs = new Random(s.seed + 9);
            for (int i = 0; i < 18; i++) {
                double sxp = rs.nextDouble() < 0.5 ? w * (0.05 + 0.3 * rs.nextDouble()) : w * (0.62 + 0.35 * rs.nextDouble());
                double syp = h * (0.45 + 0.5 * rs.nextDouble());
                double tw = Math.max(0, Math.sin(t / 180.0 + i * 1.7));
                int sz = (int) (2 + 5 * tw);
                if (sz < 3) continue;
                g.fill((int) sxp - sz, (int) syp, (int) sxp + sz + 1, (int) syp + 1, argb(0xFFFFFF, fade * tw));
                g.fill((int) sxp, (int) syp - sz, (int) sxp + 1, (int) syp + sz + 1, argb(0xFFFFFF, fade * tw));
            }
        }

        // status line
        if (fade > 0.05) {
            if (t < 3600) {
                if (((int) (t / 250.0)) % 2 == 0) centered(g, font, "BREAKING IN...", w / 2.0, h * 0.90, 2.6f, argb(0xFF4040, fade));
            } else if (t < 5200) {
                centered(g, font, "ACCESS GRANTED", w / 2.0, h * 0.90, 2.6f, argb(0x55FF55, fade));
            } else {
                centered(g, font, "JACKPOT SECURED", w / 2.0, h * 0.90, 2.6f, argb(0xFFD700, fade));
            }
        }
    }

    /** Filled circle (scanlines). */
    private static void disc(GuiGraphicsExtractor g, double cx, double cy, double r, int rgb, double alpha) {
        discSq(g, cx, cy, r, 1.0, cx, rgb, alpha);
    }

    /** Filled circle squeezed horizontally by sx toward the hinge x (used for the swinging door). */
    private static void discSq(GuiGraphicsExtractor g, double cx, double cy, double r, double sx, double hinge, int rgb, double alpha) {
        if (r < 1) return;
        int ri = (int) r;
        for (int dy = -ri; dy <= ri; dy++) {
            double half = Math.sqrt(Math.max(0, r * r - (double) dy * dy));
            int left = (int) (hinge + (cx - half - hinge) * sx);
            int right = (int) (hinge + (cx + half - hinge) * sx);
            if (right <= left) right = left + 1;
            g.fill(left, (int) cy + dy, right, (int) cy + dy + 1, argb(rgb, alpha));
        }
    }

    // ================================================================ top-right toasts

    private static void renderToasts(GuiGraphicsExtractor g) {
        if (TOASTS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int w = mc.getWindow().getGuiScaledWidth();
        long now = System.currentTimeMillis();
        int slot = 0;
        for (Toast ts : TOASTS) {
            double t = now - ts.start;
            if (t < 0 || t >= TOAST_MS) continue;
            double in = easeOutBack(clamp01(t / 300.0));
            double a = clamp01((TOAST_MS - t) / 400.0);
            if (a < 0.05) continue;

            String line1 = ts.name;
            String line2 = "+" + PayParser.format(ts.amount);
            int textW = Math.max(font.width(line1), font.width(line2));
            int boxW = textW + 36;
            int boxH = 24;
            int x = (int) (w - (boxW + 6) * Math.min(1.0, in));
            int y = 8 + slot * (boxH + 4);

            g.fill(x, y, x + boxW, y + boxH, argb(0x101018, 0.85 * a));
            g.fill(x, y, x + 3, y + boxH, argb(0x55FF55, a));
            g.fill(x + 5, y + 2, x + 25, y + 22, argb(0x2A2A3A, a));
            face(g, font, ts.name, x + 6, y + 3, 18, a, 0x101018);
            g.text(font, line1, x + 29, y + 3, argb(0xFFFFFF, a), true);
            g.text(font, line2, x + 29, y + 13, argb(0x55FF55, a), true);
            slot++;
        }
    }

    // ================================================================ shared pieces

    /** Draws the payer's Minecraft skin face. If they are not in the tab list, draws a colored square with their initial. */
    private static void face(GuiGraphicsExtractor g, Font font, String name, int x, int y, int size, double fade, int bgRgb) {
        if (size < 4) return;
        Minecraft mc = Minecraft.getInstance();
        var conn = mc.getConnection();
        var info = conn == null ? null : conn.getPlayerInfo(name);
        if (info != null) {
            PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size);
        } else {
            int col = hsv(((name.hashCode() & 0x7fffffff) % 360) / 360f, 0.6f, 0.8f);
            g.fill(x, y, x + size, y + size, argb(col, 1.0));
            if (!name.isEmpty()) {
                String initial = name.substring(0, 1).toUpperCase(Locale.ROOT);
                g.text(font, initial, x + size / 2 - font.width(initial) / 2, y + size / 2 - 4, 0xFFFFFFFF, true);
            }
        }
        if (fade < 0.99) g.fill(x, y, x + size, y + size, argb(bgRgb, 1.0 - fade));
    }

    private static void shockwaves(GuiGraphicsExtractor g, int w, int h, double cx, double cy, double t, double fade, int accent) {
        for (int k = 0; k < 4; k++) {
            double tt = t - k * 450.0;
            if (tt < 0) continue;
            double p = (tt % 1800.0) / 1800.0;
            double r = p * Math.max(w, h) * 0.6;
            double al = (1 - p) * fade;
            for (int i = 0; i < 72; i++) {
                double a = i * Math.PI * 2 / 72;
                int x = (int) (cx + Math.cos(a) * r);
                int y = (int) (cy + Math.sin(a) * r);
                g.fill(x, y, x + 4, y + 4, argb(accent, al));
            }
        }
    }

    private static void confetti(GuiGraphicsExtractor g, int w, int h, double t, double fade, long seed, int count) {
        Random r = new Random(seed);
        for (int i = 0; i < count; i++) {
            double x0 = r.nextDouble();
            double sp = 0.15 + r.nextDouble() * 0.35;
            double ph = r.nextDouble();
            int c = hsv(r.nextFloat(), 0.7f, 1f);
            int sz = 3 + r.nextInt(4);
            double yy = (t / 1000.0 * sp + ph) % 1.0;
            int y = (int) (yy * (h + 20) - 10);
            int x = (int) (x0 * w + Math.sin(t / 350.0 + ph * 6.28) * 18);
            g.fill(x, y, x + sz, y + sz + 2, argb(c, fade));
        }
    }

    private static void marquee(GuiGraphicsExtractor g, int w, int h, double t, double fade, int accent) {
        int step = 14, size = 4, inset = 6;
        long phase = (long) (t / 110.0);
        int idx = 0;
        for (int x = inset; x < w - inset; x += step, idx++) {
            lamp(g, x, inset, size, idx, phase, fade, accent);
            lamp(g, x, h - inset - size, size, idx, phase, fade, accent);
        }
        for (int y = inset; y < h - inset; y += step, idx++) {
            lamp(g, inset, y, size, idx, phase, fade, accent);
            lamp(g, w - inset - size, y, size, idx, phase, fade, accent);
        }
    }

    private static void lamp(GuiGraphicsExtractor g, int x, int y, int size, int idx, long phase, double fade, int accent) {
        boolean on = ((idx + phase) % 3) == 0;
        g.fill(x, y, x + size, y + size, argb(on ? accent : 0x6B5A1A, fade * (on ? 1.0 : 0.55)));
    }

    private static void wheel(GuiGraphicsExtractor g, Font font, String player, double cx, double cy, double radius, double t, double fade, double dir) {
        double p = Math.min(1.0, t / 3500.0);
        double spin = dir * (1 - Math.pow(1 - p, 3)) * Math.PI * 10;
        double rad = radius * easeOutBack(Math.min(1.0, t / 500.0));
        int sectors = 8;
        for (double r = 6; r <= rad; r += 8) {
            int n = Math.max(6, (int) (2 * Math.PI * r / 8));
            for (int i = 0; i < n; i++) {
                double a = i * 2 * Math.PI / n;
                double ang = a + spin;
                int sector = Math.floorMod((int) Math.floor(ang / (2 * Math.PI) * sectors), sectors);
                int rgb = hsv(sector / (float) sectors, 0.85f, 1f);
                int x = (int) (cx + Math.cos(a) * r);
                int y = (int) (cy + Math.sin(a) * r);
                g.fill(x, y, x + 3, y + 3, argb(rgb, fade));
            }
        }
        int fs = (int) Math.max(14, radius * 0.34);
        int fx = (int) cx - fs / 2;
        int fy = (int) cy - fs / 2;
        g.fill(fx - 3, fy - 3, fx + fs + 3, fy + fs + 3, argb(0xFFC800, fade));
        face(g, font, player, fx, fy, fs, fade, 0x0B0616);
        int px = (int) cx;
        int py = (int) (cy - radius) - 14;
        for (int row = 0; row < 10; row++) {
            g.fill(px - 10 + row, py + row, px + 10 - row, py + row + 1, argb(0xFFFFFF, fade));
        }
    }

    private static void centered(GuiGraphicsExtractor g, Font font, String text, double cx, double cy, float scale, int argb) {
        if (scale <= 0.01f) return;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) cx, (float) cy);
        m.scale(scale, scale);
        g.text(font, text, -(font.width(text) / 2), -4, argb, true);
        m.popMatrix();
    }

    private static double clamp01(double x) {
        return Math.max(0.0, Math.min(1.0, x));
    }

    private static double easeOutBack(double x) {
        double c1 = 1.70158;
        double c3 = c1 + 1;
        return 1 + c3 * Math.pow(x - 1, 3) + c1 * Math.pow(x - 1, 2);
    }

    private static int argb(int rgb, double alpha) {
        int a = (int) Math.max(0, Math.min(255, alpha * 255));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static int hsv(float h, float s, float v) {
        int i = (int) (h * 6);
        float f = h * 6 - i;
        float p = v * (1 - s);
        float q = v * (1 - f * s);
        float t = v * (1 - (1 - f) * s);
        float[] rgb = switch (i % 6) {
            case 0 -> new float[]{v, t, p};
            case 1 -> new float[]{q, v, p};
            case 2 -> new float[]{p, v, t};
            case 3 -> new float[]{p, q, v};
            case 4 -> new float[]{t, p, v};
            default -> new float[]{v, p, q};
        };
        return ((int) (rgb[0] * 255) << 16) | ((int) (rgb[1] * 255) << 8) | (int) (rgb[2] * 255);
    }
}
