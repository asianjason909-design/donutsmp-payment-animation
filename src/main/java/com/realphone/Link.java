package com.realphone;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * A direct UDP link between two players' computers (no server involved).
 * Both sides learn their public address with STUN, swap it through the private-message signal,
 * and then send packets at each other at the same time ("hole punching") so both routers let the traffic in.
 * Carries video frames, voice and reliable chunks of data (photos).
 */
final class Link {
    static final int MAGIC = 0xA7;
    static final int T_PUNCH = 0, T_PUNCH_ACK = 1, T_VIDEO = 2, T_AUDIO = 3, T_DATA = 4, T_ACK = 5, T_BYE = 6;
    static final int CHUNK = 1000;
    private static final String[] STUN = {"stun.l.google.com:19302", "stun1.l.google.com:19302", "stun.cloudflare.com:3478"};

    final DatagramSocket sock;
    private final int session;
    private volatile List<InetSocketAddress> candidates = List.of();
    private volatile InetSocketAddress remote;
    private volatile boolean closed;
    private volatile boolean connected;
    private long punchUntil;

    Consumer<byte[]> onVideo = b -> {};
    Consumer<byte[]> onAudio = b -> {};
    Consumer<byte[]> onData = b -> {};
    Runnable onConnected = () -> {};
    Runnable onBye = () -> {};

    // reliable sending / receiving
    private static final class Out { byte[][] chunks; boolean[] acked; long started; int left; }
    private static final class In { byte[][] chunks; int got; }
    private final Map<Integer, Out> outgoing = new ConcurrentHashMap<>();
    private final Map<Integer, In> incoming = new HashMap<>();
    private final Set<Integer> finished = new HashSet<>();
    private int nextMsg = new Random().nextInt(1 << 20);
    private int videoFrame;
    private int curFrame = -1, curCnt, curGot;
    private byte[][] curParts;

    /** Opens a socket on any free port. {@code sessionId} must be the same text on both sides. */
    Link(String sessionId) throws SocketException {
        this(new DatagramSocket(), sessionId);
    }

    Link(DatagramSocket s, String sessionId) {
        this.sock = s;
        this.session = sessionId.hashCode();
        Thread rx = new Thread(this::receiveLoop, "realphone-link-rx");
        rx.setDaemon(true);
        rx.start();
        Thread tx = new Thread(this::timerLoop, "realphone-link-timer");
        tx.setDaemon(true);
        tx.start();
    }

    boolean connected() { return connected; }

    // ------------------------------------------------------------ addresses
    /** 6 bytes (IPv4 + port) as 10 base-36 characters. */
    static String encode(InetSocketAddress a) {
        byte[] ip = a.getAddress().getAddress();
        long v = 0;
        for (int i = 0; i < 4; i++) v = (v << 8) | (ip[i] & 0xFF);
        v = (v << 16) | (a.getPort() & 0xFFFF);
        String s = Long.toString(v, 36);
        return "0".repeat(10 - s.length()) + s;
    }

    static InetSocketAddress decode(String code) throws UnknownHostException {
        long v = Long.parseLong(code, 36);
        int port = (int) (v & 0xFFFF);
        long ip = v >>> 16;
        byte[] b = {(byte) (ip >> 24), (byte) (ip >> 16), (byte) (ip >> 8), (byte) ip};
        return new InetSocketAddress(InetAddress.getByAddress(b), port);
    }

    /** Public address (via STUN) followed by the LAN address, 20 characters. Null if STUN failed. */
    String discover() {
        InetSocketAddress pub = null;
        for (String hostPort : STUN) {
            try {
                String[] hp = hostPort.split(":");
                pub = stun(new InetSocketAddress(InetAddress.getByName(hp[0]), Integer.parseInt(hp[1])));
                if (pub != null) break;
            } catch (Exception ignored) {}
        }
        if (pub == null) return null;
        InetSocketAddress lan = localAddress();
        return encode(pub) + encode(lan != null ? lan : pub);
    }

    private InetSocketAddress localAddress() {
        try (DatagramSocket probe = new DatagramSocket()) {
            probe.connect(InetAddress.getByAddress(new byte[]{8, 8, 8, 8}), 9);
            InetAddress a = probe.getLocalAddress();
            if (a instanceof Inet4Address && !a.isAnyLocalAddress()) return new InetSocketAddress(a, sock.getLocalPort());
        } catch (Exception ignored) {}
        return null;
    }

    private final Object stunLock = new Object();
    private volatile byte[] stunTxn;
    private volatile InetSocketAddress stunResult;

    private InetSocketAddress stun(InetSocketAddress server) throws IOException, InterruptedException {
        byte[] txn = new byte[12];
        new Random().nextBytes(txn);
        ByteBuffer b = ByteBuffer.allocate(20);
        b.putShort((short) 0x0001).putShort((short) 0).putInt(0x2112A442).put(txn);
        stunTxn = txn;
        stunResult = null;
        for (int attempt = 0; attempt < 3 && stunResult == null; attempt++) {
            sock.send(new DatagramPacket(b.array(), 20, server));
            synchronized (stunLock) { stunLock.wait(700); }
        }
        stunTxn = null;
        return stunResult;
    }

