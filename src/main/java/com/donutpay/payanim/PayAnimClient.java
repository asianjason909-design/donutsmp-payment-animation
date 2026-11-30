package com.donutpay.payanim;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;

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

        // Test without anyone paying you:  !testpay 5M   |   !testpay next   |   !testpay 1T
        ClientSendMessageEvents.ALLOW_CHAT.register(msg -> {
            String m = msg.trim();
            if (!m.toLowerCase(Locale.ROOT).startsWith("!testpay")) return true;
            String arg = m.substring(8).trim();
            double amount;
            if (arg.equalsIgnoreCase("next") || arg.isEmpty()) {
                testTier = (testTier < 6 || testTier >= 12) ? 6 : testTier + 1;
                amount = testTier == 12 ? 1.0e12 : Math.pow(10, testTier) * 1.5;
            } else {
                Double v = PayParser.parseBare(arg);
                if (v == null) return false;
                amount = v;
            }
            SceneManager.play(amount, "TestPlayer");
            return false; // never sent to the server
        });

        ClientTickEvents.END_CLIENT_TICK.register(SceneManager::tick);
    }
}
