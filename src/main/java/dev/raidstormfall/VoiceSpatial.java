package dev.raidstormfall;

final class VoiceSpatial {
    record Settings(float left, float right, float cutoff, int leftDelay, int rightDelay, int echoDelay, float echo) {
        static final Settings SILENT = new Settings(0, 0, 1, 0, 0, 720, 0);
    }

    private VoiceSpatial() {}

    static Settings calculate(double distance, double azimuth, double front, double obstruction, double room,
                              double reflectDistance) {
        double remaining = Math.clamp((VoiceChat.RANGE - distance) / (VoiceChat.RANGE - 2.0), 0, 1);
        double attenuation = Math.pow(remaining, 1.65) * Math.pow(.64, obstruction);
        double pan = Math.clamp(azimuth, -1, 1) * .87;
        float left = (float) (Math.sqrt(.5 - pan * .5) * attenuation);
        float right = (float) (Math.sqrt(.5 + pan * .5) * attenuation);
        double frequency = Math.clamp(6900 * Math.pow(.48, obstruction)
                * (front < 0 ? 1 + front * .38 : 1), 420, 6900);
        float cutoff = (float) (1 - Math.exp(-2 * Math.PI * frequency / VoiceCodec.RATE));
        int leftDelay = (int) Math.round(Math.max(0, azimuth) * 11);
        int rightDelay = (int) Math.round(Math.max(0, -azimuth) * 11);
        int echoDelay = (int) Math.clamp((.027 + 2 * reflectDistance / 343) * VoiceCodec.RATE, 450, 2600);
        return new Settings(left, right, cutoff, leftDelay, rightDelay, echoDelay, (float) (room * .27));
    }

    static final class Filter {
        private final float[] travel = new float[32];
        private final float[] echoLeft = new float[4096];
        private final float[] echoRight = new float[4096];
        private int cursor;
        private float low, dampLeft, dampRight, gainLeft, gainRight;

        void mix(short[] frame, Settings params, float[] left, float[] right) {
            for (int i = 0; i < VoiceCodec.SAMPLES; i++, cursor++) {
                float input = frame == null ? 0 : frame[i] * (1F / 32768);
                low += (input - low) * params.cutoff();
                travel[cursor & 31] = low;
                gainLeft += (params.left() - gainLeft) * .014F;
                gainRight += (params.right() - gainRight) * .014F;
                float dryL = travel[(cursor - params.leftDelay()) & 31] * gainLeft;
                float dryR = travel[(cursor - params.rightDelay()) & 31] * gainRight;
                float tapL = echoLeft[(cursor - params.echoDelay()) & 4095];
                float tapR = echoRight[(cursor - params.echoDelay() - 115) & 4095];
                dampLeft += (tapL - dampLeft) * .26F;
                dampRight += (tapR - dampRight) * .26F;
                echoLeft[cursor & 4095] = dryL + dampRight * .28F * params.echo();
                echoRight[cursor & 4095] = dryR + dampLeft * .28F * params.echo();
                left[i] += dryL + dampLeft * params.echo();
                right[i] += dryR + dampRight * params.echo();
            }
        }
    }
}
