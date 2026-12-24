package dev.raidstormfall;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.nbt.CompoundTag;

final class LabPuzzle {
    enum Type { FILTER, MIX, VALVE, MAZE, BALANCE, LENSES, CIRCUIT, DOSE, RHYTHM, SPECTRUM, CLEAN, LIGHT }
    static final int COLS=8,ROWS=5;
    final Type type;
    final int[] goals,order,board,values;
    final long deadline;
    private final long revealUntil;
    static final int CELLS_TO_CLEAN=21;
    int position,progress,faults,lastCell=-1,previous=50;
    long epoch,last;
    String status="";
    boolean finished;

    LabPuzzle(Type type,long seed,long now){
        this.type=type;
        Random random=new Random(seed);
        goals=new int[]{26+random.nextInt(50),24+random.nextInt(52),27+random.nextInt(48)};
        order=new int[9];
        deadline=now+1800;
        revealUntil=now+185;
        board=new int[COLS*ROWS];
        values=new int[4];
        epoch=now+(type==Type.RHYTHM?32:0);
        switch(type){
            case FILTER,MAZE->route(random);
            case CIRCUIT,RHYTHM->{
                var choices=new ArrayList<Integer>();
                for(int i=0;i<6;i++)choices.add(i);
                java.util.Collections.shuffle(choices,random);
                for(int i=0;i<order.length;i++){
                    if(i==6)java.util.Collections.shuffle(choices,random);
                    int next=choices.get(i%6);
                    order[i]=type==Type.RHYTHM?next%3:next;
                }
            }
            case CLEAN->{
                Arrays.fill(board,0);
                var choices=new ArrayList<Integer>();
                for(int i=0;i<board.length;i++)choices.add(i);
                java.util.Collections.shuffle(choices,random);
                for(int i=0;i<CELLS_TO_CLEAN;i++)board[choices.get(i)]=1;
            }
            case LENSES,SPECTRUM->{
                for(int i=0;i<3;i++){goals[i]=random.nextInt(4);values[i]=(goals[i]+1+random.nextInt(3))%4;}
            }
            default->{}
        }
    }

    private void route(Random random){
        Arrays.fill(board,1);
        int row=1+random.nextInt(3);
        board[row*COLS]=2;
        position=row*COLS;
        order[0]=position;
        for(int col=1;col<COLS;col++){
            board[row*COLS+col]=0;
            if(col<COLS-1&&random.nextBoolean()){
                row=Math.clamp(row+(random.nextBoolean()?1:-1),0,ROWS-1);
                board[row*COLS+col]=0;
            }
        }
        board[row*COLS+COLS-1]=3;
        for(int i=0;i<9;i++){
            int cell=random.nextInt(board.length);
            if(board[cell]==1)board[cell]=4;
        }
    }

    boolean timed(){return type==Type.VALVE||type==Type.DOSE||type==Type.LIGHT||type==Type.RHYTHM;}
    static boolean slider(Type type){return type==Type.VALVE||type==Type.LIGHT||type==Type.DOSE;}
    static boolean ratio(Type type){return type==Type.MIX||type==Type.BALANCE;}
    static boolean optic(Type type){return type==Type.LENSES||type==Type.SPECTRUM;}
    static boolean grid(Type type){return type==Type.FILTER||type==Type.MAZE||type==Type.CLEAN;}

    private void mistake(String key){faults++;status=key;}

