package com.realphone;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class RealPhoneMod implements ClientModInitializer {
    public static KeyMapping TOGGLE, TOUCH, ZOOM, TEST_CALL, ACCEPT, DECLINE;
    private static int testStep;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("realphone", "main"));
        TOGGLE = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.realphone.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_P, cat));
        TOUCH = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.realphone.touch", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, cat));
        ZOOM = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.realphone.zoom", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, cat));
        TEST_CALL = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.realphone.testcall", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, cat));

        ACCEPT = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.realphone.accept", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Y, cat));
        DECLINE = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.realphone.decline", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, cat));
        Media.scan();

        // Private messages are taken out of chat and shown as a banner at the top of the screen instead.
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> overlay || !Messages.handleIncoming(message.getString()));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null) return;
            Wallpaper.loadSavedOnce();
            Store.loadOnce();
            while (TOGGLE.consumeClick()) Phone.toggle();
            while (TOUCH.consumeClick()) {
                if (Phone.held && mc.gui.screen() == null) { Phone.touchMode = true; mc.gui.setScreen(new PhoneScreen()); }
            }
            while (ACCEPT.consumeClick()) Phone.acceptNotification();
            while (DECLINE.consumeClick()) Phone.declineNotification();
            while (TEST_CALL.consumeClick()) {      // cycles: FaceTime call -> message -> phone call
                List<PlayerInfo> c = Phone.contacts();
                String name = c.isEmpty() ? "Steve" : c.get(0).getProfile().name();
                java.util.UUID id = c.isEmpty() ? null : c.get(0).getProfile().id();
                switch (testStep++ % 3) {
                    case 0 -> Phone.push("facetime", name, "FaceTime Video  -  Y accept / N decline", id);
                    case 1 -> Messages.handleIncoming(name + " whispers to you: Hey! Are you online?");
                    default -> Phone.push("call", name, "Incoming call  -  Y accept / N decline", id);
                }
            }
            if (!(mc.gui.screen() instanceof PhoneScreen)) Phone.zoomHeld = Phone.held && mc.gui.screen() == null && ZOOM.isDown();
            Phone.tick();
        });

        // The phone is a HUD element so you can keep walking and looking around while holding it.
        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR,
                Identifier.fromNamespaceAndPath("realphone", "phone"),
                (graphics, delta) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.gui.hud.isHidden()) return;
                    float pt = delta.getGameTimeDeltaPartialTick(false);
                    if (!(mc.gui.screen() instanceof PhoneScreen)) {
                        PhoneRenderer.draw(graphics, graphics.guiWidth(), graphics.guiHeight(), pt, false);
                    }
                    AppPages.banner(graphics, graphics.guiWidth(), pt);
                });
    }
}
