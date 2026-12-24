package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

final class CrateLock {
    static final int SCREW_COUNT = 4;
    static final int TURNS = 3;
    private static final int KEY_COUNT = 15;

    enum Mode {
        FREE("no_lock"), SCREWS("screws"), CODE("rc_code"),
        SCREWS_CODE("screws_rc_code"), CODE_SCREWS("rc_code_screws");

        final String label;
        Mode(String label) { this.label = label; }
        boolean hasCode() { return this == CODE || this == SCREWS_CODE || this == CODE_SCREWS; }

        static Mode fromSaved(int index) {
            Mode[] modes = values();
            return index >= 0 && index < modes.length ? modes[index] : FREE;
        }
    }

    enum Stage { CLAMP, SCREWS, CODE, OPEN }
    enum Feedback { NONE, WAIT, FORMAT, INCORRECT }

    private final Mode mode;
    private final int holdSeconds;
    private final int hackSeconds;
    private final int[] turns = new int[SCREW_COUNT];
    private Stage stage;
    private long codeReadyAt;
    private long nextGuessAt;

    CrateLock(Mode mode, int holdSeconds, int hackSeconds, long now) {
        this.mode = mode;
        this.holdSeconds = holdSeconds;
        this.hackSeconds = hackSeconds;
        if (holdSeconds > 0) stage = Stage.CLAMP;
        else startLock(now);
    }

    Stage stage() { return stage; }

    private void startLock(long now) {
        switch (mode) {
            case FREE -> stage = Stage.OPEN;
            case SCREWS, SCREWS_CODE -> stage = Stage.SCREWS;
            case CODE, CODE_SCREWS -> startCode(now);
        }
    }

    boolean releaseClamp(long heldAt, long now) {
        if (stage != Stage.CLAMP || heldAt < 0 || now - heldAt < holdSeconds * 20L) return false;
        startLock(now);
        return true;
    }

    boolean turn(int screw, long now) {
        if (stage != Stage.SCREWS || screw < 0 || screw >= turns.length || turns[screw] >= TURNS) return false;
        turns[screw]++;
        for (int value : turns) if (value < TURNS) return true;
        if (mode == Mode.SCREWS_CODE) startCode(now);
        else stage = Stage.OPEN;
        return true;
    }

    int screwState() {
        int packed = 0;
        for (int i = 0; i < turns.length; i++) packed |= turns[i] << (2 * i);
        return packed;
    }

    static int screwTurns(int packed, int screw) { return (packed >> (2 * screw)) & 3; }

    private void startCode(long now) {
        stage = Stage.CODE;
        codeReadyAt = now + hackSeconds * 20L;
    }

    int hackLeft(long now) {
        return stage != Stage.CODE ? 0 : (int) Math.max(0, codeReadyAt - now + 19) / 20;
    }

    Feedback submit(String text, String expected, long now) {
        if (stage != Stage.CODE || now < codeReadyAt || now < nextGuessAt) return Feedback.WAIT;
        String canonical = normalize(text);
        if (canonical.isEmpty()) return Feedback.FORMAT;
        if (!canonical.equals(expected)) {
            nextGuessAt = now + 10;
            return Feedback.INCORRECT;
        }
        stage = mode == Mode.CODE_SCREWS ? Stage.SCREWS : Stage.OPEN;
        return Feedback.NONE;
    }

    static String normalize(String text) {
        String compact = text.strip().toUpperCase(Locale.ROOT)
                .replace('Р', 'R').replace('С', 'C').replaceAll("[\\p{Z}\\s\\p{Pd}−]", "");
        if (compact.startsWith("RC")) compact = compact.substring(2);
        if (!compact.matches("[0-9]{6}")) return "";
        return "RC-" + compact.substring(0, 2) + "-" + compact.substring(2, 4) + "-" + compact.substring(4);
    }

    static int keyIndex(long packedPos) { return Math.floorMod(Long.hashCode(packedPos), KEY_COUNT); }

    static List<String> codes(long raid) {
        Random random = new Random(raid * 0x9E3779B97F4A7C15L);
        List<String> codes = new ArrayList<>();
        while (codes.size() < KEY_COUNT) {
            String code = String.format(Locale.ROOT, "RC-%02d-%02d-%02d",
                    random.nextInt(100), random.nextInt(100), random.nextInt(100));
            if (!codes.contains(code)) codes.add(code);
        }
        return codes;
    }
}