    private void parseStun(byte[] d, int len) {
        if (len < 20 || stunTxn == null) return;
        ByteBuffer b = ByteBuffer.wrap(d, 0, len);
        int type = b.getShort() & 0xFFFF;
        int mlen = b.getShort() & 0xFFFF;
        int cookie = b.getInt();
        byte[] txn = new byte[12];
        b.get(txn);
        if (type != 0x0101 || cookie != 0x2112A442 || !Arrays.equals(txn, stunTxn)) return;
        int end = Math.min(len, 20 + mlen);
        while (b.position() + 4 <= end) {
            int at = b.getShort() & 0xFFFF, al = b.getShort() & 0xFFFF;
            int start = b.position();
            if ((at == 0x0020 || at == 0x0001) && al >= 8 && b.get(start + 1) == 1) {
                int port = b.getShort(start + 2) & 0xFFFF;
                int ip = b.getInt(start + 4);
                if (at == 0x0020) { port ^= 0x2112; ip ^= 0x2112A442; }
                byte[] ipb = {(byte) (ip >> 24), (byte) (ip >> 16), (byte) (ip >> 8), (byte) ip};
                try { stunResult = new InetSocketAddress(InetAddress.getByAddress(ipb), port); } catch (UnknownHostException ignored) {}
                synchronized (stunLock) { stunLock.notifyAll(); }
                return;
            }
            b.position(Math.min(end, start + ((al + 3) & ~3)));
        }
    }

    // ------------------------------------------------------------ connecting
    /** Starts sending punch packets at the other player's addresses (the 20-character code from {@link #discover()}). */
    void connect(String code) throws UnknownHostException {
        List<InetSocketAddress> c = new ArrayList<>();
        c.add(decode(code.substring(0, 10)));
        if (code.length() >= 20) {
            InetSocketAddress lan = decode(code.substring(10, 20));
            if (!c.contains(lan)) c.add(lan);
        }
        connect(c);
    }

    void connect(List<InetSocketAddress> addrs) {
        candidates = List.copyOf(addrs);
        punchUntil = System.currentTimeMillis() + 20000;
        punchNow();
    }

    private void punchNow() {
        byte[] p = header(T_PUNCH, 4);
        ByteBuffer.wrap(p, 2, 4).putInt(session);
        for (InetSocketAddress a : candidates) rawSend(p, a);
    }

    private byte[] header(int type, int extra) {
        byte[] p = new byte[2 + extra];
        p[0] = (byte) MAGIC;
        p[1] = (byte) type;
        return p;
    }

    private void rawSend(byte[] p, InetSocketAddress to) {
        if (closed || to == null) return;
        try { sock.send(new DatagramPacket(p, p.length, to)); } catch (IOException ignored) {}
    }

    private void send(byte[] p) { rawSend(p, remote); }

    // ------------------------------------------------------------ sending media
    void sendVideo(byte[] jpeg) {
        if (!connected) return;
        int cnt = Math.max(1, (jpeg.length + CHUNK - 1) / CHUNK);
        if (cnt > 255) return;
        int frame = (videoFrame++) & 0xFFFF;
        for (int i = 0; i < cnt; i++) {
            int off = i * CHUNK, n = Math.min(CHUNK, jpeg.length - off);
            byte[] p = header(T_VIDEO, 4 + n);
            p[2] = (byte) (frame >> 8); p[3] = (byte) frame; p[4] = (byte) i; p[5] = (byte) cnt;
            System.arraycopy(jpeg, off, p, 6, n);
            send(p);
        }
    }

    void sendAudio(byte[] ulaw, int len) {
        if (!connected) return;
        byte[] p = header(T_AUDIO, len);
        System.arraycopy(ulaw, 0, p, 2, len);
        send(p);
    }

    /** Reliable: resent until the other side confirms every piece. */
    void sendData(byte[] data) {
        Out o = new Out();
        int cnt = Math.max(1, (data.length + CHUNK - 1) / CHUNK);
        o.chunks = new byte[cnt][];
        o.acked = new boolean[cnt];
        o.left = cnt;
        o.started = System.currentTimeMillis();
        for (int i = 0; i < cnt; i++) o.chunks[i] = Arrays.copyOfRange(data, i * CHUNK, Math.min(data.length, (i + 1) * CHUNK));
        outgoing.put(nextMsg++, o);
    }

    boolean sendingData() { return !outgoing.isEmpty(); }

    private void sendChunk(int msg, Out o, int i) {
        byte[] c = o.chunks[i];
        byte[] p = header(T_DATA, 8 + c.length);
        ByteBuffer.wrap(p, 2, 8).putInt(msg).putShort((short) i).putShort((short) o.chunks.length);
        System.arraycopy(c, 0, p, 10, c.length);
        send(p);
    }

