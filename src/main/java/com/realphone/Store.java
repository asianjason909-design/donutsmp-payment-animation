package com.realphone;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The phone's private storage: your messages and photos survive leaving and rejoining the game.
 * Everything lives in config/realphone/data (never in your screenshots folder).
 */
final class Store {
    private static boolean loaded;
    private static int counter;

    private Store() {}

    private static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("data");
    }

    static void loadOnce() {
        if (loaded) return;
        loaded = true;
        loadMessages();
        loadPhotos();
    }

    // ------------------------------------------------------------ messages
    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t").replace("\r", "");
    }

    private static String unesc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }

    static void saveMessages() {
        try {
            Files.createDirectories(dir());
            StringBuilder sb = new StringBuilder();
            for (Messages.Convo c : Messages.threads.values()) {
                sb.append("C\t").append(esc(c.name)).append('\n');
                for (Messages.Msg m : c.msgs) sb.append("M\t").append(m.mine() ? '1' : '0').append('\t').append(esc(m.text())).append('\n');
            }
            Files.writeString(dir().resolve("messages.txt"), sb.toString());
        } catch (IOException ignored) {}
    }

    private static void loadMessages() {
        try {
            Path f = dir().resolve("messages.txt");
            if (!Files.exists(f)) return;
            Messages.Convo cur = null;
            for (String line : Files.readAllLines(f)) {
                String[] p = line.split("\t", 3);
                if (p[0].equals("C") && p.length >= 2) {
                    cur = new Messages.Convo(unesc(p[1]));
                    Messages.threads.put(cur.name.toLowerCase(java.util.Locale.ROOT), cur);
                } else if (p[0].equals("M") && p.length >= 3 && cur != null) {
                    cur.msgs.add(new Messages.Msg(p[1].equals("1"), unesc(p[2])));
                }
            }
        } catch (IOException ignored) {}
    }

    // ------------------------------------------------------------ photos
    /** Shrinks a screenshot to at most 640 px wide and returns it as PNG bytes. */
    static byte[] downscale(NativeImage img) throws IOException {
        BufferedImage src;
        Path tmp = Files.createTempFile("realphone", ".png");      // short-lived copy in the system temp folder
        try {
            writePng(img, tmp);
            src = ImageIO.read(tmp.toFile());
        } finally {
            Files.deleteIfExists(tmp);
        }
        if (src == null) throw new IOException("could not read screenshot");
        int w = Math.min(640, src.getWidth());
        int h = Math.max(1, src.getHeight() * w / src.getWidth());
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bo);
        return bo.toByteArray();
    }

    /** Writes a NativeImage as PNG. The method takes a Path or a File depending on the Minecraft version, so try both. */
    private static void writePng(NativeImage img, Path p) throws IOException {
        try {
            img.getClass().getMethod("writeToFile", Path.class).invoke(img, p);
            return;
        } catch (NoSuchMethodException ignored) {
        } catch (ReflectiveOperationException e) {
            throw new IOException(e);
        }
        try {
            img.getClass().getMethod("writeToFile", java.io.File.class).invoke(img, p.toFile());
        } catch (ReflectiveOperationException e) {
            throw new IOException(e);
        }
    }

    /** Scales to at most {@code maxW} wide and returns PNG bytes. */
    static byte[] toPng(BufferedImage src, int maxW) throws IOException {
        int w = Math.min(maxW, src.getWidth());
        int h = Math.max(1, src.getHeight() * w / src.getWidth());
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bo);
        return bo.toByteArray();
    }

    static byte[] toJpeg(BufferedImage src, int maxW, float quality) throws IOException {
        int w = Math.min(maxW, src.getWidth());
        int h = Math.max(1, src.getHeight() * w / src.getWidth());
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        javax.imageio.ImageWriter wr = ImageIO.getImageWritersByFormatName("jpeg").next();
        javax.imageio.ImageWriteParam pr = wr.getDefaultWriteParam();
        pr.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
        pr.setCompressionQuality(quality);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (javax.imageio.stream.ImageOutputStream ios = ImageIO.createImageOutputStream(bo)) {
            wr.setOutput(ios);
            wr.write(null, new javax.imageio.IIOImage(out, null, null), pr);
        } finally { wr.dispose(); }
        return bo.toByteArray();
    }

    /** A screenshot as a small JPEG (used for live video). */
    static byte[] screenshotJpeg(NativeImage img, int maxW, float quality) throws IOException {
        Path tmp = Files.createTempFile("realphone", ".png");
        try {
            writePng(img, tmp);
            BufferedImage src = ImageIO.read(tmp.toFile());
            if (src == null) throw new IOException("could not read frame");
            return toJpeg(src, maxW, quality);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** A saved photo, re-encoded as a JPEG for sending. Null if it can't be read. */
    static byte[] photoAsJpeg(String file) {
        if (file == null) return null;
        try {
            BufferedImage src = ImageIO.read(dir().resolve("photos").resolve(file).toFile());
            return src == null ? null : toJpeg(src, 640, 0.8f);
        } catch (Exception e) { return null; }
    }

    static String savePhoto(byte[] png) {
        try {
            Path d = dir().resolve("photos");
            Files.createDirectories(d);
            String name = "p" + System.currentTimeMillis() + ".png";
            Files.write(d.resolve(name), png);
            return name;
        } catch (IOException e) {
            return null;
        }
    }

    static void deletePhotoFile(String name) {
        if (name == null) return;
        try { Files.deleteIfExists(dir().resolve("photos").resolve(name)); } catch (IOException ignored) {}
    }

    private static void loadPhotos() {
        Path d = dir().resolve("photos");
        if (!Files.isDirectory(d)) return;
        Minecraft mc = Minecraft.getInstance();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(d)) {
            s.filter(p -> p.getFileName().toString().endsWith(".png")).sorted().forEach(files::add);
        } catch (IOException e) {
            return;
        }
        for (Path p : files) {
            try {
                NativeImage ni = NativeImage.read(new ByteArrayInputStream(Files.readAllBytes(p)));
                Identifier id = Identifier.fromNamespaceAndPath("realphone", "photo/saved" + (counter++));
                mc.getTextureManager().register(id, new DynamicTexture(() -> "realphone photo", ni));
                Phone.photos.add(new Photo(id, ni.getWidth(), ni.getHeight(), p.getFileName().toString()));
            } catch (Exception ignored) {}
        }
    }
}
