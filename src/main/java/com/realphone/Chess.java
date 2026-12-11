package com.realphone;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Full chess rules: castling, en passant, promotion, check / checkmate / stalemate,
 * plus a small alpha-beta engine. Squares are rank*8+file (0 = a1, 63 = h8).
 * Pieces: 1 pawn, 2 knight, 3 bishop, 4 rook, 5 queen, 6 king (white positive, black negative).
 * A move is encoded as from | to << 6 | promotionPiece << 12.
 */
public final class Chess {
    public final int[] b = new int[64];
    public boolean white = true;      // side to move
    public int castle = 15;           // 1 white short, 2 white long, 4 black short, 8 black long
    public int ep = -1;               // en passant target square

    private static final int[] KN_F = {1, 2, 2, 1, -1, -2, -2, -1};
    private static final int[] KN_R = {2, 1, -1, -2, -2, -1, 1, 2};
    private static final int[] DIAG_F = {1, 1, -1, -1}, DIAG_R = {1, -1, 1, -1};
    private static final int[] STR_F = {1, -1, 0, 0}, STR_R = {0, 0, 1, -1};
    private static final int[] VAL = {0, 100, 320, 330, 500, 900, 0};

    public Chess() {
        int[] back = {4, 2, 3, 5, 6, 3, 2, 4};
        for (int f = 0; f < 8; f++) { b[f] = back[f]; b[8 + f] = 1; b[48 + f] = -1; b[56 + f] = -back[f]; }
    }

    private Chess(Chess o) {
        System.arraycopy(o.b, 0, b, 0, 64);
        white = o.white; castle = o.castle; ep = o.ep;
    }

    public Chess copy() { return new Chess(this); }

    public boolean attacked(int sq, boolean byWhite) {
        int f = sq & 7, r = sq >> 3;
        int pr = byWhite ? r - 1 : r + 1, pawn = byWhite ? 1 : -1;
        if (pr >= 0 && pr < 8) for (int df = -1; df <= 1; df += 2) {
            int pf = f + df;
            if (pf >= 0 && pf < 8 && b[pr * 8 + pf] == pawn) return true;
        }
        int kn = byWhite ? 2 : -2;
        for (int i = 0; i < 8; i++) {
            int nf = f + KN_F[i], nr = r + KN_R[i];
            if (nf >= 0 && nf < 8 && nr >= 0 && nr < 8 && b[nr * 8 + nf] == kn) return true;
        }
        int king = byWhite ? 6 : -6;
        for (int dr = -1; dr <= 1; dr++) for (int df = -1; df <= 1; df++) {
            if (dr == 0 && df == 0) continue;
            int nf = f + df, nr = r + dr;
            if (nf >= 0 && nf < 8 && nr >= 0 && nr < 8 && b[nr * 8 + nf] == king) return true;
        }
        int bi = byWhite ? 3 : -3, ro = byWhite ? 4 : -4, qu = byWhite ? 5 : -5;
        for (int d = 0; d < 4; d++) {
            int nf = f + DIAG_F[d], nr = r + DIAG_R[d];
            while (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) {
                int p = b[nr * 8 + nf];
                if (p != 0) { if (p == bi || p == qu) return true; break; }
                nf += DIAG_F[d]; nr += DIAG_R[d];
            }
            nf = f + STR_F[d]; nr = r + STR_R[d];
            while (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) {
                int p = b[nr * 8 + nf];
                if (p != 0) { if (p == ro || p == qu) return true; break; }
                nf += STR_F[d]; nr += STR_R[d];
            }
        }
        return false;
    }

    public int kingSq(boolean w) {
        int k = w ? 6 : -6;
        for (int i = 0; i < 64; i++) if (b[i] == k) return i;
        return -1;
    }

    public boolean inCheck(boolean w) {
        int k = kingSq(w);
        return k >= 0 && attacked(k, !w);
    }

    private static void mv(List<Integer> l, int from, int to) { l.add(from | (to << 6)); }

    private void pawnMove(List<Integer> l, int from, int to, int toRank) {
        if (toRank == 7 || toRank == 0) { for (int pr : new int[]{5, 4, 3, 2}) l.add(from | (to << 6) | (pr << 12)); }
        else mv(l, from, to);
    }

