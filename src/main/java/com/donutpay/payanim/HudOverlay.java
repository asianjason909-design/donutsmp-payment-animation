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
        "MASSIVE PAYMENT", "OUT OF THIS WORLD", "LEGENDARY PAYMENT", "GOLD METEOR STRIKE", "THE BLACK HOLE", "THE VAULT IS OPEN"
    };
    private static final int[] COLOR = {0xB066FF, 0x55FFAA, 0xFF66CC, 0xFF7A1A, 0xFFFFFF, 0xFFC83C};
    private static final long[] DURATION = {5000, 15000, 7000, 8500, 11500, 9000};
    private static final long TOAST_MS = 4500;

    private record Cue(long at, SoundEvent sound, float pitch, float vol) {}
    private record Pending(long at, SoundEvent sound, float pitch, float vol) {}

    static final class Show {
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

    static final class Toast {
        final String name;
        final double amount;
        final long start;

        Toast(String name, double amount) {
            this(name, amount, System.currentTimeMillis());
        }

        Toast(String name, double amount, long start) {
            this.name = name;
            this.amount = amount;
            this.start = start;
        }
    }

    private static final Deque<Show> QUEUE = new ArrayDeque<>();
    private static final List<Toast> TOASTS = new ArrayList<>();
    private static final List<Pending> PENDING = new ArrayList<>();
    private static Show active;

    private HudOverlay() {}

    // ---------------------------------------------------------------- API used by the menu (PayAnimMenu)

    static Show newShow(String player, double amount, int level) {
        Show s = new Show(player, amount, level);
        s.start = System.currentTimeMillis();
        return s;
    }

    static long durationOf(int level) {
        return DURATION[Math.max(0, Math.min(DURATION.length - 1, level))];
    }

    static int cueCountOf(int level) {
        return cues(level).length;
    }

    static void drawToastPreview(GuiGraphicsExtractor g, String name, double amount, long startMs) {
        List<Toast> one = new ArrayList<>();
        one.add(new Toast(name, amount, startMs));
        drawToasts(g, one);
    }

    static long toastDuration() {
        return TOAST_MS;
    }

    /** true while a full-screen show is on screen (gambles wait for it). */
    static boolean showing() {
        return active != null;
    }

    /** Any normal Minecraft sound by id, played only for you. */
    static void vanillaSound(String id, float pitch, float vol) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        playNow(mc, Sfx.vanilla(id), pitch, vol);
    }

    /** Menu click sounds (custom sounds from the mod). */
    static void uiSound(String name, float pitch, float vol) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        playNow(mc, Sfx.get(name), pitch, vol);
    }

    static void register() {
        HudElementRegistry.attachElementBefore(
            VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath("payanim", "overlay"),
            (graphics, tickCounter) -> render(graphics));
    }

    /** Full-screen show. level: 0 wheel, 1 moon, 2 slots, 3 meteor, 4 black hole, 5 vault (chosen from the price ranges). */
    static void start(String player, double amount, int level) {
        int lv = Math.max(0, Math.min(5, level));
        if (QUEUE.size() >= 8) return;
        QUEUE.add(new Show(player, amount, lv));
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
        GambleGames.tick(mc);
        if (mc.level == null || mc.player == null) {
            QUEUE.clear();
            TOASTS.clear();
            PENDING.clear();
            active = null;
            releaseGui(mc);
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
        if (active == null && !QUEUE.isEmpty() && !GambleGames.busy()) {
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
        keepGuiVisible(mc, active != null || !QUEUE.isEmpty() || !TOASTS.isEmpty());
    }

    // ---------------------------------------------------------------- F1 (hide GUI) support

    /** Set to false if you do NOT want the mod to bring the HUD back during animations while F1 is on. */
    private static final boolean SHOW_WITH_F1 = false;

    private static boolean forcedGui;  // we turned the HUD back on for an animation
    private static boolean userHid;    // the player pressed F1 again while we had it on

    /**
     * Minecraft draws every HUD element (including ours) only when F1 / "hide GUI" is off.
     * So while an animation plays and F1 is on, we switch the GUI back on, and switch it off again afterwards.
     * If the player presses F1 during the animation we respect that and stop forcing it.
     */
    private static void keepGuiVisible(Minecraft mc, boolean busy) {
        if (!SHOW_WITH_F1) return;
        boolean hidden = hudHidden(mc);
        if (busy) {
            if (forcedGui) {
                if (hidden) userHid = true;                              // player pressed F1 again: hidden is what they want
                else if (userHid) { forcedGui = false; userHid = false; } // pressed it a third time: visible is what they want
            } else if (hidden && !userHid) {
                forcedGui = true;
                setHudHidden(mc, false);
            }
        } else {
            releaseGui(mc);
        }
    }

    private static void releaseGui(Minecraft mc) {
        if (forcedGui && !userHid && !hudHidden(mc)) setHudHidden(mc, true);
        forcedGui = false;
        userHid = false;
    }

    // In 26.2 the F1 flag moved from Options.hideGui to the Hud object (mc.gui.hud: isHidden() / toggle()).
    // It is looked up with reflection so a rename can never stop the mod from compiling; if it can't be found,
    // the F1 feature just does nothing.
    private static java.lang.reflect.Method hiddenMethod;
    private static java.lang.reflect.Method toggleMethod;
    private static boolean hudResolved;

    private static Object hudObject(Minecraft mc) {
        Object gui = mc.gui;
        if (gui == null) return null;
        Object h = null;
        try { h = gui.getClass().getField("hud").get(gui); } catch (Throwable ignored) { }
        if (h == null) {
            try {
                java.lang.reflect.Field f = gui.getClass().getDeclaredField("hud");
                f.setAccessible(true);
                h = f.get(gui);
            } catch (Throwable ignored) { }
        }
        if (h == null) {
            try { h = gui.getClass().getMethod("hud").invoke(gui); } catch (Throwable ignored) { }
        }
        if (h != null && !hudResolved) {
            hudResolved = true;
            try {
                hiddenMethod = h.getClass().getMethod("isHidden");
                toggleMethod = h.getClass().getMethod("toggle");
            } catch (Throwable e) {
                PayParser.LOGGER.warn("[PayAnim] Could not find the HUD hide toggle; F1 support is off", e);
            }
        }
        return h;
    }

    private static boolean hudHidden(Minecraft mc) {
        Object h = hudObject(mc);
        if (h == null || hiddenMethod == null) return false;
        try {
            return (Boolean) hiddenMethod.invoke(h);
        } catch (Throwable e) {
            return false;
        }
    }

    private static void setHudHidden(Minecraft mc, boolean hidden) {
        Object h = hudObject(mc);
        if (h == null || toggleMethod == null) return;
        if (hudHidden(mc) != hidden) {
            try { toggleMethod.invoke(h); } catch (Throwable ignored) { }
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
            case 1 -> { // $1B TO THE MOON: launch pad -> blast off -> (shutter) -> flight -> landing
                long a2 = 6800;
                // ---- screen 1: preparing for takeoff
                cs(l, 0, "static", 1f, 0.35f);
                cs(l, 0, "engine_loop", 0.7f, 0.3f);
                vn(l, 0, "block.beacon.ambient", 0.8f, 0.5f);
                cs(l, 200, "riser", 0.9f, 0.5f);
                cs(l, 300, "sonar", 1.1f, 0.4f);
                for (int i = 0; i < 5; i++) {
                    cs(l, 300 + i * 500L, "alarm_beep", 1f + 0.1f * i, 0.7f);
                    vn(l, 300 + i * 500L, "block.note_block.pling", 1f + 0.1f * i, 0.6f);
                }
                for (int i = 0; i < 4; i++) cs(l, 700 + i * 450L, "steam_hiss", 1.1f + 0.05f * i, 0.3f);
                cs(l, 1500, "static", 1.2f, 0.3f);
                // swing arms pull away
                cs(l, 2000, "gears", 1f, 0.6f);
                cs(l, 2000, "vault_clunk", 0.9f, 0.8f);
                for (int i = 0; i < 3; i++) vn(l, 2000 + i * 150L, "block.piston.contract", 0.8f, 0.6f);
                // ignition
                cs(l, 2400, "rocket_ignite", 1f, 1f);
                cs(l, 2500, "fire_roar", 1f, 0.9f);
                cs(l, 2500, "steam_hiss", 0.9f, 1f);
                cs(l, 2500, "rumble_long", 1f, 0.9f);
                cs(l, 2600, "engine_loop", 1f, 0.7f);
                vn(l, 2500, "entity.generic.explode", 0.5f, 0.5f);
                vn(l, 2500, "block.fire.ambient", 0.6f, 0.8f);
                for (int i = 0; i < 3; i++) vn(l, 2500 + i * 200L, "entity.blaze.shoot", 0.6f, 0.7f);
                for (int i = 0; i < 6; i++) cs(l, 2600 + i * 150L, "zap", 1f - 0.04f * i, 0.3f);
                // LIFTOFF
                cs(l, 3400, "boom", 1f, 1f);
                cs(l, 3400, "impact_hit", 1f, 0.8f);
                cs(l, 3400, "kick", 1f, 1f);
                cs(l, 3400, "rocket", 1f, 1f);
                cs(l, 3500, "whoosh_long", 0.8f, 0.8f);
                cs(l, 3400, "airhorn_double", 1f, 0.5f);
                vn(l, 3400, "entity.generic.explode", 0.6f, 1f);
                for (int i = 0; i < 3; i++) vn(l, 3400 + i * 150L, "entity.firework_rocket.launch", 0.7f + 0.1f * i, 0.8f);
                cs(l, 3600, "cheer_short", 1f, 0.7f);
                cs(l, 3700, "crowd", 1f, 0.8f);
                // climbing through the sky
                cs(l, 4000, "engine_loop", 1f, 0.7f);
                cs(l, 4200, "fire_roar", 0.8f, 0.7f);
                cs(l, 4500, "rumble_long", 1f, 0.6f);
                cs(l, 4600, "choir", 0.8f, 0.5f);
                cs(l, 4700, "warp_whine", 1f, 0.6f);
                // booster separation
                cs(l, 4800, "vault_clunk", 1.4f, 0.8f);
                vn(l, 4800, "block.piston.extend", 1.2f, 0.6f);
                vn(l, 4800, "entity.firework_rocket.blast", 0.8f, 0.7f);
                cs(l, 4900, "whoosh", 1.3f, 0.5f);
                cs(l, 5200, "sparkle_up", 1f, 0.7f);
                cs(l, 5300, "whoosh_long", 1f, 0.8f);
                vn(l, 5400, "entity.phantom.swoop", 0.6f, 0.6f);
                // ---- the shutter closes, mission card, shutter opens
                cs(l, 5700, "swoosh_short", 0.6f, 0.8f);
                vn(l, 5800, "block.piston.contract", 0.7f, 0.6f);
                cs(l, 6150, "vault_thud", 1f, 0.9f);
                vn(l, 6150, "block.iron_door.close", 0.8f, 0.8f);
                cs(l, 6250, "sonar", 1f, 0.6f);
                cs(l, 6250, "static", 1f, 0.4f);
                cs(l, 6300, "power_up", 1f, 0.7f);
                for (int i = 0; i < 7; i++) cs(l, 6250 + i * 80L, "tick", 1f + 0.12f * i, 0.5f);
                cs(l, 6600, "magic_chime", 1f, 0.5f);
                cs(l, 6800, "vault_clunk", 1.2f, 0.8f);
                vn(l, 6800, "block.iron_door.open", 0.9f, 0.8f);
                cs(l, 6850, "swoosh_short", 1.2f, 0.7f);
                // ---- screen 2: flight to the Moon
                cs(l, a2, "engine_loop", 1f, 0.6f);
                cs(l, a2 + 50, "rocket", 1f, 0.8f);
                cs(l, a2 + 200, "arp_up", 1f, 0.6f);
                cs(l, a2 + 800, "sparkle_up", 1f, 0.7f);
                cs(l, a2 + 1200, "choir", 1f, 0.6f);
                cs(l, a2 + 1600, "arp_up", 1.1f, 0.6f);
                cs(l, a2 + 1600, "star_twinkle", 1f, 0.7f);
                cs(l, a2 + 1600, "riser", 1f, 0.7f);
                cs(l, a2 + 2800, "star_twinkle", 1.1f, 0.7f);
                cs(l, a2 + 3200, "arp_up", 1.25f, 0.6f);
                long[] shoot = {500, 1700, 3100};
                for (long f : shoot) cs(l, a2 + f, "laser", 1.4f, 0.4f);
                long[] fly = {900, 1800, 2600};
                for (long f : fly) {
                    cs(l, a2 + f, "swoosh_short", 0.8f, 0.6f);
                    vn(l, a2 + f, "entity.phantom.swoop", 1.5f, 0.5f);
                }
                // retro burn + touchdown
                cs(l, a2 + 3800, "rocket_ignite", 0.9f, 0.7f);
                cs(l, a2 + 3900, "engine_loop", 1f, 0.5f);
                long td = a2 + 4800;
                cs(l, td, "vault_thud", 1.2f, 0.9f);
                cs(l, td, "impact_hit", 1f, 0.6f);
                cs(l, td, "steam_hiss", 1f, 0.7f);
                vn(l, td, "block.anvil.land", 0.7f, 0.6f);
                cs(l, td + 50, "whoosh", 0.7f, 0.4f);
                // flag + celebration
                cs(l, td + 600, "gold_clink", 1.2f, 0.7f);
                vn(l, td + 600, "block.bell.use", 1.0f, 0.8f);
                cs(l, td + 700, "tada", 1f, 0.8f);
                vn(l, td + 700, "entity.player.levelup", 1f, 0.8f);
                cs(l, td + 800, "cheer_short", 1f, 0.7f);
                vn(l, td + 800, "entity.villager.celebrate", 1f, 0.7f);
                cs(l, td + 900, "crowd", 1f, 0.8f);
                // fireworks over the Moon
                for (int k = 0; k < 4; k++) {
                    long b = td + 100 + k * 600L;
                    cs(l, b - 420, "firework_whistle", 0.9f + 0.05f * k, 0.6f);
                    cs(l, b, "firework_boom", 1f, 0.9f);
                    vn(l, b, (k % 2 == 0) ? "entity.firework_rocket.large_blast" : "entity.firework_rocket.blast", 1f, 0.8f);
                    cs(l, b + 120, "crackle_long", 1f, 0.5f);
                    vn(l, b + 150, "entity.firework_rocket.twinkle", 1.1f, 0.6f);
                }
                cs(l, td + 1800, "magic_chime", 1f, 0.7f);
                cs(l, td + 2000, "jackpot", 1f, 0.8f);
                cs(l, td + 2100, "airhorn_double", 1f, 0.6f);
                cs(l, td + 2700, "slot_bell", 1f, 0.5f);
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
            case 3 -> { // $100B GOLD METEOR STRIKE
                // incoming warning
                cs(l, 0, "stinger", 1f, 0.7f);
                cs(l, 0, "siren", 1f, 0.8f);
                for (int i = 0; i < 7; i++) {
                    cs(l, i * 300L, "alarm_beep", (i % 2 == 0) ? 1f : 1.4f, 0.6f);
                    if (i < 5) vn(l, i * 500L, "block.bell.use", 1.8f, 0.6f);
                }
                cs(l, 700, "fire_roar", 1f, 0.8f);
                cs(l, 800, "meteor_whistle", 1f, 0.9f);
                cs(l, 800, "whoosh_long", 0.8f, 0.6f);
                vn(l, 900, "entity.firework_rocket.launch", 0.6f, 0.7f);
                vn(l, 1500, "entity.phantom.swoop", 0.7f, 0.8f);
                cs(l, 1200, "rumble_long", 1f, 0.7f);
                // IMPACT
                cs(l, 2400, "boom", 1f, 1f);
                cs(l, 2400, "impact_hit", 1f, 1f);
                cs(l, 2400, "kick", 1f, 1f);
                cs(l, 2400, "cymbal", 1f, 0.6f);
                vn(l, 2400, "entity.generic.explode", 0.6f, 1f);
                vn(l, 2450, "entity.generic.explode", 0.5f, 1f);
                vn(l, 2400, "entity.lightning_bolt.impact", 1f, 0.9f);
                vn(l, 2400, "entity.dragon_fireball.explode", 1f, 0.8f);
                vn(l, 2420, "entity.warden.sonic_boom", 0.8f, 0.7f);
                cs(l, 2450, "vault_thud", 0.7f, 0.8f);
                cs(l, 2500, "rock_debris", 1f, 0.9f);
                for (int i = 0; i < 3; i++) vn(l, 2500 + i * 100L, "block.stone.break", 0.6f, 0.6f);
                for (int i = 0; i < 8; i++) cs(l, 3000 + i * 170L, "gold_clink", 0.8f + 0.07f * i, 0.4f);
                cs(l, 2700, "steam_hiss", 1f, 0.7f);
                vn(l, 2800, "block.fire.ambient", 0.8f, 0.6f);
                cs(l, 3000, "fire_roar", 0.8f, 0.4f);
                // golden pillar rises
                cs(l, 3400, "choir", 1f, 0.7f);
                cs(l, 3400, "engine_loop", 0.8f, 0.4f);
                vn(l, 3400, "block.beacon.activate", 0.8f, 0.8f);
                for (int i = 0; i < 5; i++) vn(l, 3400 + i * 200L, "block.piston.extend", 0.6f + 0.1f * i, 0.6f);
                cs(l, 3500, "laser_hum", 1f, 0.5f);
                cs(l, 3600, "power_up", 1f, 0.7f);
                vn(l, 3600, "block.respawn_anchor.charge", 1f, 0.6f);
                // coin geyser
                cs(l, 3600, "geyser", 1f, 0.7f);
                cs(l, 6000, "geyser", 1.1f, 0.7f);
                cs(l, 3900, "coin_cascade", 1f, 0.8f);
                cs(l, 5400, "coin_cascade", 1.1f, 0.8f);
                cs(l, 6900, "coin_cascade", 0.9f, 0.8f);
                for (int i = 0; i < 14; i++) {
                    cs(l, 3800 + i * 250L, "coin", 0.9f + 0.07f * (i % 7), 0.55f);
                    if (i % 2 == 0) vn(l, 3850 + i * 250L, "entity.experience_orb.pickup", 0.8f + 0.1f * (i % 6), 0.4f);
                }
                // the crown drops
                cs(l, 4750, "whoosh", 1.2f, 0.6f);
                cs(l, 5050, "gold_clink", 0.8f, 1f);
                cs(l, 5050, "bell_toll", 1f, 0.9f);
                vn(l, 5050, "block.anvil.land", 1.4f, 0.5f);
                cs(l, 5000, "royal_fanfare", 1f, 0.9f);
                vn(l, 5100, "entity.player.levelup", 1f, 0.9f);
                vn(l, 5100, "ui.toast.challenge_complete", 1f, 0.9f);
                cs(l, 5100, "cymbal", 1f, 0.7f);
                cs(l, 5200, "tada", 1f, 0.7f);
                cs(l, 5300, "cheer_short", 1f, 0.8f);
                vn(l, 5300, "entity.villager.celebrate", 1f, 0.8f);
                cs(l, 5400, "crowd", 1f, 0.9f);
                for (int i = 0; i < 4; i++) vn(l, 5200 + i * 300L, "entity.firework_rocket.large_blast", 0.9f + 0.07f * i, 0.8f);
                cs(l, 5600, "sparkle_up", 1f, 0.7f);
                cs(l, 6000, "airhorn_double", 1f, 0.6f);
                cs(l, 6200, "magic_chime", 1f, 0.7f);
                cs(l, 6600, "star_twinkle", 1f, 0.7f);
                cs(l, 6800, "jackpot", 1f, 0.8f);
                cs(l, 6800, "gong", 1f, 0.6f);
                cs(l, 7200, "cheer_short", 1.1f, 0.7f);
                cs(l, 7600, "slot_bell", 1f, 0.6f);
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
            default -> { // $1T THE BLACK HOLE
                // 0 - 1.5 s: anomaly detected
                for (int i = 0; i < 3; i++) cs(l, i * 600L, "sonar", 1f - i * 0.05f, 0.6f);
                cs(l, 0, "static", 1f, 0.4f);
                vn(l, 0, "block.beacon.ambient", 0.5f, 0.5f);
                cs(l, 300, "bh_hum", 1f, 0.7f);
                // heartbeat that speeds up (matches the red pulse on screen)
                for (long bt0 : BH_BEATS) {
                    cs(l, bt0, "heartbeat", 1f, 0.8f);
                    vn(l, bt0 + 20, "entity.warden.heartbeat", 0.7f, 0.6f);
                }
                // 1.5 - 4 s: the hole forms, stars + gold get pulled in
                cs(l, 1500, "warp_whine", 1f, 0.7f);
                cs(l, 1500, "rumble_long", 1f, 0.6f);
                vn(l, 1500, "block.portal.ambient", 0.5f, 0.7f);
                vn(l, 1600, "block.end_portal.spawn", 0.6f, 0.7f);
                cs(l, 1800, "chirp", 1f, 0.7f);
                cs(l, 2200, "whispers", 1f, 0.6f);
                for (int i = 0; i < 12; i++) {
                    cs(l, 1800 + i * 300L, "coin", 0.5f, 0.3f);
                    if (i % 2 == 0) cs(l, 1850 + i * 300L, "whoosh", 0.6f, 0.3f);
                }
                // 4 - 6.5 s: the face is stretched and dragged in
                cs(l, 4000, "stretch", 1f, 0.9f);
                cs(l, 4000, "slowtick", 1f, 0.6f);
                cs(l, 4300, "riser", 1f, 0.8f);
                cs(l, 4500, "warp_whine", 1f, 0.6f);
                cs(l, 4500, "bh_hum", 0.7f, 0.9f);
                cs(l, 4500, "rumble_long", 1f, 0.7f);
                cs(l, 4800, "choir", 0.6f, 0.6f);
                vn(l, 4300, "entity.ender_dragon.growl", 0.5f, 0.6f);
                for (int i = 0; i < 5; i++) vn(l, 4000 + i * 500L, "entity.enderman.teleport", 0.5f, 0.6f);
                cs(l, 5500, "whoosh_long", 0.5f, 0.6f);
                // swallowed
                cs(l, 6500, "swallow", 1f, 1f);
                cs(l, 6500, "impact_hit", 0.5f, 0.6f);
                // 7.5 s: BIG BANG
                cs(l, 7480, "crack_ring", 1f, 0.8f);
                cs(l, 7500, "bigbang", 1f, 1f);
                cs(l, 7500, "boom", 1f, 1f);
                cs(l, 7500, "impact_hit", 1f, 1f);
                cs(l, 7500, "kick", 1f, 1f);
                cs(l, 7500, "cymbal", 1f, 0.8f);
                cs(l, 7500, "jet_beam", 1f, 0.8f);
                cs(l, 7500, "whoosh_long", 0.7f, 0.7f);
                vn(l, 7500, "entity.wither.spawn", 0.6f, 1f);
                vn(l, 7500, "entity.ender_dragon.death", 1f, 1f);
                vn(l, 7500, "entity.generic.explode", 0.5f, 1f);
                vn(l, 7550, "entity.generic.explode", 0.6f, 1f);
                vn(l, 7500, "entity.lightning_bolt.thunder", 1f, 1f);
                vn(l, 7600, "item.totem.use", 1f, 0.9f);
                vn(l, 7600, "ui.toast.challenge_complete", 1f, 0.9f);
                vn(l, 7600, "entity.player.levelup", 1f, 0.9f);
                cs(l, 7500, "choir", 1f, 0.8f);
                cs(l, 7700, "tada", 1f, 0.9f);
                cs(l, 7700, "royal_fanfare", 1f, 0.9f);
                cs(l, 7900, "crowd", 1f, 0.9f);
                cs(l, 8000, "cheer_short", 1f, 0.8f);
                vn(l, 8000, "entity.villager.celebrate", 1f, 0.8f);
                for (int i = 0; i < 6; i++) {
                    vn(l, 7800 + i * 350L, "entity.firework_rocket.large_blast", 0.8f + 0.08f * i, 0.8f);
                    if (i < 4) cs(l, 7800 + i * 350L, "firework_boom", 1f, 0.7f);
                }
                for (int i = 0; i < 5; i++) cs(l, 7600 + i * 400L, "zap", 1f - 0.05f * i, 0.5f);
                for (int i = 0; i < 4; i++) cs(l, 7600 + i * 800L, "coin_cascade", 1f - 0.05f * i, 0.8f);
                cs(l, 8200, "sparkle_up", 1f, 0.7f);
                cs(l, 8200, "gong", 1f, 0.8f);
                cs(l, 8600, "magic_chime", 1f, 0.7f);
                cs(l, 8800, "airhorn_double", 1f, 0.7f);
                cs(l, 9000, "sparkle_up", 1.1f, 0.7f);
                cs(l, 9000, "bell_toll", 1f, 0.8f);
                cs(l, 9200, "star_twinkle", 1f, 0.7f);
                cs(l, 9600, "jackpot", 1f, 0.8f);
                cs(l, 10600, "slot_bell", 1f, 0.6f);
            }
        }
        l.sort(Comparator.comparingLong(Cue::at));
        return l.toArray(new Cue[0]);
    }

    // ================================================================ render

    private static void render(GuiGraphicsExtractor g) {
        if (active != null) renderShow(g, active);
        GambleGames.renderActive(g);
        renderToasts(g);
    }

    static void renderShow(GuiGraphicsExtractor g, Show s) {
        Minecraft mc = Minecraft.getInstance();
        long dur = DURATION[s.level];
        double t = System.currentTimeMillis() - s.start;
        if (t < 0 || t >= dur) return;

        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        Font font = mc.font;
        int lv = s.level;
        double fade = Math.max(0.0, Math.min(1.0, Math.min(t / 350.0, (dur - t) / 600.0)));
        int accent = lv == 4 ? (t < 7500 ? 0xFF9A3C : hsv((float) ((t / 1500.0) % 1.0), 0.55f, 1f)) : COLOR[lv];

        g.fill(0, 0, w, h, argb(0x0B0616, (lv == 3 ? 0.50 : 0.60) * fade));

        switch (lv) {
            case 0 -> sceneWheel(g, font, w, h, t, fade, accent, s);
            case 1 -> sceneRocket(g, font, w, h, t, fade, s);
            case 2 -> sceneSlots(g, font, w, h, t, fade, accent, s);
            case 3 -> sceneMeteor(g, font, w, h, t, fade, s);
            case 5 -> sceneVault(g, font, w, h, t, fade, s);
            default -> sceneBlackHole(g, font, w, h, t, fade, s);
        }

        // small shake at the start of the two biggest levels
        double shakeX = 0, shakeY = 0;
        double sk = 0;
        if (lv == 4 && t >= 7500 && t < 8500) sk = (1 - (t - 7500) / 1000.0) * 4;
        else if (lv == 4 && t >= 6000 && t < 7500) sk = 0.6 + (t - 6000) / 1500.0 * 1.8;
        else if (lv == 3 && t >= 2400 && t < 3300) sk = (1 - (t - 2400) / 900.0) * 3;
        if (sk > 0) {
            shakeX = Math.sin(t / 37.0) * sk;
            shakeY = Math.cos(t / 41.0) * sk;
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

    // ------------------------------------------------ level 1: $1B  TO THE MOON  (two screens)
    // SCREEN 1: launch pad - preparing, countdown, ignition, huge smoke, blast off through the sky into space
    // (shutter closes -> mission card -> shutter opens)
    // SCREEN 2: the flight to the Moon, retro burn, landing, flag, fireworks
    private static final double TI = 2500.0;        // engines ignite
    private static final double TL = 3400.0;        // liftoff
    private static final double SH_CLOSE = 5700.0;  // shutter starts closing
    private static final double SH_CLOSED = 6200.0;
    private static final double SH_OPEN = 6800.0;   // shutter starts opening
    private static final double SH_DONE = 7300.0;
    private static final double A2 = 6800.0;        // screen 2 starts here
    private static final double FLIGHT = 4800.0;    // screen 2: time to reach the Moon

    static double smooth(double x) {
        double c = clamp01(x);
        return c * c * (3 - 2 * c);
    }

    static double easeInOut(double x) {
        double c = clamp01(x);
        return c < 0.5 ? 2 * c * c : 1 - Math.pow(-2 * c + 2, 2) / 2;
    }

    static int lerpRgb(int a, int b, double f) {
        double k = clamp01(f);
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) (ar + (br - ar) * k) << 16) | ((int) (ag + (bg - ag) * k) << 8) | (int) (ab + (bb - ab) * k);
    }

    /** Soft smoke puff: a circle drawn in thick rows so big clouds stay cheap. */
    private static void puff(GuiGraphicsExtractor g, double cx, double cy, double r, int rgb, double alpha) {
        if (r < 1 || alpha <= 0.01) return;
        int ri = (int) r;
        int stride = Math.max(1, ri / 10);
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        for (int dy = -ri; dy <= ri; dy += stride) {
            int rowY = (int) cy + dy;
            if (rowY + stride < 0 || rowY >= screenH) continue;
            double half = Math.sqrt(Math.max(0, r * r - (double) dy * dy));
            g.fill((int) (cx - half), rowY, (int) (cx + half) + 1, rowY + stride, argb(rgb, alpha));
        }
    }

    private static void sceneRocket(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        if (t < SH_CLOSED) sceneLaunch(g, font, w, h, t, fade, s);
        else if (t >= A2) sceneMoon(g, font, w, h, t - A2, fade, s);
        shutter(g, font, w, h, t, fade);
    }

    // ================================================================ SCREEN 1: the launch pad
    private static void sceneLaunch(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        int u = Math.max(3, h / 90);
        double sc = h / 360.0;
        double gy = h * 0.86;
        double px = w * 0.5;
        double y0 = gy - 11 * u;                  // rocket center while it sits on the pad
        double acc = h * 0.55;
        double cap = h * 0.46;                    // the rocket stops climbing on screen here; the camera follows it
        double tl = (t - TL) / 1000.0;
        double alt = tl > 0 ? 0.5 * acc * tl * tl : 0;
        double extra = tl > 1.9 ? (tl - 1.9) * (tl - 1.9) * h * 1.6 : 0;
        double cam = Math.max(0, alt - cap);
        double ry = y0 - Math.min(alt, cap) - extra;
        double altitude = clamp01(cam / (h * 1.5));    // 0 = ground ... 1 = space

        double shk = 0;
        if (t >= TI) shk = u * (0.15 + 0.5 * clamp01((t - TI) / (TL - TI))) * (1 - clamp01((t - TL - 1200) / 1000.0));
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) (Math.sin(t * 1.3) * shk), (float) (Math.cos(t * 1.7) * shk));

        // ---- sky: dawn at the horizon, deep blue above, black in space
        int bands = 28;
        for (int i = 0; i < bands; i++) {
            double yc = (i + 0.5) * h / bands;
            double f = clamp01(1 - ((gy + cam) - yc) / (h * 0.95));
            int c = lerpRgb(lerpRgb(0x16275F, 0xFF8A50, f * f), 0x02030A, Math.pow(altitude, 0.7));
            int y1 = i == 0 ? -20 : (int) (h * i / (double) bands);
            int y2 = i == bands - 1 ? h + 20 : (int) (h * (i + 1) / (double) bands) + 1;
            g.fill(-20, y1, w + 20, y2, argb(c, fade));
        }
        if (altitude > 0.3) {
            Random rs = new Random(s.seed + 61);
            for (int i = 0; i < 90; i++) {
                int sx = (int) (rs.nextDouble() * w);
                int sy = (int) (rs.nextDouble() * h * 0.9);
                double tw = 0.5 + 0.5 * Math.sin(t / 220.0 + i);
                g.fill(sx, sy, sx + 2, sy + 2, argb(0xFFFFFF, fade * clamp01((altitude - 0.3) / 0.5) * (0.4 + 0.6 * tw)));
            }
        }
        double sunY = gy + cam - h * 0.06;
        if (sunY < h + 40 && altitude < 0.8) {
            double sa = fade * (1 - clamp01(altitude / 0.6));
            disc(g, w * 0.78, sunY, u * 14, 0xFFB060, sa * 0.12);
            disc(g, w * 0.78, sunY, u * 9, 0xFFD27A, sa * 0.25);
            disc(g, w * 0.78, sunY, u * 5, 0xFFF0C0, sa);
        }
        double hy = gy + cam;
        if (hy < h + 40) {
            Random rm = new Random(s.seed + 62);
            for (int i = 0; i < 12; i++) {
                double mx = (i + rm.nextDouble() * 0.6) * w / 11.0;
                int mh = (int) (h * (0.05 + 0.08 * rm.nextDouble()));
                int mw = (int) (w * (0.08 + 0.07 * rm.nextDouble()));
                for (int r2 = 0; r2 < mh; r2 += 3) {
                    int half = mw * (mh - r2) / mh / 2;
                    g.fill((int) mx - half, (int) hy - r2 - 3, (int) mx + half, (int) hy - r2, argb(0x2A2438, fade * 0.9));
                }
            }
        }
        // clouds streak past as it speeds up
        if (altitude < 0.8) {
            Random rc = new Random(s.seed + 63);
            double streak = u * (1.4 + 2.5 * clamp01(tl / 1.5));
            for (int i = 0; i < 9; i++) {
                double cwx = rc.nextDouble() * w;
                double above = h * (0.12 + 0.85 * rc.nextDouble());
                double pf = 0.6 + 0.4 * rc.nextDouble();
                double cyy = gy - above + cam * pf;
                double ca = fade * (1 - altitude * 1.3) * 0.5;
                for (int k = 0; k < 4; k++) {
                    double rx = u * (6 + rc.nextDouble() * 4);
                    if (ca > 0.01) ellipse(g, cwx + (k - 1.5) * u * 4, cyy + (k % 2) * u, rx, streak, 0xFFFFFF, ca);
                }
            }
        }

        // ---- ground, concrete pad, flame trench, launch tower
        double gyS = gy + cam;
        if (gyS < h + 40) {
            g.fill(-20, (int) gyS, w + 20, h + 20, argb(0x24301F, fade));
            g.fill(-20, (int) gyS, w + 20, (int) gyS + u, argb(0x3F5A32, fade));
            g.fill((int) (px - 13 * u), (int) gyS, (int) (px + 13 * u), (int) gyS + 5 * u, argb(0x7A7E88, fade));
            g.fill((int) (px - 13 * u), (int) gyS, (int) (px + 13 * u), (int) gyS + 2, argb(0xA8ACB6, fade));
            g.fill((int) (px - 4 * u), (int) gyS + 2, (int) (px + 4 * u), (int) gyS + 5 * u, argb(0x15161B, fade));
            int steel = 0x9AA0AC;
            int tx = (int) (px - 16 * u);
            int th = 28 * u;
            g.fill(tx, (int) gyS - th, tx + u, (int) gyS, argb(steel, fade));
            g.fill(tx + 4 * u, (int) gyS - th, tx + 5 * u, (int) gyS, argb(steel, fade));
            for (int yy = 0; yy < th - 3 * u; yy += 3 * u) {
                g.fill(tx, (int) gyS - yy - u, tx + 5 * u, (int) gyS - yy, argb(steel, fade));
                boolean dirR = (yy / (3 * u)) % 2 == 0;
                for (int k = 0; k < 3; k++) {
                    int bx = tx + u + (dirR ? k : 2 - k) * u;
                    g.fill(bx, (int) gyS - yy - (k + 2) * u, bx + u, (int) gyS - yy - (k + 1) * u, argb(0x7C828E, fade));
                }
            }
            if (((int) (t / 300.0)) % 2 == 0) g.fill(tx + u, (int) gyS - th - u, tx + 4 * u, (int) gyS - th, argb(0xFF3030, fade));
            // swing arms that hold the rocket until just before ignition
            double armProg = clamp01((t - 2000) / 350.0);
            int armLen = (int) (6 * u * (1 - armProg));
            if (armLen > 0) {
                for (int hh : new int[]{8 * u, 3 * u}) {
                    int ay = (int) (y0 + cam) - hh;
                    g.fill(tx + 5 * u, ay, tx + 5 * u + armLen, ay + u, argb(0xB8BEC8, fade));
                }
            }
        }

        // ---- fuel vapor venting while it waits
        if (t >= 600 && t < TL + 600) {
            for (int k = 0; k < 30; k++) {
                double age = t - (600 + k * 150.0);
                if (age < 0 || age > 1700) continue;
                int dir = (k % 2 == 0) ? 1 : -1;
                double vx = px + dir * (5 * u + age / 1000.0 * 4 * u);
                double vy = y0 + cam - (4 + (k % 4) * 3) * u - age / 1000.0 * 3 * u;
                puff(g, vx, vy, u * (0.8 + age / 600.0), 0xFFFFFF, fade * 0.5 * (1 - age / 1700.0));
            }
        }

        // ---- ignition sparks + glow on the pad
        if (t >= TI && t < TL + 800) {
            Random rk = new Random(s.seed + 64);
            for (int i = 0; i < 28; i++) {
                double tt = (t - (TI + i * 35.0)) / 1000.0;
                double dir = rk.nextBoolean() ? 1 : -1;
                double ang = 0.2 + rk.nextDouble() * 1.0;
                double v = (120 + rk.nextDouble() * 240) * sc;
                if (tt < 0 || tt > 1.2) continue;
                double sxp = px + dir * Math.cos(ang) * v * tt;
                double syp = gy + cam - u - Math.sin(ang) * v * tt + 0.5 * 500 * sc * tt * tt;
                if (syp > gy + cam) continue;
                g.fill((int) sxp, (int) syp, (int) sxp + 3, (int) syp + 3, argb(i % 2 == 0 ? 0xFFE060 : 0xFF8A1A, fade * (1 - tt / 1.2)));
            }
        }
        if (t >= TI && alt < 3 * u + 1) {
            ellipse(g, px, gy + cam, u * 14, u * 3, 0xFF8A1A, fade * (0.30 + 0.15 * Math.sin(t / 60.0)));
        }

        // ---- HUGE smoke: billows along the ground, then trails up behind the rocket
        for (int k = 0; k < 46; k++) {
            double te = TI + k * 70.0;
            double age = t - te;
            if (age < 0 || age > 3800) continue;
            int dir = (k % 2 == 0) ? 1 : -1;
            double x;
            double y;
            double rad;
            if (te < TL) {
                double spread = age * 0.10 * sc * (0.6 + 0.4 * ((k % 5) / 4.0));
                x = px + dir * (3 * u + spread);
                y = gy + cam - u * (1.5 + age * 0.0016) - u * (k % 3);
                rad = Math.min(u * 20, u * (2.5 + age / 90.0));
            } else {
                double tte = (te - TL) / 1000.0;
                double wAlt = 0.5 * acc * tte * tte + (tte > 1.9 ? (tte - 1.9) * (tte - 1.9) * h * 1.6 : 0);
                x = px + Math.sin(k * 1.7) * u * 1.5 + dir * age * 0.012 * sc * 4;
                y = (y0 + 11 * u) - wAlt + cam;
                rad = Math.min(u * 14, u * (1.5 + age / 140.0));
            }
            int col = age < 350 ? 0xFFC27A : (age < 1200 ? 0xF2F2F6 : 0xBDBDC8);
            puff(g, x, y, rad, col, fade * 0.75 * Math.pow(1 - age / 3800.0, 1.3));
        }

        // ---- the two side boosters fall away
        double tSep = TL + 1400;
        if (t >= tSep && t < tSep + 1800) {
            double wa = 0.5 * acc * 1.4 * 1.4;
            double bt2 = (t - tSep) / 1000.0;
            for (int side = -1; side <= 1; side += 2) {
                double bx = px + side * (7 * u + 10 * u * bt2);
                double by = y0 - wa + cam + 2 * u * bt2 + 0.5 * 40 * u * bt2 * bt2;
                g.fill((int) (bx - u), (int) (by - 4 * u), (int) (bx + u), (int) (by + 10 * u), argb(0xE53935, fade));
                g.fill((int) (bx - u), (int) by, (int) (bx + u), (int) (by + u), argb(0xFFFFFF, fade));
                if (bt2 < 0.3) g.fill((int) (bx - u / 2), (int) (by + 10 * u), (int) (bx + u / 2), (int) (by + 14 * u), argb(0xFF8A1A, fade));
            }
        }

        // ---- the rocket, payer's face in the porthole
        double flame = t < TI ? 0.0 : (t < TL ? 0.3 + 0.7 * clamp01((t - TI) / (TL - TI)) * 0.6 : 1.0 + 0.6 * clamp01(tl));
        if (ry > -22 * u) {
            drawRocket(g, font, s.player, (int) px, (int) ry, u, t, fade, t < tSep, flame, false);
        }

        // ---- text
        if (fade > 0.05) {
            if (t >= 300 && t < 2800) {
                int n = 5 - (int) ((t - 300) / 500.0);
                float cs2 = (float) (6 - 1.5 * (((t - 300) % 500.0) / 500.0));
                centered(g, font, "T-" + n, w * 0.82, h * 0.70, cs2, argb(n <= 2 ? 0xFF6A00 : 0xFFFFFF, fade));
            }
            String msg = t < TI ? "PREPARING FOR LAUNCH" : (t < TL ? "IGNITION!" : (t < 5000 ? "LIFTOFF!" : "ENTERING SPACE..."));
            boolean flash = ((int) (t / 150.0)) % 2 == 0;
            centered(g, font, msg, w * 0.5, h * 0.94, 2.6f, argb((t >= TI && t < TL + 1000 && !flash) ? 0xFF8A1A : 0xFFFFFF, fade));
        }
        m.popMatrix();
    }

    // ================================================================ the shutter between the two screens
    private static void shutter(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade) {
        if (t < SH_CLOSE || t >= SH_DONE) return;
        double p;
        if (t < SH_CLOSED) p = easeInOut((t - SH_CLOSE) / (SH_CLOSED - SH_CLOSE));
        else if (t < SH_OPEN) p = 1;
        else p = 1 - easeInOut((t - SH_OPEN) / (SH_DONE - SH_OPEN));
        int half = (int) (h * 0.5 * p) + (p > 0.99 ? 2 : 0);
        g.fill(-20, -20, w + 20, half, argb(0x06080F, fade));
        g.fill(-20, h - half, w + 20, h + 20, argb(0x06080F, fade));
        if (p > 0.01 && p < 0.99) {
            g.fill(-20, half - 2, w + 20, half, argb(0x5AD8FF, fade));
            g.fill(-20, h - half, w + 20, h - half + 2, argb(0x5AD8FF, fade));
        }
        if (p > 0.98 && fade > 0.05) {
            // mission-control card: blueprint grid, Earth -> Moon trajectory, mission clock
            for (int x = 0; x < w; x += 24) g.fill(x, 0, x + 1, h, argb(0x5AD8FF, fade * 0.06));
            for (int y = 0; y < h; y += 24) g.fill(0, y, w, y + 1, argb(0x5AD8FF, fade * 0.06));
            double pr = clamp01((t - SH_CLOSED) / (SH_OPEN - SH_CLOSED));
            double ex = w * 0.25, mx = w * 0.75, by = h * 0.80;
            double ctrlX = w * 0.5, ctrlY = h * 0.60;
            disc(g, ex, by, h * 0.045, 0x1E5AA8, fade);
            disc(g, ex - h * 0.01, by - h * 0.01, h * 0.02, 0x2E8B3F, fade);
            disc(g, mx, by, h * 0.03, 0xD8D8DE, fade);
            double hx = ex, hy2 = by;
            for (int i = 0; i <= 40; i++) {
                double q = i / 40.0;
                if (q > pr) break;
                double ax = (1 - q) * (1 - q) * ex + 2 * (1 - q) * q * ctrlX + q * q * mx;
                double ay = (1 - q) * (1 - q) * by + 2 * (1 - q) * q * ctrlY + q * q * by;
                g.fill((int) ax, (int) ay, (int) ax + 3, (int) ay + 3, argb(i % 2 == 0 ? 0x5AD8FF : 0xFFFFFF, fade));
                hx = ax;
                hy2 = ay;
            }
            g.fill((int) hx - 1, (int) hy2 - 3, (int) hx + 3, (int) hy2 + 4, argb(0xFFFFFF, fade));
            g.fill((int) hx - 1, (int) hy2 - 6, (int) hx + 3, (int) hy2 - 3, argb(0xE53935, fade));
            centered(g, font, "TRANSLUNAR INJECTION", w * 0.5, h * 0.57, 2.4f, argb(0x5AD8FF, fade));
            if (((int) (t / 200.0)) % 2 == 0) centered(g, font, "LEAVING EARTH ORBIT...", w * 0.5, h * 0.65, 1.9f, argb(0xFFD700, fade));
            int secs = (int) (pr * 72 * 3600);
            String clock = String.format(Locale.ROOT, "T+ %02d:%02d:%02d", secs / 3600, (secs / 60) % 60, secs % 60);
            centered(g, font, clock, w * 0.5, h * 0.93, 2.6f, argb(0xFFFFFF, fade));
        }
    }

    // ================================================================ SCREEN 2: flight to the Moon and landing
    /** Rocket center + rotation along the arc from Earth to the Moon. returns {x, y, rotation, progress}. */
    private static double[] rocketPos(double t, int w, int h, int u, double moonTopY) {
        double s = smooth(t / FLIGHT);
        double p0x = w * 0.12, p0y = h * 1.10;
        double p1x = w * 0.14, p1y = -h * 0.10;
        double p2x = w * 0.84, p2y = -h * 0.08;
        double p3x = w * 0.84, p3y = moonTopY - 11 * u;
        double o = 1 - s;
        double x = o * o * o * p0x + 3 * o * o * s * p1x + 3 * o * s * s * p2x + s * s * s * p3x;
        double y = o * o * o * p0y + 3 * o * o * s * p1y + 3 * o * s * s * p2y + s * s * s * p3y;
        double dx = 3 * (o * o * (p1x - p0x) + 2 * o * s * (p2x - p1x) + s * s * (p3x - p2x));
        double dy = 3 * (o * o * (p1y - p0y) + 2 * o * s * (p2y - p1y) + s * s * (p3y - p2y));
        double rot = Math.atan2(dy, dx) + Math.PI / 2;
        rot *= (1 - smooth((s - 0.5) / 0.4)); // flip back upright for the landing
        return new double[]{x, y, rot, s};
    }

    private static void sceneMoon(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        int u = Math.max(3, h / 90);
        double mr = Math.min(h * 0.20, w * 0.12);
        double mcx = w * 0.84, mcy = h * 0.70;
        double moonTop = mcy - mr;
        double flightP = clamp01(t / FLIGHT);
        double warp = Math.sin(Math.PI * flightP);

        g.fill(-20, -20, w + 20, h + 20, argb(0x02030A, fade));

        // ---- starfield (drifts faster mid-flight)
        Random rs = new Random(s.seed + 1);
        for (int i = 0; i < 110; i++) {
            double x0 = rs.nextDouble();
            double y0 = rs.nextDouble() * 0.85;
            double depth = 0.3 + rs.nextDouble() * 0.7;
            double ph = rs.nextDouble() * 6.28;
            double offset = depth * (0.01 * t / 1000.0 + 0.35 * smooth(flightP));
            double xx = ((x0 - offset) % 1.0 + 1.0) % 1.0;
            double tw = 0.5 + 0.5 * Math.sin(t / 250.0 + ph);
            int sz = depth > 0.8 ? 2 : 1;
            g.fill((int) (xx * w), (int) (y0 * h), (int) (xx * w) + sz, (int) (y0 * h) + sz,
                argb(0xFFFFFF, fade * (0.35 + 0.65 * tw) * depth));
        }
        if (warp > 0.05) {
            Random rl = new Random(s.seed + 2);
            for (int i = 0; i < 26; i++) {
                double y0 = rl.nextDouble() * h;
                double sp = 0.6 + rl.nextDouble() * 1.4;
                double ph = rl.nextDouble();
                double xx = ((ph - t / 1000.0 * sp * 0.9) % 1.0 + 1.0) % 1.0;
                int len = (int) (warp * (20 + 60 * rl.nextDouble()) * sp);
                g.fill((int) (xx * w), (int) y0, (int) (xx * w) + len, (int) y0 + 1, argb(0xBFD8FF, fade * 0.35 * warp));
            }
        }
        double[] shoot = {500, 1700, 3100};
        for (int i = 0; i < 3; i++) {
            double tt = (t - shoot[i]) / 600.0;
            if (tt < 0 || tt > 1) continue;
            double hx = w * (0.9 - 0.5 * tt - 0.1 * i);
            double hy = h * (0.10 + 0.12 * i) + tt * h * 0.25;
            for (int j = 0; j < 14; j++) {
                g.fill((int) (hx + j * 3), (int) (hy - j * 1.6), (int) (hx + j * 3) + 2, (int) (hy - j * 1.6) + 2,
                    argb(0xFFFFFF, fade * (1 - j / 14.0) * (1 - tt * 0.5)));
            }
        }

        // ---- the Moon (grows as we approach)
        double appr = 0.5 + 0.5 * (1 - Math.pow(1 - clamp01(t / FLIGHT), 2));
        double rm = mr * appr;
        disc(g, mcx, mcy, rm * 1.18, 0xBFD0FF, fade * 0.10);
        disc(g, mcx, mcy, rm * 1.08, 0xBFD0FF, fade * 0.12);
        disc(g, mcx, mcy, rm, 0xCFCFD6, fade);
        disc(g, mcx - rm * 0.06, mcy - rm * 0.06, rm * 0.92, 0xE6E6EB, fade);
        double[][] craters = {{-0.35, -0.2, 0.18}, {0.3, 0.25, 0.12}, {0.05, -0.5, 0.10}, {-0.2, 0.45, 0.14}, {0.55, -0.15, 0.08}, {-0.6, 0.15, 0.09}};
        for (double[] cr : craters) {
            disc(g, mcx + cr[0] * rm, mcy + cr[1] * rm, cr[2] * rm, 0xB4B4BC, fade);
            disc(g, mcx + cr[0] * rm - cr[2] * rm * 0.15, mcy + cr[1] * rm - cr[2] * rm * 0.15, cr[2] * rm * 0.75, 0xC8C8CF, fade);
        }

        // ---- Earth, just left behind, sinking away
        double ex = w * 0.14;
        double er = h * 0.50;
        double ey = h * 1.12 + h * 0.55 * smooth(t / 4000.0);
        disc(g, ex, ey, er * 1.06, 0x6AA8FF, fade * 0.25);
        disc(g, ex, ey, er, 0x1E5AA8, fade);
        Random re = new Random(s.seed + 3);
        for (int i = 0; i < 16; i++) {
            double a = -Math.PI / 2 + (re.nextDouble() - 0.5) * 1.6;
            double rr = er * (0.45 + re.nextDouble() * 0.5);
            disc(g, ex + Math.cos(a) * rr, ey + Math.sin(a) * rr, er * (0.04 + re.nextDouble() * 0.07), 0x2E8B3F, fade);
        }
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + (re.nextDouble() - 0.5) * 1.8;
            double rr = er * (0.4 + re.nextDouble() * 0.55);
            disc(g, ex + Math.cos(a) * rr, ey + Math.sin(a) * rr, er * (0.03 + re.nextDouble() * 0.05), 0xFFFFFF, fade * 0.45);
        }

        // ---- asteroids drifting past
        double[] astT = {900, 1800, 2600};
        for (int i = 0; i < 3; i++) {
            double tt = (t - astT[i]) / 2600.0;
            if (tt < 0 || tt > 1) continue;
            double ax = w * (1.05 - 0.75 * tt);
            double ay = h * (0.20 + 0.18 * i) + tt * h * 0.30 * (i % 2 == 0 ? 1 : -0.3);
            double ar = u * (2.5 + i * 0.7);
            for (int j = 1; j <= 6; j++) {
                g.fill((int) (ax + j * ar * 0.6), (int) (ay - j * ar * 0.15), (int) (ax + j * ar * 0.6) + 3, (int) (ay - j * ar * 0.15) + 2,
                    argb(0xB0A090, fade * 0.3 * (1 - j / 7.0)));
            }
            disc(g, ax, ay, ar, 0x6B6258, fade);
            disc(g, ax - ar * 0.15, ay - ar * 0.15, ar * 0.8, 0x857A6E, fade);
            disc(g, ax + ar * 0.3, ay + ar * 0.2, ar * 0.25, 0x4F483F, fade);
        }

        double[] pos = rocketPos(t, w, h, u, moonTop);

        // ---- smoke trail following the rocket's path
        if (t < FLIGHT + 300) {
            for (int j = 1; j <= 14; j++) {
                double[] pj = rocketPos(Math.max(0, t - j * 55.0), w, h, u, moonTop);
                double nx = pj[0] - 12 * u * Math.sin(pj[2]);
                double ny = pj[1] + 12 * u * Math.cos(pj[2]);
                disc(g, nx, ny, u * (0.8 + j * 0.28), 0xD8D8E0, fade * 0.45 * (1 - j / 15.0));
            }
        }

        // ---- the rocket (tilts along its path), payer's face in the porthole
        double flameScale = t < FLIGHT ? 1.0 : Math.max(0.0, 1 - (t - FLIGHT) / 250.0);
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) pos[0], (float) pos[1]);
        m.rotate((float) pos[2]);
        drawRocket(g, font, s.player, 0, 0, u, t, fade, false, flameScale, t >= FLIGHT);
        m.popMatrix();

        // ---- touchdown: dust puffs rolling across the surface
        if (t >= FLIGHT && t < FLIGHT + 1400) {
            double tt = (t - FLIGHT) / 1400.0;
            for (int i = 0; i < 18; i++) {
                int dir = (i % 2 == 0) ? 1 : -1;
                int k = i / 2;
                double dx = dir * (k * 3.2 * u * tt + 4 * u);
                double sy = mcy - Math.sqrt(Math.max(0, mr * mr - dx * dx));
                disc(g, mcx + dx, sy - u * (0.5 + tt * 2), u * (1 + 2.5 * tt), 0xCFCFD6, fade * (1 - tt) * 0.6);
            }
        }

        // ---- planting the flag (shows the amount)
        if (t >= FLIGHT + 600) {
            double dxF = 11 * u;
            double sy = mcy - Math.sqrt(Math.max(0, mr * mr - dxF * dxF));
            double fxp = mcx + dxF;
            double ph = (1 - Math.pow(1 - clamp01((t - FLIGHT - 600) / 600.0), 3)) * 14 * u;
            int pt = Math.max(1, u / 3);
            g.fill((int) fxp - pt, (int) (sy - ph), (int) fxp + pt, (int) sy, argb(0xDDDDDD, fade));
            double wf = clamp01((t - FLIGHT - 1100) / 500.0);
            if (wf > 0.02) {
                int fw = (int) (9 * u * wf);
                int fy = (int) (sy - 14 * u);
                g.fill((int) fxp + pt, fy, (int) fxp + pt + fw, fy + 6 * u, argb(0xB8860B, fade));
                g.fill((int) fxp + pt + 1, fy + 1, (int) fxp + pt + Math.max(2, fw - 1), fy + 6 * u - 1, argb(0xFFD700, fade));
                if (wf > 0.9) {
                    centered(g, font, PayParser.format(s.amount), fxp + pt + fw / 2.0, fy + 3 * u, 1.6f, argb(0x222222, fade));
                }
            }
        }

        // ---- fireworks over the Moon after landing
        for (int k = 0; k < 4; k++) {
            double bt = t - (FLIGHT + 100 + k * 600.0);
            if (bt < 0 || bt >= 1100) continue;
            Random r = new Random(s.seed + k * 31L);
            double bx = w * (0.45 + 0.50 * r.nextDouble());
            double by = h * (0.15 + 0.35 * r.nextDouble());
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

        // ---- text
        if (fade > 0.05) {
            if (t >= 600 && t < FLIGHT) {
                centered(g, font, "TO THE MOON!", w * 0.5, h * 0.92, (float) (2.8 + Math.sin(t / 130.0) * 0.2), argb(0xFF7A1A, fade));
            } else if (t > FLIGHT + 200) {
                boolean alt = ((int) (t / 300.0)) % 2 == 0;
                centered(g, font, "WE HAVE LANDED!", w * 0.5, h * 0.92, 2.8f, argb(alt ? 0xFFFFFF : 0xFFD700, fade));
            }
        }
    }

    private static void drawRocket(GuiGraphicsExtractor g, Font font, String player, int x, int y, int u, double t, double fade,
                                   boolean boosters, double flameScale, boolean legs) {
        // main flame
        if (flameScale > 0.01) {
            double flame = (6 + Math.sin(t / 45.0) * 1.5 + Math.sin(t / 23.0)) * u * flameScale;
            g.fill(x - 2 * u, y + 11 * u, x + 2 * u, y + 11 * u + (int) flame, argb(0xFF8A1A, fade));
            g.fill(x - u, y + 11 * u, x + u, y + 11 * u + (int) (flame * 0.6), argb(0xFFE060, fade));
        }
        // side boosters (until they separate)
        if (boosters) {
            for (int side = -1; side <= 1; side += 2) {
                int bx = x + side * 7 * u;
                g.fill(bx - u, y - 4 * u, bx + u, y + 10 * u, argb(0xE53935, fade));
                g.fill(bx - u, y, bx + u, y + u, argb(0xFFFFFF, fade));
                g.fill(bx - u / 2, y - 6 * u, bx + u / 2, y - 4 * u, argb(0xE53935, fade));
                if (flameScale > 0.01) g.fill(bx - u / 2, y + 10 * u, bx + u / 2, y + 10 * u + (int) (4 * u * flameScale), argb(0xFF8A1A, fade));
            }
        }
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
        // landing legs
        if (legs) {
            for (int side = -1; side <= 1; side += 2) {
                for (int j = 0; j < 3; j++) {
                    int x0 = x + side * (5 * u + j * u);
                    int x1 = x0 + side * u;
                    g.fill(Math.min(x0, x1), y + (8 + j) * u, Math.max(x0, x1), y + (9 + j) * u, argb(0x9AA0AA, fade));
                }
                g.fill(x + side * 8 * u - 2 * u, y + 10 * u, x + side * 8 * u + 2 * u, y + 11 * u, argb(0x9AA0AA, fade));
            }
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

    // ------------------------------------------------ level 3: $100B  GOLD METEOR STRIKE
    // alarm + target -> flaming meteor (with the payer inside) crashes in -> crater, debris, dust ->
    // golden pillar rises with the payer's face -> crown drops on it -> coin geyser, searchlights, confetti
    private static final double M_APPEAR = 800.0;
    private static final double M_IMPACT = 2400.0;
    private static final double M_PILLAR = 3400.0;
    private static final double M_CROWN = 4800.0;

    private static void sceneMeteor(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        int u = Math.max(3, h / 90);
        double sc = h / 360.0;
        double ix = w * 0.5, iy = h * 0.86;
        double it = t - M_IMPACT;

        Matrix3x2fStack m = g.pose();
        double shk = (t > M_IMPACT && t < M_IMPACT + 900) ? (1 - (t - M_IMPACT) / 900.0) * u * 1.6 : 0;
        m.pushMatrix();
        m.translate((float) (Math.sin(t * 0.9) * shk), (float) (Math.cos(t * 1.1) * shk));

        // ---- before impact: red alarm edges + landing-zone reticle
        if (t < M_IMPACT) {
            double pulse = 0.5 + 0.5 * Math.sin(t / 110.0);
            double a = fade * (0.20 + 0.18 * pulse);
            int eb = Math.max(6, w / 40);
            g.fill(0, 0, w, eb, argb(0xFF0000, a));
            g.fill(0, h - eb, w, h, argb(0xFF0000, a));
            g.fill(0, 0, eb, h, argb(0xFF0000, a));
            g.fill(w - eb, 0, w, h, argb(0xFF0000, a));
            double prog = clamp01(t / M_IMPACT);
            double rx = u * 14 * (1.4 - 0.4 * prog);
            double ry = rx * 0.3;
            double spin = t / 400.0;
            for (int i = 0; i < 40; i++) {
                double an = i * Math.PI * 2 / 40 + spin;
                g.fill((int) (ix + Math.cos(an) * rx), (int) (iy + Math.sin(an) * ry),
                    (int) (ix + Math.cos(an) * rx) + 3, (int) (iy + Math.sin(an) * ry) + 3, argb(0xFF3030, fade * (0.5 + 0.5 * pulse)));
            }
            g.fill((int) (ix - rx * 1.3), (int) iy, (int) (ix + rx * 1.3), (int) iy + 1, argb(0xFF3030, fade * 0.7));
            g.fill((int) ix, (int) (iy - ry * 1.6), (int) ix + 1, (int) (iy + ry * 1.6), argb(0xFF3030, fade * 0.7));
        }

        // ---- the meteor falls in from the top-left, growing; the payer's face is the core
        if (t >= M_APPEAR && t < M_IMPACT) {
            double p = clamp01((t - M_APPEAR) / (M_IMPACT - M_APPEAR));
            double e = p * p;
            double sx0 = -w * 0.08, sy0 = -h * 0.25;
            double ty1 = iy - u * 3;
            double mx = sx0 + (ix - sx0) * e;
            double my = sy0 + (ty1 - sy0) * e;
            double mr = u * (2 + 5 * e);
            for (int j = 1; j <= 22; j++) {
                double ej = Math.pow(Math.max(0, p - j * 0.012), 2);
                double tx = sx0 + (ix - sx0) * ej;
                double ty = sy0 + (ty1 - sy0) * ej;
                int col = j < 6 ? 0xFFE08A : (j < 13 ? 0xFF8A1A : 0xB02A10);
                disc(g, tx, ty, mr * (1 - j / 24.0) * 0.9, col, fade * (1 - j / 23.0) * 0.8);
            }
            disc(g, mx, my, mr * 1.5, 0xFF6A00, fade * 0.25);
            disc(g, mx, my, mr, 0xFF8A1A, fade);
            disc(g, mx, my, mr * 0.85, 0x3A2412, fade);
            int fs = (int) (mr * 1.3);
            face(g, font, s.player, (int) (mx - fs / 2.0), (int) (my - fs / 2.0), fs, fade, 0x3A2412);
        }

        // ---- impact
        if (t >= M_IMPACT) {
            if (it < 450) g.fill(-20, -20, w + 20, h + 20, argb(0xFFF2C0, 0.85 * (1 - it / 450.0) * fade));
            // crater with glowing lava rim
            ellipse(g, ix, iy, u * 16, u * 5, 0x3B2A1A, fade);
            ellipse(g, ix, iy, u * 13, u * 3.8, 0xFF6A00, fade * (0.6 + 0.3 * Math.sin(t / 90.0)));
            ellipse(g, ix, iy + u * 0.3, u * 11, u * 3.0, 0x120B06, fade);
            // flat shock rings rolling across the ground
            for (int k = 0; k < 3; k++) {
                double st = it - k * 250.0;
                if (st < 0 || st > 1400) continue;
                double pr = st / 1400.0;
                double rr = pr * w * 0.55;
                for (int i = 0; i < 60; i++) {
                    double an = i * Math.PI * 2 / 60;
                    g.fill((int) (ix + Math.cos(an) * rr), (int) (iy + Math.sin(an) * rr * 0.28),
                        (int) (ix + Math.cos(an) * rr) + 4, (int) (iy + Math.sin(an) * rr * 0.28) + 3, argb(0xFFE08A, (1 - pr) * fade));
                }
            }
            // dust cloud rising and spreading
            for (int i = 0; i < 9; i++) {
                double dtm = clamp01((it - i * 90.0) / 2200.0);
                if (dtm <= 0) continue;
                double wob = Math.sin(i * 2.1) * u * (2 + dtm * 8);
                disc(g, ix + wob, iy - dtm * h * 0.30 - i * u, u * (3 + dtm * (5 + i)), 0x4A3A2E, fade * (1 - dtm) * 0.7);
            }
            // flames licking out of the crater
            if (it > 300) {
                for (int i = 0; i < 14; i++) {
                    double ph = (t / 180.0 + i * 0.37) % 1.0;
                    double fx = ix + Math.sin(i * 5.7) * u * 11;
                    double fy = iy - ph * u * 10;
                    int fz = Math.max(1, (int) (u * (2.2 - 1.6 * ph)));
                    g.fill((int) fx, (int) fy, (int) fx + fz, (int) fy + fz, argb(ph < 0.4 ? 0xFFE060 : 0xFF7A1A, (1 - ph) * fade));
                }
            }
            // gold + rock debris thrown out, then resting on the ground
            Random rd = new Random(s.seed + 5);
            int[] dcol = {0xFFD700, 0xB8860B, 0x5A4A3A, 0xFF8A1A};
            for (int i = 0; i < 46; i++) {
                double dir = rd.nextBoolean() ? 1 : -1;
                double ang = -(0.35 + rd.nextDouble() * 1.1);
                double sp = (140 + rd.nextDouble() * 320) * sc;
                double tt = it / 1000.0;
                double x = ix + dir * Math.cos(ang) * sp * tt;
                double y = iy + Math.sin(ang) * sp * tt + 0.5 * 420 * sc * tt * tt;
                int sz = 3 + rd.nextInt(6);
                int col = dcol[rd.nextInt(dcol.length)];
                if (y > iy + u * 2) y = iy + u * 2 + (i % 5);
                g.fill((int) x, (int) y, (int) x + sz, (int) y + sz, argb(col, fade));
            }
        }

        // ---- searchlights sweep the sky once the pillar is rising
        if (t >= M_PILLAR) {
            for (int k = 0; k < 2; k++) {
                double bx = k == 0 ? w * 0.08 : w * 0.92;
                double ang = -Math.PI / 2 + 0.7 * Math.sin(t / 700.0 + k * 2.2);
                for (double rr = 0; rr < h * 1.1; rr += 8) {
                    int bs = (int) (3 + rr * 0.05);
                    g.fill((int) (bx + Math.cos(ang) * rr), (int) (h + Math.sin(ang) * rr),
                        (int) (bx + Math.cos(ang) * rr) + bs, (int) (h + Math.sin(ang) * rr) + bs, argb(0xFFF0B0, fade * 0.07));
                }
            }
        }

        // ---- golden pillar + payer's face + crown + light beam
        double faceTopRest = iy - h * 0.14 - h * 0.11 - 3;
        if (t >= M_PILLAR) {
            double rise = 1 - Math.pow(1 - clamp01((t - M_PILLAR) / 1000.0), 3);
            int ph = (int) (h * 0.14 * rise);
            int pw = u * 10;
            // beam of light straight up
            double beamA = fade * 0.14 * rise * (0.8 + 0.2 * Math.sin(t / 120.0));
            for (int y = 0; y < iy - ph; y += 6) {
                int bwid = (int) (u * 5 + Math.sin(y / 20.0 + t / 150.0) * 2);
                g.fill((int) ix - bwid, y, (int) ix + bwid, y + 6, argb(0xFFE08A, beamA));
            }
            // pillar body with brick lines
            g.fill((int) ix - pw / 2, (int) iy - ph, (int) ix + pw / 2, (int) iy, argb(0xB8860B, fade));
            g.fill((int) ix - pw / 2 + 2, (int) iy - ph + 2, (int) ix + pw / 2 - 2, (int) iy, argb(0xFFD700, fade));
            g.fill((int) ix - pw / 2 + 3, (int) iy - ph + 2, (int) ix - pw / 2 + 3 + u, (int) iy, argb(0xFFF3A0, fade * 0.8));
            for (int y = (int) iy - u * 3; y > iy - ph; y -= u * 3) {
                g.fill((int) ix - pw / 2 + 2, y, (int) ix + pw / 2 - 2, y + 1, argb(0xB8860B, fade));
            }
            g.fill((int) ix - pw / 2 - 3, (int) iy - ph - 4, (int) ix + pw / 2 + 3, (int) iy - ph, argb(0xB8860B, fade));
            // face on top
            double fp = easeOutBack(clamp01((t - M_PILLAR - 800) / 500.0));
            int fs = (int) (h * 0.11 * fp);
            if (fs >= 6) {
                int fx = (int) ix - fs / 2;
                int fy = (int) iy - ph - 4 - fs;
                g.fill(fx - 3, fy - 3, fx + fs + 3, fy + fs + 3, argb(0xFFD700, fade));
                face(g, font, s.player, fx, fy, fs, fade, 0x0B0616);
            }
        }
        // crown falls from the sky onto the face
        if (t >= M_CROWN) {
            int cw = (int) (h * 0.11 * 1.1);
            int ch = (int) (h * 0.11 * 0.55);
            double lt = clamp01((t - M_CROWN) / 450.0);
            double restBottom = faceTopRest - 4;
            double yb = (-ch * 2) + (restBottom + ch * 2) * lt * lt;
            if (lt >= 1) {
                double since = t - M_CROWN - 450;
                yb += Math.sin(since / 60.0) * Math.exp(-since / 150.0) * u;
            }
            drawCrown(g, (int) ix, (int) yb, cw, ch, fade);
        }

        // ---- coin geyser from the crater + confetti
        if (t >= 3600 && t < 8200) {
            Random rg = new Random(s.seed + 11);
            for (int i = 0; i < 80; i++) {
                double tt = (t - (3600 + i * 55.0)) / 1000.0;
                double ang = -Math.PI / 2 + (rg.nextDouble() - 0.5) * 1.1;
                double sp = (260 + rg.nextDouble() * 200) * sc;
                if (tt < 0 || tt > 2.6) continue;
                double x = ix + Math.cos(ang) * sp * tt;
                double y = iy + Math.sin(ang) * sp * tt + 0.5 * 420 * sc * tt * tt;
                if (y > iy + u) continue;
                int sz = 6 + (i % 4);
                g.fill((int) x, (int) y, (int) x + sz, (int) y + sz, argb(0xB8860B, fade));
                g.fill((int) x + 1, (int) y + 1, (int) x + sz - 1, (int) y + sz - 1, argb(0xFFD700, fade));
                g.fill((int) x + 2, (int) y + 2, (int) x + sz / 2, (int) y + sz / 2, argb(0xFFF3A0, fade * 0.9));
            }
        }
        if (t > 5000) confetti(g, w, h, t, fade, s.seed, 60);

        // ---- status text
        if (fade > 0.05) {
            if (t >= 200 && t < M_IMPACT) {
                if (((int) (t / 200.0)) % 2 == 0) centered(g, font, "INCOMING!", w * 0.5, h * 0.66, 4f, argb(0xFF4040, fade));
            } else if (t >= M_IMPACT && t < M_PILLAR) {
                centered(g, font, "IMPACT!", w * 0.5, h * 0.66, (float) (5.0 - 1.5 * clamp01(it / 900.0)), argb(0xFF8A1A, fade));
            } else if (t >= 5000) {
                centered(g, font, "ALL HAIL THE KING!", w * 0.5, h * 0.95, 2.4f, argb(0xFFD700, fade));
            }
        }
        m.popMatrix();
    }

    static void drawCrown(GuiGraphicsExtractor g, int cx, int bottom, int cw, int ch, double fade) {
        int bandH = Math.max(3, ch / 3);
        g.fill(cx - cw / 2, bottom - bandH, cx + cw / 2, bottom, argb(0xB8860B, fade));
        g.fill(cx - cw / 2 + 1, bottom - bandH + 1, cx + cw / 2 - 1, bottom - 1, argb(0xFFD700, fade));
        int pts = 5;
        int pw = Math.max(4, cw / pts);
        int[] jc = {0xE53935, 0x1E88E5, 0x43A047, 0xE53935, 0x1E88E5};
        for (int i = 0; i < pts; i++) {
            int px = cx - cw / 2 + i * pw + pw / 2;
            int ph = (i % 2 == 0) ? ch - bandH : (ch - bandH) * 3 / 4;
            for (int r = 0; r < ph; r += 2) {
                int half = Math.max(1, (pw / 2 - 1) * (ph - r) / Math.max(1, ph));
                g.fill(px - half, bottom - bandH - r - 2, px + half, bottom - bandH - r, argb(0xFFD700, fade));
            }
            g.fill(px - 2, bottom - bandH - ph - 2, px + 2, bottom - bandH - ph + 2, argb(jc[i], fade));
        }
        for (int i = 0; i < 3; i++) {
            int jx = cx - cw / 4 + i * cw / 4;
            g.fill(jx - 2, bottom - bandH / 2 - 2, jx + 2, bottom - bandH / 2 + 2, argb(jc[i], fade));
        }
    }

    // ------------------------------------------------ level 4: $1T  THE BLACK HOLE
    // anomaly -> a black hole grows, stars + gold are pulled in -> the payer's face is spaghettified and swallowed ->
    // heartbeat, collapse -> BIG BANG: jets, a gold coin explosion and the face is reborn as a star
    private static final double BH_SWALLOW = 6500.0;
    private static final double BH_BANG = 7500.0;
    private static final long[] BH_BEATS = bhBeats();

    /** heartbeat times: they speed up until the collapse (also used to time the heartbeat sounds). */
    private static long[] bhBeats() {
        List<Long> b = new ArrayList<>();
        double tt = 1200, iv = 1000;
        while (tt < 7400) {
            b.add((long) tt);
            tt += iv;
            iv = Math.max(380, iv * 0.93);
        }
        long[] r = new long[b.size()];
        for (int i = 0; i < r.length; i++) r[i] = b.get(i);
        return r;
    }

    private static void sceneBlackHole(GuiGraphicsExtractor g, Font font, int w, int h, double t, double fade, Show s) {
        int u = Math.max(3, h / 90);
        double sc = h / 360.0;
        double R = Math.min(h * 0.16, w * 0.10);
        double cx = w * 0.5, cy = h * 0.72;
        Matrix3x2fStack m = g.pose();
        double bt = t - BH_BANG;

        // whole-screen rumble while it collapses and when it explodes
        double shk = 0;
        if (t >= 6000 && t < BH_BANG) shk = (0.5 + (t - 6000) / 1500.0 * 1.8) * u * 0.5;
        else if (t >= BH_BANG && t < 8500) shk = (1 - bt / 1000.0) * u * 1.5;
        m.pushMatrix();
        m.translate((float) (Math.sin(t * 0.9) * shk), (float) (Math.cos(t * 1.1) * shk));

        // deep space (lifts after the bang)
        double dark = t < BH_BANG ? 0.55 : 0.55 * (1 - clamp01((bt - 200) / 1200.0));
        g.fill(-20, -20, w + 20, h + 20, argb(0x000000, fade * dark));

        // heartbeat pulse
        double pulse = 0;
        if (t < BH_BANG) {
            for (long b0 : BH_BEATS) {
                if (b0 > t) break;
                pulse = Math.exp(-(t - b0) / 130.0);
            }
        }
        if (t >= 1200 && t < BH_BANG) {
            int eb = Math.max(8, w / 30);
            double ea = fade * 0.30 * pulse;
            g.fill(0, 0, w, eb, argb(0x8A0F2A, ea));
            g.fill(0, h - eb, w, h, argb(0x8A0F2A, ea));
            g.fill(0, 0, eb, h, argb(0x8A0F2A, ea));
            g.fill(w - eb, 0, w, h, argb(0x8A0F2A, ea));
        }

        // hole radius: grows in, feeds (wobbles), collapses to a point, then is gone
        double grow = t < 800 ? 0 : easeOutBack(clamp01((t - 800) / 2400.0));
        double feed = t >= BH_SWALLOW && t < BH_BANG ? 1 + 0.25 * Math.sin((t - BH_SWALLOW) / 60.0) * clamp01((BH_BANG - t) / 1000.0) : 1;
        double collapse = t >= 7200 ? clamp01((BH_BANG - t) / 300.0) : 1;
        double Rb = t >= BH_BANG ? 0 : R * grow * feed * (0.25 + 0.75 * collapse) * (1 + 0.03 * pulse);

        // ---- stars spiral in toward the hole (and come back after the bang)
        double starsFade = t < BH_BANG ? 1.0 : clamp01((bt - 800) / 1500.0);
        Random rs = new Random(s.seed + 41);
        for (int i = 0; i < 150; i++) {
            double a0 = rs.nextDouble() * Math.PI * 2;
            double r0 = R * (1.6 + rs.nextDouble() * 5.5) * 1.3;
            double spd = 0.35 + rs.nextDouble() * 0.65;
            double ph = rs.nextDouble() * 6.28;
            double f = (t < 1200 || t >= BH_BANG) ? 0 : clamp01((t - 1200) / 6300.0 * spd * 1.15);
            double r = r0 * Math.pow(1 - f, 1.6);
            if (t < BH_BANG && r < Rb * 0.9) continue;
            double a = a0 + f * f * 7.0 / (0.4 + r / (R * 4));
            double x = cx + Math.cos(a) * r;
            double y = cy + Math.sin(a) * r * 0.62;
            double fp = Math.max(0, f - 0.04);
            double rp = r0 * Math.pow(1 - fp, 1.6);
            double ap = a0 + fp * fp * 7.0 / (0.4 + rp / (R * 4));
            double xp = cx + Math.cos(ap) * rp;
            double yp = cy + Math.sin(ap) * rp * 0.62;
            double tw = 0.5 + 0.5 * Math.sin(t / 250.0 + ph);
            double bright = (0.4 + 0.6 * tw) * starsFade * (t < BH_BANG ? 1.0 : 1.0);
            int col = (t < BH_BANG && r < R * 3) ? 0xFF9A50 : 0xFFFFFF;
            for (int k = 0; k <= 6; k++) {
                double q = k / 6.0;
                int sx = (int) (x + (xp - x) * q);
                int sy = (int) (y + (yp - y) * q);
                g.fill(sx, sy, sx + 2, sy + 2, argb(col, fade * bright * (1 - q * 0.8)));
            }
        }

        // ---- gold coins get dragged in and stretched
        if (t >= 1800 && t < BH_SWALLOW) {
            Random rc = new Random(s.seed + 42);
            for (int i = 0; i < 44; i++) {
                double tau = (t - (1800 + i * 85.0)) / 2400.0;
                double a0 = rc.nextDouble() * Math.PI * 2;
                double r0 = R * (5 + rc.nextDouble() * 2.5);
                if (tau < 0 || tau > 1) continue;
                double r = r0 * Math.pow(1 - tau, 1.6);
                double a = a0 + tau * tau * 9;
                if (r < Rb * 0.95) continue;
                double x = cx + Math.cos(a) * r * 1.2;
                double y = cy + Math.sin(a) * r * 0.5;
                for (int k = 0; k < 4; k++) {
                    double sp = k * u * (0.5 + tau * 2.5);
                    int sz = Math.max(2, (int) (u * (1.8 - 0.3 * k)));
                    g.fill((int) (x + Math.cos(a) * sp), (int) (y + Math.sin(a) * sp * 0.6),
                        (int) (x + Math.cos(a) * sp) + sz, (int) (y + Math.sin(a) * sp * 0.6) + sz,
                        argb(k == 0 ? 0xFFD700 : 0xB8860B, fade * (1 - k * 0.22)));
                }
            }
        }

        if (Rb > 2) {
            double diskA = fade * clamp01((t - 1500) / 1500.0);
            // ---- lensed halo: the back of the disk bent over the top and under the bottom
            for (int ring = 0; ring < 3; ring++) {
                double rr = Rb * (1.18 + ring * 0.16);
                int n = (int) (rr * 1.2);
                int hc = ring == 0 ? 0xFFF0C0 : (ring == 1 ? 0xFFB04A : 0xFF7A1A);
                for (int i = 0; i < n; i++) {
                    double an = i * Math.PI * 2 / n;
                    boolean upper = Math.sin(an) < 0;
                    if (!upper && ring > 0) continue;
                    if (((i + (int) (t / 70)) % 3) == 0) continue;
                    double dop = Math.max(0.2, 0.6 + 0.4 * (-Math.cos(an)));
                    g.fill((int) (cx + Math.cos(an) * rr), (int) (cy + Math.sin(an) * rr),
                        (int) (cx + Math.cos(an) * rr) + (ring == 2 ? 2 : 3), (int) (cy + Math.sin(an) * rr) + (ring == 2 ? 2 : 3),
                        argb(hc, diskA * (0.9 - ring * 0.25) * dop));
                }
            }
            // faces still orbiting behind the hole
            spaghettiFace(g, font, s.player, cx, cy, R, h, t, fade, false);
            // ---- back half of the accretion disk
            accretionDisk(g, cx, cy, Rb, t, diskA, false);
            // ---- the event horizon
            disc(g, cx, cy, Rb, 0x000000, fade);
            // photon ring
            int pn = (int) (Rb * 2.2);
            for (int i = 0; i < pn; i++) {
                double an = i * Math.PI * 2 / pn;
                g.fill((int) (cx + Math.cos(an) * Rb * 1.04), (int) (cy + Math.sin(an) * Rb * 1.04),
                    (int) (cx + Math.cos(an) * Rb * 1.04) + 3, (int) (cy + Math.sin(an) * Rb * 1.04) + 3, argb(0xFFFFFF, diskA * 0.95));
            }
            // ---- front half of the disk crosses over the hole
            accretionDisk(g, cx, cy, Rb, t, diskA, true);
            spaghettiFace(g, font, s.player, cx, cy, R, h, t, fade, true);
        }

        // gravitational ripples when the face is swallowed
        if (t >= BH_SWALLOW && t < BH_SWALLOW + 1100) {
            for (int k = 0; k < 4; k++) {
                double st = t - BH_SWALLOW - k * 160.0;
                if (st < 0 || st > 700) continue;
                double rr = st / 700.0 * R * 6;
                for (int i = 0; i < 70; i++) {
                    double an = i * Math.PI * 2 / 70;
                    g.fill((int) (cx + Math.cos(an) * rr), (int) (cy + Math.sin(an) * rr * 0.3),
                        (int) (cx + Math.cos(an) * rr) + 3, (int) (cy + Math.sin(an) * rr * 0.3) + 2, argb(0xBFD8FF, fade * (1 - st / 700.0)));
                }
            }
        }

        // ================= THE BIG BANG =================
        if (t >= BH_BANG) {
            if (bt < 700) g.fill(-20, -20, w + 20, h + 20, argb(0xFFFFFF, 0.95 * (1 - bt / 700.0) * fade));
            shockwaves(g, w, h, cx, cy, bt, fade, 0xFFD27A);

            // relativistic jets up and down
            if (bt < 4000) {
                double len = h * 1.2 * (1 - Math.exp(-bt / 250.0));
                double ja = fade * (1 - clamp01((bt - 3000) / 1000.0));
                double flick = 0.8 + 0.2 * Math.sin(t / 40.0);
                int core = (int) (u * 1.2 * flick);
                int glow = (int) (u * 4 * flick);
                g.fill((int) cx - glow, (int) (cy - len), (int) cx + glow, (int) (cy + len), argb(0x59A8FF, ja * 0.22));
                g.fill((int) cx - core, (int) (cy - len), (int) cx + core, (int) (cy + len), argb(0xBFE6FF, ja * 0.9));
                Random rj = new Random(s.seed + 44 + (long) (t / 50));
                for (int i = 0; i < 40; i++) {
                    double yy = cy + (rj.nextDouble() * 2 - 1) * len;
                    int xx = (int) cx + rj.nextInt(glow * 2 + 1) - glow;
                    g.fill(xx, (int) yy, xx + 2, (int) yy + 6, argb(0xFFFFFF, ja * 0.8));
                }
            }

            // gold coin explosion in every direction
            Random re = new Random(s.seed + 43);
            double tt = bt / 1000.0;
            for (int i = 0; i < 150; i++) {
                double an = re.nextDouble() * Math.PI * 2;
                double sp = (150 + re.nextDouble() * 500) * sc;
                int sz = 5 + re.nextInt(5);
                double dist = sp * (1 - Math.exp(-1.8 * tt)) / 1.8;
                double x = cx + Math.cos(an) * dist;
                double y = cy + Math.sin(an) * dist * 0.75;
                double ca = clamp01((4.5 - tt) / 1.5);
                if (tt > 4.5) continue;
                int cw = Math.max(2, (int) (sz * (0.4 + 0.6 * Math.abs(Math.cos(tt * 8 + i)))));
                g.fill((int) x, (int) y, (int) x + cw, (int) y + sz, argb(0xB8860B, fade * ca));
                g.fill((int) x + 1, (int) y + 1, (int) x + Math.max(2, cw - 1), (int) y + sz - 1, argb(0xFFD700, fade * ca));
            }

            // aurora ribbons across the sky
            if (bt > 600) {
                double ra = fade * clamp01((bt - 600) / 800.0) * 0.28;
                int[] ac = {0x40FFC0, 0x40A8FF, 0xB060FF};
                for (int k = 0; k < 3; k++) {
                    for (int x = 0; x < w; x += 6) {
                        double y = h * (0.08 + 0.05 * k) + Math.sin(x / 60.0 + t / 400.0 + k * 1.7) * h * 0.04;
                        g.fill(x, (int) y, x + 6, (int) y + 6, argb(ac[k], ra));
                    }
                }
            }

            // the payer, reborn as a star: halo, rays, orbiting faces
            double fp = easeOutBack(clamp01((bt - 250) / 600.0));
            int fs = (int) (h * 0.20 * fp);
            if (fs >= 6) {
                for (int k = 0; k < 5; k++) {
                    double hr = fs * (0.7 + 0.25 * k + 0.05 * Math.sin(t / 120.0 + k));
                    disc(g, cx, cy, hr, 0xFFD27A, fade * 0.08);
                }
                for (int i = 0; i < 14; i++) {
                    double an = i * Math.PI * 2 / 14 + t / 1800.0;
                    for (double rr = fs * 0.6; rr < h * 0.5; rr += 10) {
                        int sz = 3 + (int) (rr / 120);
                        g.fill((int) (cx + Math.cos(an) * rr), (int) (cy + Math.sin(an) * rr),
                            (int) (cx + Math.cos(an) * rr) + sz, (int) (cy + Math.sin(an) * rr) + sz, argb(0xFFE08A, fade * 0.18));
                    }
                }
                g.fill((int) cx - fs / 2 - 4, (int) cy - fs / 2 - 4, (int) cx + fs / 2 + 4, (int) cy + fs / 2 + 4, argb(0xFFD700, fade));
                face(g, font, s.player, (int) cx - fs / 2, (int) cy - fs / 2, fs, fade, 0x000000);
                for (int i = 0; i < 3; i++) {
                    double an = t / 900.0 + i * Math.PI * 2 / 3;
                    int px = (int) (cx + Math.cos(an) * fs * 1.5);
                    int py = (int) (cy + Math.sin(an) * fs * 0.6);
                    g.fill(px - 9, py - 9, px + 9, py + 9, argb(0xFFD700, fade));
                    face(g, font, s.player, px - 7, py - 7, 14, fade, 0x000000);
                }
            }
        }

        // ---- status text
        if (fade > 0.05) {
            if (t < 1500) {
                if (((int) (t / 250.0)) % 2 == 0) centered(g, font, "GRAVITATIONAL ANOMALY DETECTED", w * 0.5, h * 0.94, 1.9f, argb(0xFF4040, fade));
            } else if (t < 4000) {
                centered(g, font, "EVENT HORIZON FORMING", w * 0.5, h * 0.94, 2.2f, argb(0xFF9A3C, fade));
            } else if (t < BH_SWALLOW) {
                centered(g, font, "NOTHING CAN ESCAPE", w * 0.5, h * 0.94, (float) (2.6 + 0.2 * Math.sin(t / 120.0)), argb(0xFFFFFF, fade));
            } else if (t < BH_BANG) {
                if (((int) (t / 150.0)) % 2 == 0) centered(g, font, "SINGULARITY IMMINENT", w * 0.5, h * 0.94, 2.6f, argb(0xFF3030, fade));
            } else if (bt > 300) {
                centered(g, font, "THE UNIVERSE BOWS TO YOU", w * 0.5, h * 0.94, 2.4f, argb(0xFFD700, fade));
            }
        }
        m.popMatrix();
    }

    /** One half of the tilted, glowing accretion disk (front = lower half, drawn over the hole). */
    private static void accretionDisk(GuiGraphicsExtractor g, double cx, double cy, double Rb, double t, double alpha, boolean front) {
        if (alpha <= 0.01) return;
        for (double r = Rb * 1.5; r < Rb * 3.6; r += 6) {
            int n = Math.max(8, (int) (r * 0.45));
            double q = (r - Rb * 1.5) / (Rb * 2.1);
            int col = q < 0.33 ? 0xFFF3C8 : (q < 0.66 ? 0xFFB347 : 0xC8401A);
            double spd = 3.0 * Math.pow(Rb * 1.5 / r, 1.5);
            for (int i = 0; i < n; i++) {
                double a = i * Math.PI * 2 / n + t / 1000.0 * spd;
                double sn = Math.sin(a);
                if ((sn >= 0) != front) continue;
                double dop = Math.max(0.2, 0.55 + 0.45 * (-Math.cos(a)));
                g.fill((int) (cx + Math.cos(a) * r), (int) (cy + sn * r * 0.28),
                    (int) (cx + Math.cos(a) * r) + 3, (int) (cy + sn * r * 0.28) + 2, argb(col, alpha * (1 - q * 0.5) * dop));
            }
        }
    }

    /** The payer's face is dragged around the hole, stretched along the pull and shrunk, then swallowed. */
    private static void spaghettiFace(GuiGraphicsExtractor g, Font font, String player, double cx, double cy, double R, int h,
                                      double t, double fade, boolean frontPass) {
        if (t < 4000 || t >= BH_SWALLOW + 100) return;
        double tau = clamp01((t - 4000) / 2500.0);
        Matrix3x2fStack m = g.pose();
        for (int gi = 5; gi >= 0; gi--) {
            double tg = Math.max(0, tau - gi * 0.025);
            double ra = R * (5.2 * Math.pow(1 - tg, 1.4) + 1.0);
            double an = -Math.PI / 2 + 6 * Math.PI * Math.pow(tg, 1.5);
            if ((Math.sin(an) >= 0) != frontPass) continue;
            double fx = cx + Math.cos(an) * ra * 1.2;
            double fy = cy + Math.sin(an) * ra * 0.5;
            int fs = (int) (h * 0.10 * (1 - 0.6 * tg));
            double sRad = 1 + 3.5 * tg * tg;
            double sTan = Math.max(0.15, 1 - 0.85 * Math.pow(tg, 1.5));
            m.pushMatrix();
            m.translate((float) fx, (float) fy);
            m.rotate((float) an);
            m.scale((float) sRad, (float) sTan);
            face(g, font, player, -fs / 2, -fs / 2, fs, gi == 0 ? fade : fade * 0.25, 0x000000);
            m.popMatrix();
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

    /** Filled ellipse (scanlines). */
    static void ellipse(GuiGraphicsExtractor g, double cx, double cy, double rx, double ry, int rgb, double alpha) {
        if (rx < 1 || ry < 1) return;
        int ri = (int) ry;
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        for (int dy = -ri; dy <= ri; dy++) {
            int rowY = (int) cy + dy;
            if (rowY < 0 || rowY >= screenH) continue;
            double k = (double) dy / ry;
            double half = rx * Math.sqrt(Math.max(0, 1 - k * k));
            g.fill((int) (cx - half), rowY, (int) (cx + half) + 1, rowY + 1, argb(rgb, alpha));
        }
    }

    /** Filled circle (scanlines). */
    static void disc(GuiGraphicsExtractor g, double cx, double cy, double r, int rgb, double alpha) {
        discSq(g, cx, cy, r, 1.0, cx, rgb, alpha);
    }

    /** Filled circle squeezed horizontally by sx toward the hinge x (used for the swinging door). */
    private static void discSq(GuiGraphicsExtractor g, double cx, double cy, double r, double sx, double hinge, int rgb, double alpha) {
        if (r < 1) return;
        int ri = (int) r;
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        for (int dy = -ri; dy <= ri; dy++) {
            int rowY = (int) cy + dy;
            if (rowY < 0 || rowY >= screenH) continue;
            double half = Math.sqrt(Math.max(0, r * r - (double) dy * dy));
            int left = (int) (hinge + (cx - half - hinge) * sx);
            int right = (int) (hinge + (cx + half - hinge) * sx);
            if (right <= left) right = left + 1;
            g.fill(left, (int) cy + dy, right, (int) cy + dy + 1, argb(rgb, alpha));
        }
    }

    // ================================================================ top-right toasts

    private static void renderToasts(GuiGraphicsExtractor g) {
        drawToasts(g, TOASTS);
    }

    static void drawToasts(GuiGraphicsExtractor g, List<Toast> toasts) {
        if (toasts.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int w = mc.getWindow().getGuiScaledWidth();
        long now = System.currentTimeMillis();
        int slot = 0;
        for (Toast ts : toasts) {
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
    static void face(GuiGraphicsExtractor g, Font font, String name, int x, int y, int size, double fade, int bgRgb) {
        if (size < 4) return;
        Minecraft mc = Minecraft.getInstance();
        var conn = mc.getConnection();
        var info = conn == null ? null : conn.getPlayerInfo(name);
        int[] px = info == null ? FaceCache.get(name) : null;
        if (info != null) {
            PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size);
        } else if (px != null) {
            // skin downloaded from Mojang: draw the 8x8 face, then the hat layer on top
            double cell = size / 8.0;
            for (int layer = 0; layer < 2; layer++) {
                for (int j = 0; j < 8; j++) {
                    int y0 = y + (int) Math.round(j * cell), y1 = y + (int) Math.round((j + 1) * cell);
                    for (int i = 0; i < 8; i++) {
                        int c = px[layer * 64 + j * 8 + i];
                        if ((c >>> 24) == 0) continue;
                        int x0 = x + (int) Math.round(i * cell), x1 = x + (int) Math.round((i + 1) * cell);
                        g.fill(x0, y0, Math.max(x0 + 1, x1), Math.max(y0 + 1, y1), c);
                    }
                }
            }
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

    static void centered(GuiGraphicsExtractor g, Font font, String text, double cx, double cy, float scale, int argb) {
        if (scale <= 0.01f) return;
        Matrix3x2fStack m = g.pose();
        m.pushMatrix();
        m.translate((float) cx, (float) cy);
        m.scale(scale, scale);
        g.text(font, text, -(font.width(text) / 2), -4, argb, true);
        m.popMatrix();
    }

    static double clamp01(double x) {
        return Math.max(0.0, Math.min(1.0, x));
    }

    static double easeOutBack(double x) {
        double c1 = 1.70158;
        double c3 = c1 + 1;
        return 1 + c3 * Math.pow(x - 1, 3) + c1 * Math.pow(x - 1, 2);
    }

    static int argb(int rgb, double alpha) {
        int a = (int) Math.max(0, Math.min(255, alpha * 255));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    static int hsv(float h, float s, float v) {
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
