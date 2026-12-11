package com.realphone;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.Random;

import static com.realphone.PhoneRenderer.*;

/**
 * Rail Rush: an endless three-lane runner. You run as your own Minecraft skin down the tracks,
 * switch lanes around trains, jump barriers, roll under signs and grab coins.
 * Drawn in pseudo-3D (perspective scanlines) entirely with the phone's 2D drawing helpers.
 */
final class RunnerGame {
    enum State { MENU, RUN, PAUSED, OVER }

    // ---- world / camera
    private static final float F = 6f;                  // focal length (world units)
    private static final float PZ = 1.5f;               // player's depth
    private static final float FAR = 42f;
    private static final float LANE_PX = 34f, H_PX = 34f;
    private static final float HY = SY + 52, BOT = SY + 178;

    private static final int TRAIN = 0, LOW = 1, HIGH = 2, COIN = 3, MAGNET = 4;

    private static final class Obj {
        int type, lane, color;
        float z, len, speed, spin;
        boolean taken;
    }

    static State state = State.MENU;
    private static final List<Obj> objs = new ArrayList<>();
    private static final Random rnd = new Random();
    private static long lastNs;
    private static float time, dist, speed, nextRow;
    private static int lane = 1, coins, score, best, bank;
    private static float x = 1, camX = 1, jumpY, vy, rollT, magnetT, stumbleT, shake, overT, runPhase;
    private static boolean loaded, newBest;

    private RunnerGame() {}

