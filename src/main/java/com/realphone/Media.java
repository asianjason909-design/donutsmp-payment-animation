package com.realphone;

import com.mojang.blaze3d.platform.NativeImage;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.libc.LibCStdlib;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Your own music: MP3, OGG and WAV files copied into config/realphone/music and played through the phone. */
public final class Media {
    public record Track(String name, Path path) {}

    public static final List<Track> tracks = new ArrayList<>();
    public static volatile int playing = -1;
    public static volatile boolean paused;
    public static volatile float progress;
    public static volatile float volume = 0.7f;        // 0..1, applies to your songs and the note block songs
    private static float lastVolume = 0.7f;
    private static volatile SourceDataLine current;
    private static volatile int generation;

    private Media() {}

    private static final class Pcm { byte[] data; int channels; int rate; }

    public static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("music");
    }

    private static boolean supported(String n) {
        n = n.toLowerCase(Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".ogg") || n.endsWith(".wav");
    }

    public static void scan() {
        loadVolume();
        tracks.clear();
        try {
            Files.createDirectories(dir());
            try (Stream<Path> s = Files.list(dir())) {
                s.filter(p -> supported(p.getFileName().toString())).sorted().forEach(p -> {
                    String n = p.getFileName().toString();
                    tracks.add(new Track(n.substring(0, n.lastIndexOf('.')), p));
                });
            }
        } catch (IOException ignored) {}
    }

    /** Copies a dropped file into the music folder. */
    public static boolean importFile(Path p) {
        try {
            if (!supported(p.getFileName().toString())) return false;
            Files.createDirectories(dir());
            Files.copy(p, dir().resolve(p.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
            scan();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean isAudio(Path p) { return supported(p.getFileName().toString()); }

    public static void play(int idx) {
        if (idx < 0 || idx >= tracks.size()) return;
        Phone.stopSong();
        int gen = ++generation;
        playing = idx; paused = false; progress = 0;
        Track t = tracks.get(idx);
        Thread th = new Thread(() -> run(t, gen), "realphone-audio");
        th.setDaemon(true);
        th.start();
    }

    public static void stop() {
        generation++;
        playing = -1; paused = false; progress = 0;
    }

    private static void applyGain(SourceDataLine line) {
        try {
            if (line != null && line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl c = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                float db = volume <= 0.001f ? c.getMinimum() : (float) (20.0 * Math.log10(volume));
                c.setValue(Math.max(c.getMinimum(), Math.min(c.getMaximum(), db)));
            }
        } catch (RuntimeException ignored) {}
    }

    public static void setVolume(float v) {
        volume = Math.max(0f, Math.min(1f, v));
        if (volume > 0f) lastVolume = volume;
        applyGain(current);
        try {
            Files.createDirectories(dir().getParent());
            Files.writeString(dir().getParent().resolve("volume.txt"), Float.toString(volume));
        } catch (IOException ignored) {}
    }

    public static void toggleMute() { setVolume(volume > 0f ? 0f : (lastVolume > 0f ? lastVolume : 0.7f)); }

    private static void loadVolume() {
        try {
            Path f = dir().getParent().resolve("volume.txt");
            if (Files.exists(f)) {
                volume = Math.max(0f, Math.min(1f, Float.parseFloat(Files.readString(f).trim())));
                if (volume > 0f) lastVolume = volume;
            }
        } catch (Exception ignored) {}
    }

    /** Deletes a song file from the music folder. */
    public static boolean delete(int idx) {
        if (idx < 0 || idx >= tracks.size()) return false;
        Track t = tracks.get(idx);
        int now = playing;
        if (now == idx) stop();
        try {
            Files.deleteIfExists(t.path());
        } catch (IOException e) {
            return false;
        }
        scan();
        if (now > idx) playing = now - 1;
        return true;
    }

    public static void togglePause() { if (playing >= 0) paused = !paused; }

    private static void run(Track t, int gen) {
        SourceDataLine line = null;
        try {
            Pcm pcm = decode(t.path());
            AudioFormat fmt = new AudioFormat(pcm.rate, 16, pcm.channels, true, false);
            line = AudioSystem.getSourceDataLine(fmt);
            line.open(fmt, 32768);
            line.start();
            current = line;
            applyGain(line);
            int frame = pcm.channels * 2, chunk = 4096 - (4096 % frame), pos = 0, total = pcm.data.length;
            while (pos < total && gen == generation) {
                if (paused) {
                    line.stop();
                    while (paused && gen == generation) Thread.sleep(40);
                    if (gen != generation) break;
                    line.start();
                }
                int n = Math.min(chunk, total - pos);
                line.write(pcm.data, pos, n);
                pos += n;
                progress = pos / (float) total;
            }
            if (gen == generation) line.drain();
        } catch (Throwable e) {
            if (gen == generation) Phone.toast("Can't play " + t.name());
        } finally {
            if (line != null) { if (current == line) current = null; line.stop(); line.close(); }
            if (gen == generation) { playing = -1; progress = 0; }
        }
    }

    // ------------------------------------------------------------ decoding
    private static Pcm decode(Path p) throws Exception {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        if (n.endsWith(".mp3")) return decodeMp3(p);
        if (n.endsWith(".ogg")) return decodeOgg(p);
        return decodeWav(p);
    }

    private static Pcm decodeWav(Path p) throws Exception {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(p.toFile())) {
            AudioFormat src = in.getFormat();
            AudioFormat tgt = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, src.getSampleRate(), 16,
                    src.getChannels(), src.getChannels() * 2, src.getSampleRate(), false);
            try (AudioInputStream pcm = AudioSystem.getAudioInputStream(tgt, in)) {
                Pcm r = new Pcm();
                r.data = pcm.readAllBytes(); r.channels = src.getChannels(); r.rate = (int) src.getSampleRate();
                return r;
            }
        }
    }

    private static Pcm decodeMp3(Path p) throws Exception {
        try (InputStream is = new BufferedInputStream(Files.newInputStream(p))) {
            Bitstream bs = new Bitstream(is);
            Decoder dec = new Decoder();
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
            int ch = 2, rate = 44100;
            Header h;
            while ((h = bs.readFrame()) != null) {
                SampleBuffer sb = (SampleBuffer) dec.decodeFrame(h, bs);
                ch = sb.getChannelCount(); rate = sb.getSampleFrequency();
                short[] buf = sb.getBuffer();
                int len = sb.getBufferLength();
                byte[] tmp = new byte[len * 2];
                for (int i = 0; i < len; i++) { tmp[i * 2] = (byte) (buf[i] & 0xff); tmp[i * 2 + 1] = (byte) ((buf[i] >> 8) & 0xff); }
                out.write(tmp, 0, tmp.length);
                bs.closeFrame();
            }
            Pcm r = new Pcm();
            r.data = out.toByteArray(); r.channels = ch; r.rate = rate;
            return r;
        }
    }

    private static Pcm decodeOgg(Path p) throws Exception {
        byte[] file = Files.readAllBytes(p);
        ByteBuffer mem = MemoryUtil.memAlloc(file.length);
        try (MemoryStack st = MemoryStack.stackPush()) {
            mem.put(file).flip();
            IntBuffer ch = st.mallocInt(1), sr = st.mallocInt(1);
            ShortBuffer pcm = STBVorbis.stb_vorbis_decode_memory(mem, ch, sr);
            if (pcm == null) throw new IOException("bad ogg");
            Pcm r = new Pcm();
            r.data = new byte[pcm.remaining() * 2];
            for (int i = 0; pcm.hasRemaining(); i++) {
                short s = pcm.get();
                r.data[i * 2] = (byte) (s & 0xff); r.data[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
            }
            r.channels = ch.get(0); r.rate = sr.get(0);
            LibCStdlib.free(pcm);
            return r;
        } finally {
            MemoryUtil.memFree(mem);
        }
    }
}
