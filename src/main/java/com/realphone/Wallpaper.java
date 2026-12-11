package com.realphone;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Custom wallpaper: an image you drop on the game window, or one of your phone photos. */
public final class Wallpaper {
    public static Identifier id;          // texture currently loaded (null = none)
    public static int w, h;
    public static boolean custom;         // true = draw the image instead of a gradient
    private static boolean owned;         // we created the texture (so we may release it)
    private static boolean loaded;
    private static int counter;

    private Wallpaper() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("wallpaper.png");
    }

    public static boolean hasImage() { return id != null; }

    /** Loads the wallpaper you picked in an earlier session. */
    public static void loadSavedOnce() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (Files.exists(f)) {
                BufferedImage img = ImageIO.read(f.toFile());
                if (img != null) install(img, false);
            }
        } catch (Exception ignored) {}
    }

    /** Called when you drop an image file on the game window. */
    public static boolean importFile(Path p) {
        try {
            BufferedImage img = ImageIO.read(p.toFile());
            if (img == null) return false;
            install(img, true);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void install(BufferedImage src, boolean save) throws Exception {
        // crop to the phone's screen shape and shrink, so big photos stay small in memory
        double aspect = (double) PhoneRenderer.SW / PhoneRenderer.SH;
        int cw, ch;
        if (src.getWidth() / (double) src.getHeight() > aspect) { ch = src.getHeight(); cw = (int) Math.round(ch * aspect); }
        else { cw = src.getWidth(); ch = (int) Math.round(cw / aspect); }
        int x = (src.getWidth() - cw) / 2, y = (src.getHeight() - ch) / 2;
        BufferedImage out = new BufferedImage(328, 728, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, 328, 728, x, y, x + cw, y + ch, null);
        g.dispose();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bo);
        byte[] png = bo.toByteArray();
        if (save) {
            Files.createDirectories(file().getParent());
            Files.write(file(), png);
        }
        NativeImage ni = NativeImage.read(new ByteArrayInputStream(png));
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            Identifier nid = Identifier.fromNamespaceAndPath("realphone", "wallpaper/" + (counter++));
            mc.getTextureManager().register(nid, new DynamicTexture(() -> "realphone wallpaper", ni));
            if (id != null && owned) mc.getTextureManager().release(id);
            id = nid; w = 328; h = 728; owned = true; custom = true;
        });
    }

    /** Use one of the phone's own photos (stays in memory only). */
    public static void usePhoto(Photo p) {
        Minecraft mc = Minecraft.getInstance();
        if (id != null && owned) mc.getTextureManager().release(id);
        id = p.texture(); w = p.width(); h = p.height(); owned = false; custom = true;
    }

    public static void useGradient() { custom = false; }

    /** A photo is being deleted: stop using it as the wallpaper. */
    public static void onPhotoRemoved(Identifier photoTexture) {
        if (id != null && id.equals(photoTexture) && !owned) { id = null; custom = false; }
    }

    public static void useImage() { if (id != null) custom = true; }

    /** Draws the image to fill the phone screen (centre-cropped) with rounded corners. */
    static void draw(GuiGraphicsExtractor g) {
        int x = PhoneRenderer.SX, y = PhoneRenderer.SY, sw = PhoneRenderer.SW, sh = PhoneRenderer.SH;
        drawCover(g, id, w, h, x, y, sw, sh);
        g.fill(x, y, x + sw, y + sh, 0x22000000);
        maskCorners(g, x, y, sw, sh, PhoneRenderer.SR, 0xFF0B0B0D);
    }

    static void drawCover(GuiGraphicsExtractor g, Identifier tex, int tw, int th, int x, int y, int dw, int dh) {
        float aspect = dw / (float) dh;
        int cw, ch;
        if (tw / (float) th > aspect) { ch = th; cw = Math.round(th * aspect); }
        else { cw = tw; ch = Math.round(tw / aspect); }
        g.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, (float) ((tw - cw) / 2), (float) ((th - ch) / 2), dw, dh, cw, ch, tw, th);
    }

    static void maskCorners(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
        for (int i = 0; i < r; i++) {
            int inset = (int) Math.ceil(r - Math.sqrt(Math.max(0, r * r - (r - i - 0.5) * (r - i - 0.5))));
            if (inset <= 0) continue;
            g.fill(x, y + i, x + inset, y + i + 1, color);
            g.fill(x + w - inset, y + i, x + w, y + i + 1, color);
            g.fill(x, y + h - 1 - i, x + inset, y + h - i, color);
            g.fill(x + w - inset, y + h - 1 - i, x + w, y + h - i, color);
        }
    }
}
