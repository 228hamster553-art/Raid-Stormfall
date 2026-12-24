package dev.raidstormfall;

final class VoiceCodec {
    static final int RATE = 16_000;
    static final int SAMPLES = RATE / 50;
    static final int BYTES = 3 + SAMPLES / 2;

    private static final int[] STEP = {
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37,
        41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173,
        190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
        724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
        7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818,
        18500, 20350, 22385, 24623, 27086, 29794, 32767
    };
    private static final int[] INDEX = {-1, -1, -1, -1, 2, 4, 6, 8};

    private VoiceCodec() {}

    static final class Encoder {
        private int index;

        byte[] encode(short[] input) {
            if (input.length != SAMPLES) throw new IllegalArgumentException("Invalid voice frame size");
            byte[] data = new byte[BYTES];
            int predicted = input[0];
            data[0] = (byte) predicted;
            data[1] = (byte) (predicted >> 8);
            data[2] = (byte) index;
            for (int i = 1; i < SAMPLES; i++) {
                int difference = input[i] - predicted;
                int step = STEP[index];
                int code = difference < 0 ? 8 : 0;
                int magnitude = Math.abs(difference);
                if (magnitude >= step) { code |= 4; magnitude -= step; }
                if (magnitude >= step / 2) { code |= 2; magnitude -= step / 2; }
                if (magnitude >= step / 4) code |= 1;
                predicted = predict(predicted, step, code);
                index = Math.clamp(index + INDEX[code & 7], 0, STEP.length - 1);
                int packed = i - 1;
                data[3 + packed / 2] |= (byte) (code << ((packed & 1) * 4));
            }
            return data;
        }
    }

    static short[] decode(byte[] data) {
        if (data.length != BYTES) throw new IllegalArgumentException("Invalid voice frame size");
        int predicted = (short) ((data[0] & 255) | ((data[1] & 255) << 8));
        int index = Math.clamp(data[2] & 255, 0, STEP.length - 1);
        short[] output = new short[SAMPLES];
        output[0] = (short) predicted;
        for (int i = 1; i < SAMPLES; i++) {
            int packed = i - 1;
            int code = (data[3 + packed / 2] >>> ((packed & 1) * 4)) & 15;
            predicted = predict(predicted, STEP[index], code);
            index = Math.clamp(index + INDEX[code & 7], 0, STEP.length - 1);
            output[i] = (short) predicted;
        }
        return output;
    }

    private static int predict(int predicted, int step, int code) {
        int delta = step >> 3;
        if ((code & 4) != 0) delta += step;
        if ((code & 2) != 0) delta += step >> 1;
        if ((code & 1) != 0) delta += step >> 2;
        return Math.clamp(predicted + ((code & 8) == 0 ? delta : -delta), Short.MIN_VALUE, Short.MAX_VALUE);
    }
}
