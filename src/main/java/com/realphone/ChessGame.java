package com.realphone;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;

/** The chess app's state: you vs the computer, or you vs a friend over {@link PhoneNet}. */
public final class ChessGame {
    public static Chess pos = new Chess();
    public static int sel = -1, lastFrom = -1, lastTo = -1;
    public static final List<Integer> targets = new ArrayList<>();
    public static final List<Integer> capByWhite = new ArrayList<>();   // black pieces white has taken
    public static final List<Integer> capByBlack = new ArrayList<>();   // white pieces black has taken
    public static int level = 1;                                        // 0 easy, 1 medium, 2 hard
    public static boolean over, aiPending;
    public static boolean online, myWhite = true;
    public static String opponent = "Computer", gid;
    public static String status = "Your move";
    private static int aiDelay;
    private static final Random RND = new Random();

    private record Snap(Chess pos, int lf, int lt, List<Integer> cw, List<Integer> cb) {}
    private static final Deque<Snap> UNDO = new ArrayDeque<>();

    private ChessGame() {}

    public static String levelName() { return level == 0 ? "Easy" : level == 1 ? "Medium" : "Hard"; }

    public static void cycleLevel() { level = (level + 1) % 3; Sfx.play("chess_select"); }

    private static void reset() {
        pos = new Chess();
        sel = lastFrom = lastTo = -1;
        targets.clear(); capByWhite.clear(); capByBlack.clear(); UNDO.clear();
        over = false; aiPending = false;
    }

    /** New game against the computer (you are white). */
    public static void newGame() {
        reset();
        online = false; myWhite = true; opponent = "Computer"; gid = null;
        status = "Your move";
        Sfx.play("chess_new");
    }

    public static void startOnline(String name, String id, boolean iAmWhite) {
        reset();
        online = true; opponent = name; gid = id; myWhite = iAmWhite;
        status = pos.white == myWhite ? "Your move" : "Waiting for " + name;
        Sfx.play("chess_new");
    }

    public static boolean playerTurn() { return pos.white == myWhite && !over && !aiPending; }

    private static boolean mine(int piece) { return myWhite ? piece > 0 : piece < 0; }

    public static void tap(int sq) {
        if (!playerTurn()) return;
        if (mine(pos.b[sq])) {
            sel = sq; targets.clear();
            for (int m : pos.legal()) if ((m & 63) == sq) { int to = (m >> 6) & 63; if (!targets.contains(to)) targets.add(to); }
            Sfx.play("chess_select");
            return;
        }
        if (sel >= 0 && targets.contains(sq)) { playerMove(sel, sq); return; }
        sel = -1; targets.clear();
    }

    private static void playerMove(int from, int to) {
        int chosen = -1;
        for (int m : pos.legal()) {
            if ((m & 63) == from && ((m >> 6) & 63) == to && (chosen < 0 || ((m >> 12) & 7) == 5)) chosen = m;   // auto-queen
        }
        if (chosen < 0) return;
        if (!online) UNDO.push(new Snap(pos, lastFrom, lastTo, new ArrayList<>(capByWhite), new ArrayList<>(capByBlack)));
        apply(chosen);
        sel = -1; targets.clear();
        if (online) PhoneNet.send(opponent, "cm|" + gid + "|" + chosen);
        else if (!over) { aiPending = true; aiDelay = 16; status = "Thinking..."; }
    }

    private static void apply(int m) {
        int from = m & 63, to = (m >> 6) & 63, promo = (m >> 12) & 7;
        boolean w = pos.white, byMe = w == myWhite;
        int moving = Math.abs(pos.b[from]), cap = pos.b[to];
        boolean enPassant = moving == 1 && to == pos.ep && cap == 0 && (from & 7) != (to & 7);
        int capType = enPassant ? 1 : Math.abs(cap);
        boolean castled = moving == 6 && Math.abs((to & 7) - (from & 7)) == 2;
        pos = pos.make(m);
        lastFrom = from; lastTo = to;
        if (capType > 0) (w ? capByWhite : capByBlack).add(capType);
        boolean check = pos.inCheck(pos.white);
        boolean noMoves = pos.legal().isEmpty();
        String snd = capType > 0 ? "chess_capture" : castled ? "chess_castle" : promo != 0 ? "chess_promote" : "chess_move";
        if (noMoves) {
            over = true;
            if (check) status = byMe ? "Checkmate - you win!" : "Checkmate - you lose";
            else status = "Stalemate - draw";
            snd = "chess_mate";
        } else if (check) {
            status = byMe ? "Check!" : "You're in check!";
            snd = "chess_check";
        } else if (pos.white == myWhite) status = "Your move";
        else status = online ? "Waiting for " + opponent : "Thinking...";
        Sfx.play(snd);
    }

    /** A move from your friend. */
    public static void onlineMove(String id, int m) {
        if (!online || over || id == null || !id.equals(gid) || pos.white == myWhite) return;
        if (!pos.legal().contains(m)) return;
        apply(m);
        sel = -1; targets.clear();
        if (Phone.page != Phone.Page.CHESS || !Phone.held) Phone.push("info", opponent, "Made a chess move", null);
    }

    public static void onlineResign(String id) {
        if (!online || over || id == null || !id.equals(gid)) return;
        over = true;
        status = opponent + " resigned - you win!";
        Sfx.play("chess_mate");
    }

    public static void resign() {
        if (!online || over) return;
        over = true;
        status = "You resigned";
        PhoneNet.send(opponent, "cr|" + gid);
        Sfx.play("chess_select");
    }

    /** Leave the online game and go back to playing the computer. */
    public static void leaveOnline() {
        if (online && !over) PhoneNet.send(opponent, "cr|" + gid);
        newGame();
    }

    public static void undo() {
        if (online || UNDO.isEmpty()) { Sfx.play("error", 1.2f, 0.4f); return; }
        Snap s = UNDO.pop();
        pos = s.pos(); lastFrom = s.lf(); lastTo = s.lt();
        capByWhite.clear(); capByWhite.addAll(s.cw());
        capByBlack.clear(); capByBlack.addAll(s.cb());
        sel = -1; targets.clear(); aiPending = false; over = false;
        status = "Your move";
        Sfx.play("chess_select");
    }

    public static void tick() {
        if (online || !aiPending || over) return;
        if (--aiDelay > 0) return;
        aiPending = false;
        int depth = level == 0 ? 1 : level == 1 ? 2 : 3;
        int m = pos.best(depth, RND, level == 0 ? 60 : 0);
        if (m >= 0) apply(m);
    }
}