    boolean action(String op,int a,int b,int c,long now){
        if(finished)return false;
        status="";
        switch(type){
            case FILTER,MAZE -> {
                if(!op.equals("grid")||a<0||a>=board.length||a==position)return false;
                int gap=Math.abs(a%COLS-position%COLS)+Math.abs(a/COLS-position/COLS);
                if(gap!=1||board[a]==1||board[a]==4){position=order[0];mistake("contaminated");}
                else{position=a;finished=board[a]==3;}
            }
            case CLEAN->{
                if(op.equals("lift")){lastCell=-1;return false;}
                if(!op.equals("grid")||a<0||a>=board.length||a==lastCell)return false;
                lastCell=a;
                if(board[a]==1){board[a]=2;finished=++position==CELLS_TO_CLEAN;}
                else if(board[a]==2){
                    for(int i=0;i<board.length;i++)if(board[i]==2&&i!=a){board[i]=1;position--;break;}
                    mistake("residue");
                }
            }
            case CIRCUIT -> {
                if(!op.equals("step")||a<0||a>=6)return false;
                if(order[position]==a)finished=++position==order.length;
                else{position=0;mistake("circuit_error");}
            }
            case RHYTHM->{
                if(!op.equals("step")||a<0||a>=3)return false;
                if(Math.abs(now-beat())<=4&&order[position]==a)finished=++position==order.length;
                else{position=0;epoch=now+28;mistake("offbeat");}
            }
            case MIX,BALANCE->{
                if(!op.equals("mix")||!percent(a)||!percent(b)||!percent(c))return false;
                int error=Math.max(Math.abs(goals[0]-a),Math.max(Math.abs(goals[1]-b),Math.abs(goals[2]-c)));
                if(error<=3){
                    finished=++position==2;
                    if(!finished){
                        for(int i=0;i<goals.length;i++)goals[i]=20+(goals[i]+26+13*i)%61;
                        status="second_batch";
                    }
                }else mistake("unbalanced");
            }
            case LENSES,SPECTRUM->{
                if(op.equals("turn")&&a>=0&&a<3)values[a]=(values[a]+1)%4;
                if(op.equals("optic")){
                    finished=values[0]==goals[0]&&values[1]==goals[1]&&values[2]==goals[2];
                    if(!finished){
                        mistake("overheat");
                        if(faults%3==0)for(int i=0;i<3;i++)values[i]=(values[i]+1)%4;
                    }
                }
            }
            case VALVE,DOSE,LIGHT->{
                if(!op.equals("sample")||!percent(a))return false;
                long dt=last==0?0:now-last;
                if(last!=0&&dt==0)return false;
                if(dt>12)progress=0;
                last=now;
                int aim=target(now),delta=Math.abs(a-aim);
                boolean harsh=delta>18||type==Type.LIGHT&&Math.abs(a-previous)>12&&dt>0&&dt<=9;
                previous=a;
                if(harsh){progress=0;mistake("unstable");}
                else if(delta<=5)progress+=(int)Math.clamp(dt,0,7);
                else progress=Math.max(0,progress-3);
                int needed=needed();
                if(progress>=needed){
                    progress=0;
                    if(type!=Type.DOSE||++position==3)finished=true;
                }
            }
        }
        return finished;
    }

    static boolean percent(int v){return v>=0&&v<=100;}
    private int needed(){return type==Type.DOSE?26:105;}
    long beat(){return epoch+position*19L;}
    int target(long now){
        if(type==Type.DOSE)return goals[Math.min(position,2)];
        return Math.clamp(goals[0]+(int)Math.round(Math.sin((now-epoch)/(type==Type.VALVE?19d:40d))*16),12,88);
    }

    CompoundTag view(long now){
        var data=new CompoundTag();
        data.putInt("Mode",type.ordinal());
        data.putIntArray("Board",board);data.putIntArray("Goals",goals);
        data.putIntArray("Order",order);data.putIntArray("Values",values);
        data.putInt("Position",position);data.putInt("Progress",progress);data.putInt("Faults",faults);
        data.putInt("Need",needed());
        data.putInt("Ticks",(int)Math.max(0,deadline-now));
        data.putInt("Preview",(int)Math.max(0,revealUntil-now));
        data.putInt("Target",target(now));
        data.putInt("Beat",(int)(beat()-now));
        data.putString("Feedback",status);
        return data;
    }
}
