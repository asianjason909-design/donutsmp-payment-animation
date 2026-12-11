package com.donutpay.payanim;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Locale;

public class PayAnimClient implements ClientModInitializer {
    private static int testTier = -1;
    // steps through every animation with !testpay next
    private static final double[] TEST_AMOUNTS = {1.5e6, 1.5e8, 5.0e8, 1.5e9, 1.5e10, 1.5e11, 1.0e12};

    private static KeyMapping menuKey;
    private static volatile boolean pendingOpen;
    private static volatile int pendingPlay = -1;

    @Override
    public void onInitializeClient() {
        PayParser.loadConfig();
        AnimConfig.load();
        GambleGames.load();
        Leaderboard.load();
        HudOverlay.register();
        registerKey();

        // Only server/system messages (not normal player chat) are checked, so players can't fake payments.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            PayParser.Payment p = PayParser.parse(message.getString());
            if (p != null) SceneManager.onPayment(p.amount(), p.player(), true);
        });

        ClientSendMessageEvents.ALLOW_CHAT.register(msg -> {
            String m = msg.trim();
            String low = m.toLowerCase(Locale.ROOT);
            if (low.startsWith("!payanim")) {
                handlePayAnim(m.substring(8).trim());
                return false;
            }
            if (!low.startsWith("!testpay")) return true;
            // !testpay 5M | !testpay 5M Notch | !testpay next
            String[] parts = m.substring(8).trim().split("\\s+");
            String first = parts.length > 0 ? parts[0] : "";
            String testName = parts.length > 1 ? parts[1] : null;
            if (testName == null) {
                Minecraft mc = Minecraft.getInstance();
                testName = mc.player != null ? mc.player.getName().getString() : "TestPlayer";
            }
            double amount;
            if (first.isEmpty() || first.equalsIgnoreCase("next")) {
                testTier = (testTier + 1) % TEST_AMOUNTS.length;
                amount = TEST_AMOUNTS[testTier];
            } else {
                Double v = PayParser.parseBare(first);
                if (v == null) return false;
                amount = v;
            }
            SceneManager.onPayment(amount, testName, false);
            return false; // never sent to the server
        });

        ClientTickEvents.END_CLIENT_TICK.register(SceneManager::tick);
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (menuKey != null) {
                while (menuKey.consumeClick()) pendingOpen = true;
            }
            if (pendingPlay >= 0) {
                int gp = pendingPlay;
                pendingPlay = -1;
                if (mc.level != null && mc.gui.screen() == null) GamblePlayScreen.open(gp);
            }
            if (pendingOpen) {
                pendingOpen = false;
                if (mc.level != null && mc.gui.screen() == null) PayAnimMenu.open();
            }
        });
    }

    /** Key to open the menu (default J, rebind in Options > Controls). Registered through reflection so a renamed
     *  Fabric helper class can never break the build; the chat command !payanim always works. */
    private static void registerKey() {
        try {
            KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("payanim", "menu"));
            KeyMapping km = new KeyMapping("key.payanim.open_menu", InputConstants.Type.KEYSYM, InputConstants.KEY_J, cat);
            String[][] helpers = {
                {"net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper", "registerKeyMapping"},
                {"net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper", "registerKeyBinding"}
            };
            for (String[] hp : helpers) {
                try {
                    Class<?> c = Class.forName(hp[0]);
                    c.getMethod(hp[1], KeyMapping.class).invoke(null, km);
                    menuKey = km;
                    return;
                } catch (Throwable ignored) {
                    // try the next helper name
                }
            }
            PayParser.LOGGER.warn("[PayAnim] Could not register the menu key; use the chat command !payanim instead");
        } catch (Throwable e) {
            PayParser.LOGGER.warn("[PayAnim] Menu key setup failed; use the chat command !payanim instead", e);
        }
    }

    // ------------------------------------------------------------------ chat commands
    private static void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[PayAnim] " + text));
    }

    private static void handlePayAnim(String args) {
        String[] p = args.isEmpty() ? new String[0] : args.split("\\s+");
        String cmd = p.length > 0 ? p[0].toLowerCase(Locale.ROOT) : "menu";
        switch (cmd) {
            case "menu", "open" -> pendingOpen = true;
            case "list" -> {
                for (int i = 0; i < AnimConfig.COUNT; i++) {
                    say(AnimConfig.KEYS[i] + ": " + AnimConfig.range(i) + (AnimConfig.on[i] ? "" : "  (off)"));
                }
            }
            case "reset" -> {
                AnimConfig.reset();
                AnimConfig.save();
                say("All price ranges are back to the defaults.");
            }
            case "on", "off" -> {
                int i = p.length > 1 ? AnimConfig.indexOf(p[1]) : -1;
                if (i < 0) {
                    say("Usage: !payanim " + cmd + " <toast|wheel|vault|moon|slots|meteor|blackhole>");
                } else {
                    AnimConfig.on[i] = cmd.equals("on");
                    AnimConfig.save();
                    say(AnimConfig.NAMES[i] + " is now " + (AnimConfig.on[i] ? "ON" : "OFF"));
                }
            }
            case "set" -> {
                int i = p.length > 3 ? AnimConfig.indexOf(p[1]) : -1;
                Double lo = p.length > 3 ? PayParser.parseBare(p[2]) : null;
                String hiText = p.length > 3 ? p[3].toLowerCase(Locale.ROOT) : "";
                Double hi = (hiText.equals("max") || hiText.equals("inf") || hiText.equals("none") || hiText.equals("nolimit"))
                    ? Double.valueOf(AnimConfig.INF) : (p.length > 3 ? PayParser.parseBare(p[3]) : null);
                if (i < 0 || lo == null || hi == null || !AnimConfig.setRange(i, lo, hi)) {
                    say("Usage: !payanim set <toast|wheel|vault|moon|slots|meteor|blackhole> <min> <max|none>   e.g. !payanim set blackhole 1B none");
                } else {
                    AnimConfig.save();
                    say(AnimConfig.NAMES[i] + " now plays from " + PayParser.format(AnimConfig.min[i]) + " up to " + AnimConfig.fmt(AnimConfig.max[i]));
                }
            }
            case "gamble" -> {
                String sub = p.length > 1 ? p[1].toLowerCase(Locale.ROOT) : "";
                switch (sub) {
                    case "on", "off" -> {
                        GambleGames.enabled = sub.equals("on");
                        GambleGames.save();
                        say("Gamble is now " + (GambleGames.enabled ? "ON" : "OFF"));
                    }
                    case "chance" -> {
                        try {
                            GambleGames.winChance = Math.max(0, Math.min(100, Integer.parseInt(p[2].replace("%", ""))));
                            GambleGames.save();
                            say("Win chance is now " + GambleGames.winChance + "%");
                        } catch (Exception e) {
                            say("Usage: !payanim gamble chance <0-100>");
                        }
                    }
                    case "set" -> {
                        int gi = p.length > 3 ? GambleGames.indexOf(p[2]) : -1;
                        String v1 = p.length > 3 ? p[3].toLowerCase(Locale.ROOT) : "";
                        if (gi < 0) {
                            say("Usage: !payanim gamble set <game> <amount|off> [max|none]   e.g. !payanim gamble set slots 5M");
                        } else if (v1.equals("off") || v1.equals("any")) {
                            GambleGames.setAmount(gi, 0, 0);
                            GambleGames.save();
                            say(GambleGames.NAMES[gi] + " no longer has its own amount.");
                        } else {
                            Double lo = PayParser.parseBare(v1);
                            String v2 = p.length > 4 ? p[4].toLowerCase(Locale.ROOT) : "";
                            Double hi = v2.isEmpty() ? lo : (v2.equals("none") || v2.equals("max") ? Double.valueOf(AnimConfig.INF) : PayParser.parseBare(v2));
                            if (lo == null || hi == null) {
                                say("Usage: !payanim gamble set <game> <amount|off> [max|none]");
                            } else {
                                GambleGames.setAmount(gi, lo, hi);
                                GambleGames.save();
                                say("Paying " + GambleGames.amountText(gi) + " now plays " + GambleGames.NAMES[gi]);
                            }
                        }
                    }
                    case "amounts" -> {
                        boolean any = false;
                        for (int i = 0; i < GambleGames.COUNT; i++) {
                            if (GambleGames.gMin[i] > 0) {
                                say(GambleGames.amountText(i) + " -> " + GambleGames.NAMES[i] + (GambleGames.on[i] ? "" : " (off)"));
                                any = true;
                            }
                        }
                        if (!any) say("No game has its own amount yet. Example: !payanim gamble set slots 5M");
                        say("Other amounts: " + (GambleGames.others ? "random game, " + GambleGames.triggerText() : "no gamble"));
                    }
                    case "others" -> {
                        String o = p.length > 2 ? p[2].toLowerCase(Locale.ROOT) : "";
                        if (!o.equals("on") && !o.equals("off")) say("Usage: !payanim gamble others on|off");
                        else {
                            GambleGames.others = o.equals("on");
                            GambleGames.save();
                            say(GambleGames.others ? "Other amounts still play a random gamble." : "Only payments that match a game's amount gamble now.");
                        }
                    }
                    case "exact" -> {
                        Double v = p.length > 2 ? PayParser.parseBare(p[2]) : null;
                        if (v == null) say("Usage: !payanim gamble exact <amount>   e.g. 5M");
                        else {
                            GambleGames.minAmount = v;
                            GambleGames.maxAmount = v;
                            GambleGames.save();
                            say("Gambles now play only for " + GambleGames.triggerText());
                        }
                    }
                    case "to" -> {
                        String t = p.length > 2 ? p[2].toLowerCase(Locale.ROOT) : "";
                        Double v = (t.equals("none") || t.equals("max")) ? Double.valueOf(AnimConfig.INF) : PayParser.parseBare(t);
                        if (v == null) say("Usage: !payanim gamble to <amount|none>");
                        else {
                            GambleGames.maxAmount = Math.max(v, GambleGames.minAmount);
                            GambleGames.save();
                            say("Gambles now play for " + GambleGames.triggerText());
                        }
                    }
                    case "odds" -> {
                        String o = p.length > 2 ? p[2].toLowerCase(Locale.ROOT) : "";
                        if (!o.equals("real") && !o.equals("fixed")) say("Usage: !payanim gamble odds real|fixed");
                        else {
                            GambleGames.realOdds = o.equals("real");
                            GambleGames.save();
                            say(GambleGames.realOdds ? "Each game now decides the result with its own real odds." : "Using your fixed win chance: " + GambleGames.winChance + "%");
                        }
                    }
                    case "from" -> {
                        Double v = p.length > 2 ? PayParser.parseBare(p[2]) : null;
                        if (v == null) say("Usage: !payanim gamble from <amount>   e.g. 10M");
                        else {
                            GambleGames.minAmount = v;
                            if (GambleGames.maxAmount < v) GambleGames.maxAmount = v;
                            GambleGames.save();
                            say("Gambles now play for " + GambleGames.triggerText());
                        }
                    }
                    case "test" -> {
                        int gi = p.length > 2 ? GambleGames.indexOf(p[2]) : -1;
                        Boolean win = p.length > 3 ? Boolean.valueOf(p[3].equalsIgnoreCase("win")) : null;
                        Minecraft mc = Minecraft.getInstance();
                        String nm = mc.player != null ? mc.player.getName().getString() : "TestPlayer";
                        if (gi < 0) say("Usage: !payanim gamble test <slots|wheel|coin|dice|card|plinko|scratch|crash|boxes|roulette|horse> [win|lose]");
                        else GambleGames.startForced(gi, nm, Math.max(GambleGames.minAmount, 1e7), win);
                    }
                    default -> say("Gamble: !payanim gamble set <game> <amount|off> | amounts | others on|off | on|off | exact <amount> | from <amount> | to <amount|none> | odds real|fixed | chance <0-100> | test <game> [win|lose]");
                }
            }
            case "play", "casino" -> {
                int gi = p.length > 1 ? GambleGames.indexOf(p[1]) : 0;
                if (p.length > 1 && gi < 0) say("Usage: !payanim play [slots|wheel|coin|dice|card|plinko|scratch|crash|boxes|roulette|horse]");
                else pendingPlay = Math.max(0, gi);
            }
            case "animations", "anims" -> {
                String s2 = p.length > 1 ? p[1].toLowerCase(Locale.ROOT) : "";
                if (!s2.equals("on") && !s2.equals("off")) say("Usage: !payanim animations on|off");
                else {
                    AnimConfig.master = s2.equals("on");
                    AnimConfig.save();
                    say("Pay animations are now " + (AnimConfig.master ? "ON" : "OFF"));
                }
            }
            case "lb", "leaderboard" -> {
                var top = Leaderboard.top(5);
                if (top.isEmpty()) say("Leaderboard is empty.");
                for (int i = 0; i < top.size(); i++) {
                    say("#" + (i + 1) + " " + top.get(i).name + " - " + PayParser.format(top.get(i).total) + " (" + top.get(i).count + ")");
                }
            }
            default -> say("Commands: !payanim (menu) | list | set <name> <min> <max|none> | on/off <name> | reset | animations on/off | gamble ... | play [game] | lb");
        }
    }
}