    private List<Integer> pseudo() {
        List<Integer> l = new ArrayList<>(48);
        for (int sq = 0; sq < 64; sq++) {
            int p = b[sq];
            if (p == 0 || (p > 0) != white) continue;
            int t = Math.abs(p), f = sq & 7, r = sq >> 3;
            switch (t) {
                case 1 -> {
                    int dir = white ? 1 : -1, nr = r + dir;
                    if (nr >= 0 && nr < 8) {
                        int to = nr * 8 + f;
                        if (b[to] == 0) {
                            pawnMove(l, sq, to, nr);
                            int start = white ? 1 : 6;
                            if (r == start && b[(r + 2 * dir) * 8 + f] == 0) mv(l, sq, (r + 2 * dir) * 8 + f);
                        }
                        for (int df = -1; df <= 1; df += 2) {
                            int nf = f + df;
                            if (nf < 0 || nf > 7) continue;
                            int c = nr * 8 + nf;
                            if ((b[c] != 0 && (b[c] > 0) != white) || c == ep) pawnMove(l, sq, c, nr);
                        }
                    }
                }
                case 2 -> {
                    for (int i = 0; i < 8; i++) {
                        int nf = f + KN_F[i], nr = r + KN_R[i];
                        if (nf < 0 || nf > 7 || nr < 0 || nr > 7) continue;
                        int to = nr * 8 + nf;
                        if (b[to] == 0 || (b[to] > 0) != white) mv(l, sq, to);
                    }
                }
                case 3, 4, 5 -> {
                    for (int d = 0; d < 4; d++) {
                        if (t != 4) slide(l, sq, f, r, DIAG_F[d], DIAG_R[d]);
                        if (t != 3) slide(l, sq, f, r, STR_F[d], STR_R[d]);
                    }
                }
                case 6 -> {
                    for (int dr = -1; dr <= 1; dr++) for (int df = -1; df <= 1; df++) {
                        if (dr == 0 && df == 0) continue;
                        int nf = f + df, nr = r + dr;
                        if (nf < 0 || nf > 7 || nr < 0 || nr > 7) continue;
                        int to = nr * 8 + nf;
                        if (b[to] == 0 || (b[to] > 0) != white) mv(l, sq, to);
                    }
                    int base = white ? 0 : 56, rook = white ? 4 : -4;
                    if (sq == base + 4 && !attacked(sq, !white)) {
                        int ks = white ? 1 : 4, qs = white ? 2 : 8;
                        if ((castle & ks) != 0 && b[base + 5] == 0 && b[base + 6] == 0 && b[base + 7] == rook
                                && !attacked(base + 5, !white) && !attacked(base + 6, !white)) mv(l, sq, base + 6);
                        if ((castle & qs) != 0 && b[base + 3] == 0 && b[base + 2] == 0 && b[base + 1] == 0 && b[base] == rook
                                && !attacked(base + 3, !white) && !attacked(base + 2, !white)) mv(l, sq, base + 2);
                    }
                }
                default -> {}
            }
        }
        return l;
    }

    private void slide(List<Integer> l, int sq, int f, int r, int df, int dr) {
        int nf = f + df, nr = r + dr;
        while (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) {
            int to = nr * 8 + nf;
            if (b[to] == 0) mv(l, sq, to);
            else { if ((b[to] > 0) != white) mv(l, sq, to); break; }
            nf += df; nr += dr;
        }
    }