    // ------------------------------------------------------------ loops
    private void timerLoop() {
        int tick = 0;
        while (!closed) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            tick++;
            long now = System.currentTimeMillis();
            if (!connected && now < punchUntil && tick % 2 == 0) punchNow();
            if (connected && tick % 20 == 0) {          // keeps the router's hole open
                byte[] p = header(T_PUNCH, 4);
                ByteBuffer.wrap(p, 2, 4).putInt(session);
                send(p);
            }
            if (connected && tick % 2 == 0) {
                for (Iterator<Map.Entry<Integer, Out>> it = outgoing.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<Integer, Out> e = it.next();
                    Out o = e.getValue();
                    if (now - o.started > 60000) { it.remove(); continue; }
                    int sent = 0;
                    for (int i = 0; i < o.chunks.length && sent < 60; i++) {
                        if (!o.acked[i]) { sendChunk(e.getKey(), o, i); sent++; }
                    }
                }
            }
        }
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        while (!closed) {
            try {
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                sock.receive(dp);
                handle((InetSocketAddress) dp.getSocketAddress(), buf, dp.getLength());
            } catch (IOException e) {
                if (closed) return;
            } catch (RuntimeException ignored) {}
        }
    }

    private void handle(InetSocketAddress from, byte[] d, int len) {
        if (len >= 20 && (d[0] & 0xFF) == 0x01) { parseStun(d, len); return; }
        if (len < 2 || (d[0] & 0xFF) != MAGIC) return;
        int type = d[1] & 0xFF;
        if (type == T_PUNCH || type == T_PUNCH_ACK) {
            if (len < 6 || ByteBuffer.wrap(d, 2, 4).getInt() != session) return;
            if (remote == null || !connected) remote = from;
            if (type == T_PUNCH) {
                byte[] p = header(T_PUNCH_ACK, 4);
                ByteBuffer.wrap(p, 2, 4).putInt(session);
                rawSend(p, from);
            } else if (!connected) {
                remote = from;
                connected = true;
                onConnected.run();
            }
            return;
        }
        if (!connected || !from.equals(remote)) return;
        switch (type) {
            case T_VIDEO -> {
                if (len < 7) return;
                int frame = ((d[2] & 0xFF) << 8) | (d[3] & 0xFF), idx = d[4] & 0xFF, cnt = d[5] & 0xFF;
                if (cnt == 0 || idx >= cnt) return;
                if (frame != curFrame) {
                    if (curFrame >= 0 && (short) (frame - curFrame) < 0) return;      // an old frame
                    curFrame = frame; curCnt = cnt; curGot = 0; curParts = new byte[cnt][];
                }
                if (cnt != curCnt || curParts[idx] != null) return;
                curParts[idx] = Arrays.copyOfRange(d, 6, len);
                if (++curGot == curCnt) {
                    int total = 0;
                    for (byte[] x : curParts) total += x.length;
                    byte[] all = new byte[total];
                    int o = 0;
                    for (byte[] x : curParts) { System.arraycopy(x, 0, all, o, x.length); o += x.length; }
                    onVideo.accept(all);
                }
            }
            case T_AUDIO -> onAudio.accept(Arrays.copyOfRange(d, 2, len));
            case T_DATA -> {
                if (len < 10) return;
                ByteBuffer b = ByteBuffer.wrap(d, 2, 8);
                int msg = b.getInt(), idx = b.getShort() & 0xFFFF, cnt = b.getShort() & 0xFFFF;
                if (cnt == 0 || idx >= cnt || cnt > 2000) return;
                byte[] ack = header(T_ACK, 6);
                ByteBuffer.wrap(ack, 2, 6).putInt(msg).putShort((short) idx);
                send(ack);
                if (finished.contains(msg)) return;
                In in = incoming.computeIfAbsent(msg, k -> { In n = new In(); n.chunks = new byte[cnt][]; return n; });
                if (in.chunks.length != cnt || in.chunks[idx] != null) return;
                in.chunks[idx] = Arrays.copyOfRange(d, 10, len);
                if (++in.got == cnt) {
                    incoming.remove(msg);
                    finished.add(msg);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    for (byte[] x : in.chunks) bo.write(x, 0, x.length);
                    onData.accept(bo.toByteArray());
                }
            }
            case T_ACK -> {
                if (len < 8) return;
                ByteBuffer b = ByteBuffer.wrap(d, 2, 6);
                int msg = b.getInt(), idx = b.getShort() & 0xFFFF;
                Out o = outgoing.get(msg);
                if (o == null || idx >= o.chunks.length || o.acked[idx]) return;
                o.acked[idx] = true;
                if (--o.left == 0) outgoing.remove(msg);
            }
            case T_BYE -> onBye.run();
            default -> {}
        }
    }

    void bye() {
        if (connected) { byte[] p = header(T_BYE, 0); send(p); send(p); }
    }

    void close() {
        closed = true;
        connected = false;
        sock.close();
    }
}
