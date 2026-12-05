package com.donutpay.payanim;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;

import java.util.Locale;

public class PayAnimClient implements ClientModInitializer {
    private static int testTier = -1;

    @Override
    public void onInitializeClient() {
        PayParser.loadConfig();
        HudOverlay.register();

        // Only server/system messages (not normal player chat) are checked, so players can't fake payments.
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            PayParser.Payment p = PayParser.parse(message.getString());
            if (p != null) SceneManager.play(p.amount(), p.player());
        });

        // Test without anyone paying you:
        //   !testpay 5M            (uses YOUR name/face)
        //   !testpay 5M Notch      (uses that player's face if they are in the tab list)
        //   !testpay next          (steps through every level)
        ClientSendMessageEvents.ALLOW_CHAT.register(msg -> {
            String m = msg.trim();
            if (!m.toLowerCase(Locale.ROOT).startsWith("!testpay")) return true;
            String[] parts = m.substring(8).trim().split("\\s+");
            String first = parts.length > 0 ? parts[0] : "";
            String testName = parts.length > 1 ? parts[1] : null;
            if (testName == null) {
                Minecraft mc = Minecraft.getInstance();
                testName = mc.player != null ? mc.player.getName().getString() : "TestPlayer";
            }
            double amount;
            if (first.isEmpty() || first.equalsIgnoreCase("next")) {
                testTier = (testTier < 6 || testTier >= 12) ? 6 : testTier + 1;
                amount = testTier == 12 ? 1.0e12 : Math.pow(10, testTier) * 1.5;
            } else {
                Double v = PayParser.parseBare(first);
                if (v == null) return false;
                amount = v;
            }
            SceneManager.play(amount, testName);
            return false; // never sent to the server
        });

        ClientTickEvents.END_CLIENT_TICK.register(SceneManager::tick);
    }
}