    /** Returns the position after playing move m (this object is not modified). */
    public Chess make(int m) {
        Chess c = copy();
        int from = m & 63, to = (m >> 6) & 63, promo = (m >> 12) & 7;
        int p = b[from], t = Math.abs(p);
        boolean w = p > 0;
        int captured = b[to];
        c.b[from] = 0;
        if (t == 1 && to == ep && captured == 0 && (from & 7) != (to & 7)) c.b[w ? to - 8 : to + 8] = 0;
        c.b[to] = promo != 0 ? (w ? promo : -promo) : p;
        if (t == 6 && Math.abs((to & 7) - (from & 7)) == 2) {
            int base = w ? 0 : 56;
            if ((to & 7) == 6) { c.b[base + 5] = c.b[base + 7]; c.b[base + 7] = 0; }
            else { c.b[base + 3] = c.b[base]; c.b[base] = 0; }
        }
        if (t == 6) c.castle &= w ? ~3 : ~12;
        if (from == 0 || to == 0) c.castle &= ~2;
        if (from == 7 || to == 7) c.castle &= ~1;
        if (from == 56 || to == 56) c.castle &= ~8;
        if (from == 63 || to == 63) c.castle &= ~4;
        c.ep = (t == 1 && Math.abs(to - from) == 16) ? (from + to) / 2 : -1;
        c.white = !white;
        return c;
    }

    public List<Integer> legal() {
        List<Integer> out = new ArrayList<>();
        for (int m : pseudo()) if (!make(m).inCheck(white)) out.add(m);
        return out;
    }

    // ------------------------------------------------------------ engine
    private int eval() {
        int s = 0;
        for (int sq = 0; sq < 64; sq++) {
            int p = b[sq];
            if (p == 0) continue;
            int t = Math.abs(p), f = sq & 7, r = sq >> 3, rr = p > 0 ? r : 7 - r;
            int cen = (7 - Math.abs(2 * f - 7)) + (7 - Math.abs(2 * r - 7));   // 0..14
            int v = VAL[t];
            switch (t) {
                case 1 -> v += rr * 7 + (rr >= 3 ? cen : 0);
                case 2 -> v += cen * 4;
                case 3 -> v += cen * 3;
                case 4 -> v += (rr == 6 ? 15 : 0);
                case 5 -> v += cen;
                case 6 -> v += (rr == 0 && (f <= 2 || f >= 6)) ? 18 : 0;
                default -> {}
            }
            s += p > 0 ? v : -v;
        }
        return white ? s : -s;
    }

    private int orderScore(int m) {
        int from = m & 63, to = (m >> 6) & 63;
        int victim = Math.abs(b[to]);
        int s = victim > 0 ? 10 * VAL[victim] - VAL[Math.abs(b[from])] / 10 : 0;
        if (((m >> 12) & 7) == 5) s += 800;
        return s;
    }

    private int quiesce(int alpha, int beta, int d) {
        int stand = eval();
        if (stand >= beta) return beta;
        if (d >= 4) return stand;
        if (stand > alpha) alpha = stand;
        List<Integer> caps = new ArrayList<>();
        for (int m : pseudo()) if (b[(m >> 6) & 63] != 0) caps.add(m);
        caps.sort((x, y) -> orderScore(y) - orderScore(x));
        for (int m : caps) {
            Chess c = make(m);
            if (c.inCheck(white)) continue;
            int v = -c.quiesce(-beta, -alpha, d + 1);
            if (v >= beta) return beta;
            if (v > alpha) alpha = v;
        }
        return alpha;
    }

    private int search(int depth, int alpha, int beta, int ply) {
        if (depth == 0) return quiesce(alpha, beta, 0);
        List<Integer> moves = legal();
        if (moves.isEmpty()) return inCheck(white) ? -100000 + ply : 0;
        moves.sort((x, y) -> orderScore(y) - orderScore(x));
        for (int m : moves) {
            int v = -make(m).search(depth - 1, -beta, -alpha, ply + 1);
            if (v >= beta) return beta;
            if (v > alpha) alpha = v;
        }
        return alpha;
    }

    /** Best move for the side to move, or -1 if there is none. {@code noise} makes weaker, less predictable play. */
    public int best(int depth, Random rnd, int noise) {
        List<Integer> moves = legal();
        if (moves.isEmpty()) return -1;
        moves.sort((x, y) -> orderScore(y) - orderScore(x));
        int bestMove = moves.get(0), bestScore = Integer.MIN_VALUE;
        for (int m : moves) {
            int v = -make(m).search(depth - 1, -1000000, 1000000, 1);
            if (noise > 0) v += rnd.nextInt(noise);
            if (v > bestScore) { bestScore = v; bestMove = m; }
        }
        return bestMove;
    }
}
