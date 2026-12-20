package dev.raidfrontier;

import net.minecraft.nbt.CompoundTag;

interface VantMonitor {
    boolean powered();
    long audioPowerOn();
    int tint();
    byte[] frame();
    CompoundTag standby();
}
