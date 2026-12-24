package dev.raidstormfall;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class RaidSettings {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    public static final ModConfigSpec.IntValue DURATION_MINUTES =
            BUILDER.defineInRange("raidDurationMinutes", 40, 1, 1440);
    public static final ModConfigSpec.IntValue WAIT_SECONDS =
            BUILDER.defineInRange("elevatorWaitSeconds", 30, 1, 600);
    public static final ModConfigSpec.IntValue CONFIRM_SECONDS =
            BUILDER.defineInRange("elevatorConfirmSeconds", 30, 1, 600);
    public static final ModConfigSpec.IntValue LOCK_SECONDS =
            BUILDER.defineInRange("elevatorLockSeconds", 5, 1, 120);
    public static final ModConfigSpec.BooleanValue REPAIR_LIFTS_ON_START =
            BUILDER.comment("Keep broken elevators offline between raids.")
                    .define("repairLiftsOnRaidStartOnly", true);
    public static final ModConfigSpec.IntValue TOXIN_GAIN = BUILDER.defineInRange("toxinGainBasisPointsPerSecond", 100, 1, 10000);
    public static final ModConfigSpec.IntValue TOXIN_CLEAR = BUILDER.defineInRange("toxinClearBasisPointsPerSecond", 25, 1, 10000);
    public static final ModConfigSpec.IntValue INHIBITOR_DURATION = BUILDER.defineInRange("inhibitorSeconds", 180, 1, 3600);
    public static final ModConfigSpec SPEC = BUILDER.build();

    private RaidSettings() {}
}
