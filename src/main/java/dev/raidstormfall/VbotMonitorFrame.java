package dev.raidstormfall;

final class VbotMonitorFrame {
    private static final int LIMIT=30_000;
    private VbotMonitorFrame(){}

    static boolean valid(byte[] frame){
        if(frame.length<12||frame.length>LIMIT||u(frame,0)!=255||u(frame,1)!=216)return false;
        int offset=2;
        while(offset+4<frame.length&&u(frame,offset)==255){
            int marker=u(frame,offset+1);
            int length=u(frame,offset+2)*256+u(frame,offset+3);
            if(length<2||offset+2+length>frame.length)return false;
            if(marker==192||marker==194){
                if(length<8)return false;
                int height=u(frame,offset+5)*256+u(frame,offset+6);
                int width=u(frame,offset+7)*256+u(frame,offset+8);
                return width==Vant.Machine.FRAME_W&&height==Vant.Machine.FRAME_H;
            }
            offset+=2+length;
        }
        return false;
    }

    private static int u(byte[] frame,int offset){return frame[offset]&255;}
}
