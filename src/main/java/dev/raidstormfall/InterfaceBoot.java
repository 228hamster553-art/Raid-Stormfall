package dev.raidstormfall;

final class InterfaceBoot {
    // The bundled 22,050 Hz Vorbis stream contains 61,879 samples.
    static final long MILLIS = (61_879L * 1000 + 22_049) / 22_050;
    static final int TICKS = (int) ((MILLIS + 49) / 50);

    private InterfaceBoot() {}
}