    // ------------------------------------------------------------------ saving
    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("realphone").resolve("runner.properties"); }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Properties p = new Properties();
            if (Files.exists(file())) try (var in = Files.newInputStream(file())) { p.load(in); }
            best = Integer.parseInt(p.getProperty("best", "0"));
            bank = Integer.parseInt(p.getProperty("coins", "0"));
        } catch (Exception ignored) {}
    }

    private static void save() {
        try {
            Files.createDirectories(file().getParent());
            Properties p = new Properties();
            p.setProperty("best", String.valueOf(best));
            p.setProperty("coins", String.valueOf(bank));
            try (var out = Files.newOutputStream(file())) { p.store(out, "Rail Rush"); }
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ control
    static void start() {
        objs.clear();
        time = 0; dist = 0; speed = 9f; nextRow = 14f;
        lane = 1; x = 1; camX = 1; jumpY = 0; vy = 0; rollT = 0; magnetT = 0; stumbleT = 0; shake = 0;
        coins = 0; score = 0; newBest = false;
        state = State.RUN;
        lastNs = System.nanoTime();
        Sfx.play("rr_start");
    }

    static void pause() { if (state == State.RUN) state = State.PAUSED; }

    static boolean running() { return state == State.RUN; }

    static void left() { if (state == State.RUN && lane > 0) { lane--; Sfx.play("rr_lane"); checkSide(); } }

    static void right() { if (state == State.RUN && lane < 2) { lane++; Sfx.play("rr_lane"); checkSide(); } }

    static void jump() {
        if (state != State.RUN) return;
        if (jumpY <= 0.001f) { vy = 7.4f; rollT = 0; Sfx.play("rr_jump"); }
    }

    static void roll() {
        if (state != State.RUN) return;
        if (jumpY > 0.05f) vy = -14f;                   // slam down
        rollT = 0.62f;
        Sfx.play("rr_roll");
    }

    /** Tap / click on the game (phone coordinates). */
    static void tap(float lx, float ly) {
        switch (state) {
            case MENU, OVER -> start();
            case PAUSED -> { state = State.RUN; lastNs = System.nanoTime(); }
            case RUN -> {
                if (lx < SX + SW / 3f) left();
                else if (lx > SX + SW * 2 / 3f) right();
                else if (ly < SY + SH * 0.6f) jump();
                else roll();
            }
        }
    }

    /** A drag on the screen: swipe up/down/left/right. */
    static void swipe(float dx, float dy) {
        if (state != State.RUN) { tap(0, 0); return; }
        if (Math.abs(dx) > Math.abs(dy)) { if (dx < 0) left(); else right(); }
        else if (dy < 0) jump(); else roll();
    }

    /** Keyboard (touch mode). @return true if the key was used. */
    static boolean key(int k) {
        switch (k) {
            case 65, 263 -> left();                      // A, Left
            case 68, 262 -> right();                     // D, Right
            case 87, 265, 32 -> { if (state == State.RUN) jump(); else tap(0, 0); }   // W, Up, Space
            case 83, 264 -> roll();                      // S, Down
            case 257, 335 -> { if (state != State.RUN) tap(0, 0); }                   // Enter
            case 80 -> { if (state == State.RUN) pause(); else if (state == State.PAUSED) tap(0, 0); }  // P
            default -> { return false; }
        }
        return true;
    }

    static boolean onHit(String id) {
        switch (id) {
            case "app:runner" -> { Sfx.play("tap"); load(); if (state == State.RUN) state = State.PAUSED; Phone.go(Phone.Page.RUNNER); return true; }
            case "rr:home" -> { Phone.go(Phone.Page.HOME); Sfx.play("close"); return true; }
            default -> { return false; }
        }
    }

    // ------------------------------------------------------------------ simulation
    private static void update(float dt) {
        time += dt;
        speed = Math.min(21f, 9f + time * 0.085f);
        float move = speed * dt;
        dist += move;
        score = (int) (dist * 1.0f) + coins * 5;
        runPhase += dt * speed * 1.1f;

        // player
        x += Mth.clamp(lane - x, -dt * 10f, dt * 10f);
        camX += (x - camX) * Math.min(1f, dt * 6f);
        if (jumpY > 0 || vy > 0) {
            vy -= 23f * dt;
            jumpY += vy * dt;
            if (jumpY <= 0) { jumpY = 0; vy = 0; Sfx.play("rr_land", 1f, 0.6f); }
        }
        if (rollT > 0) rollT -= dt;
        if (magnetT > 0) magnetT -= dt;
        if (stumbleT > 0) stumbleT -= dt;
        shake = Math.max(0, shake - dt * 3f);

        // world moves toward us
        for (Obj o : objs) {
            o.z -= move + o.speed * dt;
            o.spin += dt * 6f;
        }
        objs.removeIf(o -> o.z + o.len < -2f || o.taken);

        // new rows of obstacles
        nextRow -= move;
        if (nextRow <= FAR) spawnRow(nextRow);

        // collisions
        int pl = Math.round(x);
        for (Obj o : objs) {
            if (o.z > PZ + 0.35f || o.z + o.len < PZ - 0.35f) continue;
            if (o.type == COIN || o.type == MAGNET) {
                boolean near = o.lane == pl || (magnetT > 0 && o.type == COIN && Math.abs(o.lane - x) < 1.6f);
                float lift = o.type == MAGNET ? 0.6f : (o.color == 1 ? 1.25f : 0.45f);
                float reach = rollT > 0 ? 0.7f : 1.4f;
                if (near && lift > jumpY - 0.3f && lift < jumpY + reach) {
                    o.taken = true;
                    if (o.type == COIN) { coins++; Sfx.play("rr_coin", 1f + (coins % 5) * 0.03f, 0.6f); }
                    else { magnetT = 9f; Sfx.play("rr_power"); }
                }
                continue;
            }
            if (o.lane != pl) continue;
            boolean hit = switch (o.type) {
                case TRAIN -> true;
                case LOW -> jumpY < 0.62f;
                case HIGH -> rollT <= 0;
                default -> false;
            };
            if (hit) { crash(); return; }
        }
    }

    /** Switching into the side of a train: bounce back (twice in a row = caught out). */
    private static void checkSide() {
        for (Obj o : objs) {
            if (o.type == TRAIN && o.lane == lane && o.z < PZ + 0.2f && o.z + o.len > PZ - 0.2f) {
                lane += x < lane ? -1 : 1;
                shake = 1f;
                Sfx.play("error", 1f, 0.7f);
                if (stumbleT > 0) { crash(); return; }
                stumbleT = 3f;
                return;
            }
        }
    }

    private static void crash() {
        state = State.OVER;
        overT = 0;
        shake = 1.5f;
        bank += coins;
        if (score > best) { best = score; newBest = true; }
        save();
        Sfx.play("rr_crash");
        Sfx.play("rr_over", 1f, 0.7f);
    }

    private static void spawnRow(float z) {
        float gap = 11f + speed * 0.55f;
        nextRow = z + gap + rnd.nextFloat() * 4f;
        // keep at least one lane that can be passed without jumping or rolling
        int free = rnd.nextInt(3);
        int pattern = rnd.nextInt(10);
        for (int l = 0; l < 3; l++) {
            if (l == free) continue;
            int r = rnd.nextInt(10);
            if (pattern < 2 && r < 5) continue;          // sometimes only one lane is blocked
            Obj o = new Obj();
            o.lane = l; o.z = z;
            if (r < 5) {
                o.type = TRAIN;
                o.len = 7f + rnd.nextInt(3) * 3f;
                o.color = rnd.nextInt(4);
            } else if (r < 8) { o.type = LOW; o.len = 0.35f; }
            else { o.type = HIGH; o.len = 0.35f; }
            objs.add(o);
            if (o.type == LOW && rnd.nextBoolean()) coinLine(l, z - 2.2f, 4, 1.1f, true);
        }
        // coins along the free lane, and sometimes a magnet
        if (rnd.nextInt(3) > 0) coinLine(free, z - 3, 5 + rnd.nextInt(4), 1.4f, false);
        if (rnd.nextInt(14) == 0 && magnetT <= 0) {
            Obj m = new Obj(); m.type = MAGNET; m.lane = free; m.z = z + 4; m.len = 0.4f; objs.add(m);
        }
    }

    private static void coinLine(int l, float z, int n, float step, boolean arc) {
        for (int i = 0; i < n; i++) {
            Obj c = new Obj();
            c.type = COIN; c.lane = l; c.z = z + i * step; c.len = 0.3f; c.spin = i * 0.6f;
            c.color = arc ? 1 : 0;              // coins over a barrier float higher
            objs.add(c);
        }
    }

    // ------------------------------------------------------------------ projection
    private static float sc(float z) { return F / (Math.max(z, -F + 0.4f) + F); }

    private static float gy(float z) { return HY + (BOT - HY) * sc(z); }

    /** Screen x of a world x (lanes are 0, 1, 2); the camera follows you part of the way. */
    private static float sx(float wx, float z) { return (wx - 1f - (camX - 1f) * 0.6f) * LANE_PX * sc(z); }

    // ------------------------------------------------------------------ drawing
    static void draw(GuiGraphicsExtractor g, Identifier skin) {
        long now = System.nanoTime();
        float dt = lastNs == 0 ? 0 : Math.min(0.05f, (now - lastNs) / 1e9f);
        lastNs = now;
        load();
        if (state == State.RUN) update(dt);
        if (state == State.OVER) overT += dt;

        var pose = g.pose();
        pose.pushMatrix();
        if (shake > 0) pose.translate((float) Math.sin(now / 2e7) * shake * 1.2f, (float) Math.cos(now / 1.7e7) * shake * 0.8f);
        sky(g);
        ground(g);
        // far to near
        List<Obj> sorted = new ArrayList<>(objs);
        sorted.sort(Comparator.comparingDouble((Obj o) -> -o.z));
        boolean playerDrawn = false;
        for (Obj o : sorted) {
            if (!playerDrawn && o.z < PZ - 0.2f) { player(g, skin); playerDrawn = true; }
            if (o.z > FAR) continue;
            switch (o.type) {
                case TRAIN -> train(g, o);
                case LOW -> lowBarrier(g, o);
                case HIGH -> highBarrier(g, o);
                case COIN -> coin(g, o);
                case MAGNET -> magnet(g, o);
            }
        }
        if (!playerDrawn) player(g, skin);
        pose.popMatrix();
        hud(g);
    }

    private static void sky(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, HY - SY + 2, SR, 0xFF5AB4FF, 0xFFBFE3FF);
        // sun
        circle(g, SX + 52, SY + 16, 13, 0x55FFF3B0);
        circle(g, SX + 55, SY + 19, 7, 0xFFFFF0A0);
        // far city with parallax
        float par = -camX * 3f;
        int[] hs = {14, 22, 10, 26, 17, 12, 20, 9, 24, 15, 11, 19, 13};
        for (int i = 0; i < hs.length; i++) {
            float bx = SX - 8 + i * 8 + par;
            if (bx > SX + SW || bx + 7 < SX) continue;
            float x0 = Math.max(SX, bx), x1 = Math.min(SX + SW, bx + 7);
            ffill(g, x0, HY - hs[i], x1, HY, i % 2 == 0 ? 0xFF8FA9C4 : 0xFF7F99B5);
            for (int w = 3; w < hs[i] - 2; w += 4) ffill(g, Math.max(x0, bx + 1.5f), HY - hs[i] + w, Math.min(x1, bx + 2.5f), HY - hs[i] + w + 1, 0x66FFFFFF);
        }
        // clouds
        float cxl = SX + ((time * 2f) % 120f) - 20;
        rrect(g, cxl, SY + 18, 16, 4, 2, 0xCCFFFFFF, 0xCCFFFFFF);
        rrect(g, cxl + 4, SY + 15.5f, 8, 4, 2, 0xCCFFFFFF, 0xCCFFFFFF);
    }

    private static void ground(GuiGraphicsExtractor g) {
        float yEnd = SY + SH;
        for (float y = HY; y < yEnd; y += 0.5f) {
            float s = (y + 0.25f - HY) / (BOT - HY);
            if (s <= 0.001f) continue;
            float z = F / s - F;
            float stripe = ((z + dist) * 0.5f) % 2f;
            boolean dark = stripe < 1f;
            // wide area: walls/gravel either side, track bed
            float fog = Mth.clamp(z / FAR, 0f, 1f);
            int bed = lerpColor(dark ? 0xFF8A7D6C : 0xFF94877A, 0xFFB9C9D8, fog * 0.8f);
            int side = lerpColor(dark ? 0xFF6E7F62 : 0xFF768868, 0xFFB9C9D8, fog * 0.8f);
            float edgeL = sx(-0.62f, z), edgeR = sx(2.62f, z);
            ffill(g, SX, y, Math.max(SX, Math.min(SX + SW, edgeL)), y + 0.5f, side);
            ffill(g, Math.max(SX, edgeL), y, Math.min(SX + SW, edgeR), y + 0.5f, bed);
            ffill(g, Math.min(SX + SW, Math.max(SX, edgeR)), y, SX + SW, y + 0.5f, side);
            // sleepers + rails for each lane
            boolean sleeper = ((z + dist) * 1.6f) % 1f < 0.38f;
            for (int l = 0; l < 3; l++) {
                float c = sx(l, z), hw = 0.42f * LANE_PX * s;
                if (sleeper) ffill(g, clampX(c - hw), y, clampX(c + hw), y + 0.5f, lerpColor(0xFF6B4A2E, 0xFFB9C9D8, fog * 0.7f));
                float rw = Math.max(0.35f, 0.05f * LANE_PX * s);
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    float rx = c + sgn * 0.26f * LANE_PX * s;
                    ffill(g, clampX(rx - rw / 2), y, clampX(rx + rw / 2), y + 0.5f, lerpColor(0xFFD6D9DE, 0xFFB9C9D8, fog));
                }
            }
        }
        // poles along the sides
        for (int i = 0; i < 8; i++) {
            float z = 6f * i - (dist % 6f);
            if (z < 0.3f || z > FAR) continue;
            float s = sc(z);
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                float px = sx(sgn < 0 ? -1.1f : 3.1f, z);
                float h = 2.6f * H_PX * s, w = Math.max(0.4f, 0.12f * LANE_PX * s);
                float base = gy(z);
                if (px + w < SX || px - w > SX + SW) continue;
                ffill(g, clampX(px - w / 2), base - h, clampX(px + w / 2), base, 0xFF4A4F57);
                ffill(g, clampX(px - w * 2), base - h, clampX(px + w * 2), base - h + w, 0xFF4A4F57);
            }
        }
    }

    private static float clampX(float v) { return Mth.clamp(v, SX, SX + SW); }

    /** A box in the world: top face, the side facing the camera, then the front. */
    private static void box(GuiGraphicsExtractor g, int laneIdx, float z0, float len, float halfW, float y0, float h,
                            int front, int top, int sideCol) {
        float zn = Math.max(z0, 0.15f), zf = Math.min(z0 + len, FAR);
        if (zf <= zn) return;
        float sn = sc(zn), sf = sc(zf);
        float cn = sx(laneIdx, zn), cf = sx(laneIdx, zf);
        float gn = gy(zn), gf = gy(zf);
        float nL = cn - halfW * LANE_PX * sn, nR = cn + halfW * LANE_PX * sn;
        float fL = cf - halfW * LANE_PX * sf, fR = cf + halfW * LANE_PX * sf;
        float nT = gn - (y0 + h) * H_PX * sn, nB = gn - y0 * H_PX * sn;
        float fT = gf - (y0 + h) * H_PX * sf;
        float fB = gf - y0 * H_PX * sf;
        // top face (rows between far-top and near-top)
        if (nT > fT) {
            for (float y = fT; y < nT; y += 0.5f) {
                float t = (y - fT) / (nT - fT);
                ffill(g, clampX(Mth.lerp(t, fL, nL)), y, clampX(Mth.lerp(t, fR, nR)), y + 0.5f, top);
            }
        }
        // side face toward the camera centre
        float rel = laneIdx - 1f - (camX - 1f) * 0.6f;
        boolean leftSide = rel > 0.05f;      // object right of the camera -> we see its left side
        boolean rightSide = rel < -0.05f;
        if (leftSide || rightSide) {
            float xa = leftSide ? fL : fR, xb = leftSide ? nL : nR;
            float lo = Math.min(xa, xb), hi = Math.max(xa, xb);
            for (float xx = lo; xx < hi; xx += 0.5f) {
                float t = (xx - xa) / (xb - xa);
                float yt = Mth.lerp(t, fT, nT), yb = Mth.lerp(t, fB, nB);
                if (xx + 0.5f < SX || xx > SX + SW) continue;
                ffill(g, clampX(xx), yt, clampX(xx + 0.5f), yb, sideCol);
            }
        }
        // front face
        if (z0 >= 0.15f) ffill(g, clampX(nL), nT, clampX(nR), nB, front);
        lastBox[0] = nL; lastBox[1] = nT; lastBox[2] = nR; lastBox[3] = nB; lastBox[4] = sn;
    }

    private static final float[] lastBox = new float[5];

    private static final int[][] TRAIN_COLS = {
            {0xFF2F6FD6, 0xFF5B93F0, 0xFF1F4E9E}, {0xFFC9CDD4, 0xFFE4E7EC, 0xFF8E939C},
            {0xFFD9473A, 0xFFF06B5E, 0xFF9E2F25}, {0xFF2AA88A, 0xFF4FCBA9, 0xFF1C7862}};

    private static void train(GuiGraphicsExtractor g, Obj o) {
        int[] c = TRAIN_COLS[o.color];
        float fog = Mth.clamp(o.z / FAR, 0, 1) * 0.7f;
        int front = lerpColor(c[0], 0xFFB9C9D8, fog), top = lerpColor(c[1], 0xFFB9C9D8, fog), side = lerpColor(c[2], 0xFFB9C9D8, fog);
        box(g, o.lane, o.z, o.len, 0.44f, 0f, 1.75f, front, top, side);
        if (o.z < 0.15f) return;
        float l = lastBox[0], t = lastBox[1], r = lastBox[2], b = lastBox[3], s = lastBox[4];
        float w = r - l, h = b - t;
        // windscreen, stripe, lights, bumper
        ffill(g, clampX(l + w * 0.12f), t + h * 0.12f, clampX(r - w * 0.12f), t + h * 0.42f, lerpColor(0xFF1B2433, 0xFFB9C9D8, fog));
        ffill(g, clampX(l + w * 0.14f), t + h * 0.14f, clampX(l + w * 0.34f), t + h * 0.22f, 0x33FFFFFF);
        ffill(g, clampX(l), t + h * 0.55f, clampX(r), t + h * 0.62f, 0xCCFFFFFF);
        float lw = Math.max(0.6f, w * 0.1f);
        int light = o.speed > 0 ? 0xFFFFF4C2 : 0xFFFFE08A;
        ffill(g, clampX(l + w * 0.12f), t + h * 0.72f, clampX(l + w * 0.12f + lw), t + h * 0.72f + lw, light);
        ffill(g, clampX(r - w * 0.12f - lw), t + h * 0.72f, clampX(r - w * 0.12f), t + h * 0.72f + lw, light);
        ffill(g, clampX(l), b - h * 0.08f, clampX(r), b, 0xFF2A2C30);
        if (o.speed > 0 && s > 0.25f) text(g, "!", (l + r) / 2, t - 6 * s, 0xFFFF453A, 0.9f * s + 0.3f, true, 20);
    }

    private static void lowBarrier(GuiGraphicsExtractor g, Obj o) {
        float fog = Mth.clamp(o.z / FAR, 0, 1) * 0.7f;
        box(g, o.lane, o.z, o.len, 0.42f, 0.28f, 0.3f, lerpColor(0xFFF4F4F4, 0xFFB9C9D8, fog), 0xFFDDDDDD, 0xFFAAAAAA);
        if (o.z < 0.15f) return;
        float l = lastBox[0], t = lastBox[1], r = lastBox[2], b = lastBox[3];
        float w = r - l;
        for (int i = 0; i < 4; i += 2) ffill(g, clampX(l + w * i / 4f), t, clampX(l + w * (i + 1) / 4f), b, lerpColor(0xFFE0332B, 0xFFB9C9D8, fog));
        float gb = gy(o.z), pw = Math.max(0.4f, w * 0.06f);
        ffill(g, clampX(l + w * 0.1f), b, clampX(l + w * 0.1f + pw), gb, 0xFF55595F);
        ffill(g, clampX(r - w * 0.1f - pw), b, clampX(r - w * 0.1f), gb, 0xFF55595F);
    }

    private static void highBarrier(GuiGraphicsExtractor g, Obj o) {
        float fog = Mth.clamp(o.z / FAR, 0, 1) * 0.7f;
        box(g, o.lane, o.z, o.len, 0.46f, 0.95f, 0.42f, lerpColor(0xFFFFD60A, 0xFFB9C9D8, fog), 0xFFE8C000, 0xFFB89700);
        if (o.z < 0.15f) return;
        float l = lastBox[0], t = lastBox[1], r = lastBox[2], b = lastBox[3];
        float w = r - l;
        for (int i = 1; i < 6; i += 2) ffill(g, clampX(l + w * i / 6f), t, clampX(l + w * (i + 1) / 6f), b, lerpColor(0xFF1C1C1E, 0xFFB9C9D8, fog));
        float gb = gy(o.z), pw = Math.max(0.4f, w * 0.06f);
        ffill(g, clampX(l), b, clampX(l + pw), gb, 0xFF55595F);
        ffill(g, clampX(r - pw), b, clampX(r), gb, 0xFF55595F);
    }

    private static void coin(GuiGraphicsExtractor g, Obj o) {
        if (o.z < 0.2f) return;
        float s = sc(o.z);
        float lift = (o.color == 1 ? 1.25f : 0.45f) + (float) Math.sin(o.spin) * 0.05f;
        float cx = sx(o.lane, o.z), cy = gy(o.z) - lift * H_PX * s;
        float d = 0.42f * LANE_PX * s, wv = Math.max(0.25f, Math.abs((float) Math.cos(o.spin)));
        rrect(g, cx - d * wv / 2, cy - d / 2, d * wv, d, d / 2, 0xFFFFE066, 0xFFE0A100);
        if (wv > 0.4f) rrect(g, cx - d * wv * 0.28f, cy - d * 0.28f, d * wv * 0.56f, d * 0.56f, d * 0.28f, 0xFFFFC21A, 0xFFFFE680);
    }

    private static void magnet(GuiGraphicsExtractor g, Obj o) {
        if (o.z < 0.2f) return;
        float s = sc(o.z);
        float cx = sx(o.lane, o.z), cy = gy(o.z) - (0.6f + (float) Math.sin(o.spin) * 0.08f) * H_PX * s;
        float d = 0.5f * LANE_PX * s;
        circle(g, cx - d * 0.7f, cy - d * 0.7f, d * 1.4f, 0x55FFFFFF);
        rrect(g, cx - d / 2, cy - d / 2, d, d * 0.75f, d / 2, 0xFFFF3B30, 0xFFC9221A);
        ffill(g, cx - d / 2, cy + d * 0.1f, cx - d / 4, cy + d / 2, 0xFFDDDDDD);
        ffill(g, cx + d / 4, cy + d * 0.1f, cx + d / 2, cy + d / 2, 0xFFDDDDDD);
    }

    /** You, seen from behind, drawn from your own skin. */
    private static void player(GuiGraphicsExtractor g, Identifier skin) {
        float s = sc(PZ);
        float cx = sx(x, PZ), base = gy(PZ);
        float k = 1.18f * H_PX * s / 32f;                    // phone units per skin pixel
        // shadow on the ground
        float shw = 16 * k * (1f - Math.min(0.5f, jumpY * 0.3f));
        rrect(g, cx - shw / 2, base - 1.6f, shw, 3.2f, 1.6f, 0x44000000, 0x44000000);
        float feet = base - jumpY * H_PX * s;
        boolean rolling = rollT > 0;
        float squash = rolling ? 0.5f : 1f;
        float swing = state == State.RUN && jumpY <= 0.01f && !rolling ? (float) Math.sin(runPhase) : 0f;
        if (skin == null) {
            rrect(g, cx - 8 * k, feet - 32 * k * squash, 16 * k, 32 * k * squash, 3 * k, 0xFF3A7BD5, 0xFF234E8A);
            return;
        }
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(cx, feet);
        pose.scale(k / Q, k * squash / Q);
        int q = Q;
        // legs (back faces). Swinging legs look shorter from behind.
        float lsR = 12 * (1f - 0.22f * Math.max(0, swing)), lsL = 12 * (1f - 0.22f * Math.max(0, -swing));
        part(g, skin, 0, -12, 4, lsR, 12, 20, 4, 12, q);        // right leg (our right)
        part(g, skin, -4, -12, 4, lsL, 28, 52, 4, 12, q);       // left leg
        // body
        part(g, skin, -4, -24, 8, 12, 32, 20, 8, 12, q);
        // arms swing opposite to legs
        float aR = 12 * (1f - 0.2f * Math.max(0, -swing)), aL = 12 * (1f - 0.2f * Math.max(0, swing));
        if (vy > 0) { aR = 12; aL = 12; }
        float armUp = vy > 0 ? -3 : 0;
        part(g, skin, 4, -24 + armUp, 4, aR, 52, 20, 4, 12, q);    // right arm
        part(g, skin, -8, -24 + armUp, 4, aL, 44, 52, 4, 12, q);   // left arm
        // head + hat layer
        part(g, skin, -4, -32, 8, 8, 24, 8, 8, 8, q);
        part(g, skin, -4.5f, -32.5f, 9, 9, 56, 8, 8, 8, q);
        pose.popMatrix();
        if (magnetT > 0) {
            float a = 0.25f + 0.15f * (float) Math.sin(time * 10);
            circle(g, cx - 13 * k, feet - 30 * k * squash, 26 * k, alpha(0xFFFF3B30, a * 0.4f));
        }
    }

    /** One body part: (x, y, w, h) in skin pixels relative to the feet, from texture region (u, v, rw, rh). */
    private static void part(GuiGraphicsExtractor g, Identifier skin, float x, float y, float w, float h,
                             int u, int v, int rw, int rh, int q) {
        int px = Math.round(x * q), py = Math.round(y * q);     // parts hang from their top (hip / shoulder)
        int pw = Math.max(1, Math.round(w * q)), ph = Math.max(1, Math.round(h * q));
        g.blit(RenderPipelines.GUI_TEXTURED, skin, px, py, (float) u, (float) v, pw, ph, rw, rh, 64, 64);
    }

    // ------------------------------------------------------------------ overlay
    private static void hud(GuiGraphicsExtractor g) {
        if (state == State.RUN || state == State.PAUSED) {
            glass(g, SX + 4, SY + 13, 30, 9, 4.5f, 0x66000000);
            rrect(g, SX + 6, SY + 14.5f, 6, 6, 3, 0xFFFFE066, 0xFFE0A100);
            text(g, String.valueOf(coins), SX + 14, SY + 15.4f, 0xFFFFFFFF, 0.55f, false, 19);
            glass(g, SX + SW - 36, SY + 13, 32, 9, 4.5f, 0x66000000);
            text(g, String.format("%06d", score), SX + SW - 20, SY + 15.4f, 0xFFFFFFFF, 0.55f, true, 30);
            if (magnetT > 0) {
                rrect(g, SX + 4, SY + 24, 30 * Math.min(1f, magnetT / 9f), 2, 1, 0xFFFF3B30, 0xFFFF3B30);
            }
        }
        if (state == State.MENU) menu(g);
        else if (state == State.PAUSED) panel(g, "Paused", "Tap to keep running", false);
        else if (state == State.OVER) panel(g, newBest ? "New best!" : "Caught out!", "Tap to run again", true);
        if (state != State.RUN && !Phone.touchMode)
            text(g, "Press G to play", 0, SY + 172, 0xFFFFFFFF, 0.5f, true, SW - 8);
    }

    private static void menu(GuiGraphicsExtractor g) {
        rrect(g, SX, SY, SW, SH, SR, 0x55000000, 0x22000000);
        float bob = (float) Math.sin(System.currentTimeMillis() / 300.0) * 1.2f;
        shadowText(g, "RAIL", 0, SY + 28 + bob, 0xFFFFD60A, 2.3f, SW - 6);
        shadowText(g, "RUSH", 0, SY + 46 + bob, 0xFFFF6B3D, 2.3f, SW - 6);
        text(g, "Best  " + best, 0, SY + 70, 0xFFFFFFFF, 0.6f, true, SW - 10);
        rrect(g, -12, SY + 79, 5, 5, 2.5f, 0xFFFFE066, 0xFFE0A100);
        text(g, String.valueOf(bank), -5, SY + 79.6f, 0xFFFFE066, 0.55f, false, 30);
        float pulse = 0.6f + 0.4f * (float) Math.sin(System.currentTimeMillis() / 250.0);
        shadow(g, -24, SY + 118, 48, 14, 7, 2f, 80);
        rrect(g, -24, SY + 118, 48, 14, 7, alpha(0xFF34C759, 0.85f + 0.15f * pulse), 0xFF248A3D);
        text(g, "PLAY", 0, SY + 122, 0xFFFFFFFF, 0.8f, true, 44);
        text(g, "A/D lanes   W jump   S roll", 0, SY + 138, 0xDDFFFFFF, 0.38f, true, SW - 6);
        text(g, "or tap left/right, swipe", 0, SY + 143, 0xAAFFFFFF, 0.38f, true, SW - 6);
        homeButton(g);
    }

    private static void panel(GuiGraphicsExtractor g, String title, String hint, boolean over) {
        rrect(g, SX, SY, SW, SH, SR, 0x77000000, 0x55000000);
        shadow(g, SX + 8, SY + 50, SW - 16, 66, 10, 3f, 110);
        glass(g, SX + 8, SY + 50, SW - 16, 66, 10, 0xD8222226);
        float pop = over ? Math.min(1f, overT * 4f) : 1f;
        text(g, title, 0, SY + 56, newBest && over ? 0xFFFFD60A : 0xFFFFFFFF, 1.0f * (0.6f + 0.4f * pop), true, SW - 20);
        text(g, "Score", SX + 14, SY + 72, 0x99FFFFFF, 0.5f, false, 30);
        text(g, String.valueOf(score), SX + SW - 14 - 30, SY + 72, 0xFFFFFFFF, 0.5f, false, 30);
        text(g, "Coins", SX + 14, SY + 81, 0x99FFFFFF, 0.5f, false, 30);
        text(g, String.valueOf(coins), SX + SW - 14 - 30, SY + 81, 0xFFFFE066, 0.5f, false, 30);
        text(g, "Best", SX + 14, SY + 90, 0x99FFFFFF, 0.5f, false, 30);
        text(g, String.valueOf(best), SX + SW - 14 - 30, SY + 90, 0xFFFFFFFF, 0.5f, false, 30);
        text(g, hint, 0, SY + 104, 0xFF64D2FF, 0.5f, true, SW - 20);
        homeButton(g);
    }

    private static void homeButton(GuiGraphicsExtractor g) {
        glass(g, -14, SY + 152, 28, 10, 5, 0x55FFFFFF);
        text(g, "Home", 0, SY + 154.5f, 0xFFFFFFFF, 0.5f, true, 26);
        hit("rr:home", -14, SY + 152, 28, 10);
    }

    // ------------------------------------------------------------------ home screen icon
    static void icon(GuiGraphicsExtractor g, float x, float y, int s) {
        rrect(g, x, y, s, s, s * 0.25f, 0xFFFFB340, 0xFFFF6B3D);
        float cx = x + s / 2f;
        // tracks running into the distance
        for (float yy = y + s * 0.45f; yy < y + s - 1; yy += 0.5f) {
            float t = (yy - y - s * 0.45f) / (s * 0.55f);
            float half = 0.8f + t * s * 0.32f;
            ffill(g, cx - half - 0.4f, yy, cx - half + 0.4f, yy + 0.5f, 0xFFFFFFFF);
            ffill(g, cx + half - 0.4f, yy, cx + half + 0.4f, yy + 0.5f, 0xFFFFFFFF);
            if ((int) (yy * 2) % 3 == 0) ffill(g, cx - half, yy, cx + half, yy + 0.4f, 0x88FFFFFF);
        }
        // coin
        rrect(g, cx - 2.6f, y + 2.2f, 5.2f, 5.2f, 2.6f, 0xFFFFF3A0, 0xFFFFC21A);
        rrect(g, cx - 1.3f, y + 3.5f, 2.6f, 2.6f, 1.3f, 0xFFFFC21A, 0xFFFFF3A0);
    }
}
