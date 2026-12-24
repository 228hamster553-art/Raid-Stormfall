package dev.raidstormfall;

final class CalibrationAxis {
    static final int MIN = -50;
    static final int MAX = 50;
    static final int FINE = 1;
    static final int COARSE = 10;

    private CalibrationAxis() {}

    static int move(int value, int direction, int step) {
        return Math.clamp(value + direction * step, MIN, MAX);
    }

    static int offset(int value, int halfSize) {
        return Integer.signum(value) * Math.round(Math.abs(value) * halfSize / (float) MAX);
    }
}
