package dev.raidstormfall;

final class UesSignal {
    static final int HOLD_TICKS=15*20;
    static final int[] LIMITS={24,24,16};

    private UesSignal(){}

    static int[] target(long seed){
        var random=new java.util.Random(seed);
        return new int[]{3+random.nextInt(18),random.nextInt(LIMITS[1]),2+random.nextInt(13)};
    }

    static boolean matches(long seed,int[] tuning){
        if(tuning.length!=LIMITS.length)return false;
        int[] target=target(seed);
        for(int i=0;i<tuning.length;i++){
            int value=tuning[i];
            if(value<0||value>=LIMITS[i])return false;
            int distance=Math.abs(value-target[i]);
            if(i==1)distance=Math.min(distance,LIMITS[i]-distance);
            if(distance>1)return false;
        }
        return true;
    }
}
