package dev.raidstormfall;

import java.util.Arrays;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class BunkerRepair {
    enum Game { PIPES, FIBER, SHORT, CONTACTS }
    enum Gesture {
        CUT(3), PASTE(4), SOLDER(7), SPLICE(4);
        final int minTicks;
        Gesture(int minTicks){this.minTicks=minTicks;}
        static Gesture read(int n){return n>=1&&n<=values().length?values()[n-1]:null;}
    }

    static void interact(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getItemStack().is(BunkerSystems.KIT.get()) || !(event.getEntity() instanceof ServerPlayer player)
                || !player.level().dimension().equals(Bunkers.KEY)) return;
        var data=BunkerSystems.get(player.server);
        var pos=event.getPos();
        var state=player.level().getBlockState(pos);
        if (state.is(Recycler.BLOCK.get())) pos=Recycler.main(state,pos);
        var source=data.source(pos);
        if (source==null || !data.device(pos).getBoolean("Broken")) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (!Bunkers.ownsTerminal(player,source) && !BunkerPanel.access(player,source,"devices",true)) {
            BunkerPanel.hint(player,"module.denied"); return;
        }
        open(player,pos,source,new Puzzle(player.getRandom()),false);
    }

    static void expire(net.minecraft.server.MinecraftServer server,java.util.Map<java.util.UUID,BunkerPanel.Session> sessions) {
        long now=server.overworld().getGameTime();
        var expired=sessions.entrySet().stream()
                .filter(entry->entry.getValue().puzzle()!=null&&now>=entry.getValue().puzzle().deadline).toList();
        for(var entry:expired){
            var session=entry.getValue();
            var player=server.getPlayerList().getPlayer(entry.getKey());
            sessions.remove(entry.getKey(),session);
            if(player!=null&&!RemoteBunkerRepair.timeout(player,session))BunkerPanel.repairTimeout(player);
        }
    }

    static void debug(ServerPlayer player,net.minecraft.core.BlockPos pos,net.minecraft.core.BlockPos source,Game game) {
        open(player,pos,source,new Puzzle(player.getRandom(),game),true);
    }

    static BunkerPanel.Session open(ServerPlayer player,net.minecraft.core.BlockPos pos,
                             net.minecraft.core.BlockPos source,Puzzle puzzle,boolean debug) {
        long now=BunkerPanel.now(player);
        puzzle.deadline=now+puzzle.limit();
        var session=new BunkerPanel.Session(pos,source,null,puzzle.deadline+40,puzzle,debug);
        BunkerSystems.get(player.server).sessions().put(player.getUUID(),session);
        BunkerPanel.send(player,session,puzzle.display(),"",true);
        return session;
    }

    static void answer(ServerPlayer player,BunkerSystems data,BunkerPanel.Session session,String answer) {
        if(Knockout.down(player)||ToxinIllness.interrupt(player))return;
        if (!session.debug() && !Bunkers.ownsTerminal(player,session.source())
                && !BunkerPanel.access(player,session.source(),"devices",false)) return;
        if(!session.practice() && !data.device(session.module()).getBoolean("Broken")) return;
        boolean remote=RemoteBunkerRepair.active(player,session);
        var kit=remote?RemoteBunkerRepair.kit(player):
                player.getMainHandItem().is(BunkerSystems.KIT.get())?player.getMainHandItem():player.getOffhandItem();
        if (!session.debug() && !kit.is(BunkerSystems.KIT.get())) return;
        var puzzle=session.puzzle();
        long now=BunkerPanel.now(player);
        if(now>=puzzle.deadline){
            data.sessions().remove(player.getUUID());
            if(!RemoteBunkerRepair.timeout(player,session))BunkerPanel.repairTimeout(player);
            return;
        }
        if(!puzzle.play(answer,now)) {
            BunkerPanel.send(player,session,puzzle.display(),puzzle.feedback,false);
            return;
        }
        int quality=puzzle.quality();
        if(session.practice() || data.repaired(session.module(),quality,BunkerPanel.now(player))) {
            if(!session.debug() && !player.isCreative()) kit.shrink(1);
            data.sessions().remove(player.getUUID());
            if(remote){
                player.getInventory().setChanged();
                RemoteBunkerRepair.complete(player,session);
            }else BunkerPanel.send(player,session,UiText.component(session.practice()?"module.debug.practice_done":"module.repaired",quality).getString(),"",false);
        }
    }

    static final class Puzzle {
        static final int SOLDER_MAX=36, CHECKPOINTS=4;
        static final int METER_HOLD_TICKS=8;
        static final int METER_CAPACITY=6*3;
        static final int LEAKS=7, SHAPES=8, WIDTH=5, FIBER_TILES=20;
        private static final int[][] ROUTES={
                {5,6,1,2,7,8,9}, {5,0,1,2,3,8,9}, {5,6,7,2,3,4,9},
                {5,6,1,2,3,4,9}, {5,0,1,6,7,2,3,4,9}
        };

        final Game game;
        final RandomSource random;
        final int[] cells=new int[FIBER_TILES],targets=new int[FIBER_TILES],samples=new int[6],patchStock=new int[SHAPES];
        final int[] fiberRepair=new int[FIBER_TILES],calibration=new int[FIBER_TILES],calibrationTarget=new int[FIBER_TILES];
        final boolean[] done=new boolean[12];
        final int[] spots=new int[5], contactStage=new int[5];
        int fuseStage,strokeTile=-1,marks;
        long deadline,strokeStart;
        Gesture stroke;
        boolean partHeld;
        int seated=-1,seatedShape,lead=-1;
        long clampAt=-1,measureAt=-1,nextBrush;
        int errors,extra,pressure,charge,moves,fault;
        boolean valve,needsValve,isolated;
        String feedback="";

        Puzzle(RandomSource random) { this(random,Game.values()[random.nextInt(Game.values().length)]); }

        Puzzle(RandomSource random,Game game) {
            this.random=random;
            this.game=game;
            reset();
        }

        int limit(){return 20*switch(game){case PIPES->70;case FIBER->95;case SHORT->65;case CONTACTS->80;};}

        private void reset(){
            Arrays.fill(done,false);
            Arrays.fill(samples,0);
            Arrays.fill(patchStock,0);
            Arrays.fill(cells,0);
            Arrays.fill(targets,0);
            valve=false;
            needsValve=random.nextBoolean();
            isolated=false;
            pressure=0;
            seated=-1;
            seatedShape=0;
            clampAt=-1;
            lead=-1;
            measureAt=-1;
            nextBrush=0;
            Arrays.fill(spots,0);
            charge=METER_CAPACITY;
            fuseStage=0;
            stroke=null;
            strokeTile=-1;
            marks=0;
            partHeld=false;
            Arrays.fill(contactStage,0);
            moves=0;
            Arrays.fill(fiberRepair,0);
            Arrays.fill(calibration,0);
            Arrays.fill(calibrationTarget,0);
            fault=random.nextInt(6);
            switch(game){
                case PIPES -> {
                    int[] shapes=new int[SHAPES];
                    for(int i=0;i<shapes.length;i++)shapes[i]=i+1;
                    for(int i=0;i<LEAKS;i++){
                        int swap=i+random.nextInt(SHAPES-i);
                        targets[i]=shapes[swap];
                        shapes[swap]=shapes[i];
                        patchStock[targets[i]-1]++;
                    }
                }
                case FIBER -> {
                    for(int i=0;i<cells.length;i++)cells[i]=turn(random.nextBoolean()?5:3,random.nextInt(4));
                    makeRoute(ROUTES[random.nextInt(ROUTES.length)],false);
                    makeRoute(ROUTES[random.nextInt(ROUTES.length)],true);
                }
                case SHORT -> {}
                case CONTACTS -> {
                    for(int i=0;i<5;i++){
                        int amount=3+random.nextInt(4);
                        while(Integer.bitCount(spots[i])<amount) spots[i]|=1<<random.nextInt(6);
                        cells[i]=amount;
                        targets[i]=1+random.nextInt(3);
                    }
                    int worn=random.nextInt(5);
                    contactStage[worn]=1;
                    contactStage[(worn+1+random.nextInt(4))%5]=1;
                }
            }
        }

        private void makeRoute(int[] base,boolean lower){
            var route=base.clone();
            if(lower)for(int i=0;i<route.length;i++)route[i]=(3-route[i]/WIDTH)*WIDTH+route[i]%WIDTH;
            for(int i=0;i<route.length;i++){
                int tile=route[i];
                int entry=i==0?3:direction(tile,route[i-1]);
                int exit=i+1==route.length?1:direction(tile,route[i+1]);
                targets[tile]=(1<<entry)|(1<<exit);
                cells[tile]=turn(targets[tile],random.nextInt(4));
            }
            int failed=route[1+random.nextInt(route.length-2)];
            fiberRepair[failed]=1;
            calibration[failed]=random.nextInt(4);
            calibrationTarget[failed]=(calibration[failed]+1+random.nextInt(3))%4;
        }

        private static int direction(int from,int to){
            return switch(to-from){case -WIDTH->0;case 1->1;case WIDTH->2;case -1->3;default->throw new IllegalArgumentException();};
        }

        private static int turn(int mask,int count) { return ((mask<<count)|(mask>>(4-count)))&15; }

        private boolean trace(int[] active,int row){
            int pos=row*WIDTH, side=3, step=1;
            while(active[pos]==0&&fiberRepair[pos]==0&&(cells[pos]&(1<<side))!=0){
                active[pos]=step++;
                int travel=Integer.numberOfTrailingZeros(cells[pos]&~(1<<side));
                if(pos==row*WIDTH+WIDTH-1&&travel==1)return true;
                int x=pos%WIDTH,y=pos/WIDTH;
                switch(travel){case 0->y--;case 1->x++;case 2->y++;default->x--;}
                if(x<0||x>=WIDTH||y<0||y>=FIBER_TILES/WIDTH||y/2!=row/2)return false;
                pos=y*WIDTH+x;
                side=(travel+2)%4;
            }
            return false;
        }

        net.minecraft.nbt.CompoundTag board(long now){
            var tag=new net.minecraft.nbt.CompoundTag();
            tag.putInt("Errors",errors);
            tag.putInt("Ticks",(int)Math.max(0,deadline-now));
            tag.putInt("Limit",limit());
            tag.putInt("StrokeTile",strokeTile);
            tag.putInt("Marks",marks);
            tag.putBoolean("PartHeld",partHeld);
            switch(game){
                case PIPES -> {
                    tag.putIntArray("Shapes",Arrays.copyOf(targets,LEAKS));
                    tag.putIntArray("Stock",patchStock);
                    int[] patched=new int[LEAKS];
                    for(int i=0;i<LEAKS;i++)patched[i]=done[i]?1:0;
                    tag.putIntArray("Patched",patched);
                    tag.putInt("Pressure",pressure);
                    tag.putBoolean("Valve",valve);
                    tag.putBoolean("HighFlow",needsValve);
                    tag.putInt("Seated",seated);
                    tag.putInt("SeatedShape",seatedShape);
                    tag.putBoolean("Clamping",clampAt>=0);
                    tag.putInt("ClampMin",clampMinimum());
                    tag.putInt("ClampMax",clampMinimum()+9);
                }
                case FIBER -> {
                    var blue=new int[FIBER_TILES];
                    var gold=new int[FIBER_TILES];
                    tag.putBoolean("BlueReady",trace(blue,1));
                    tag.putBoolean("GoldReady",trace(gold,2));
                    tag.putIntArray("Tiles",cells);
                    tag.putIntArray("Blue",blue);
                    tag.putIntArray("Gold",gold);
                    tag.putIntArray("FiberRepair",fiberRepair);
                    tag.putIntArray("Calibration",calibration);
                    tag.putIntArray("CalibrationTarget",calibrationTarget);
                }
                case SHORT -> {
                    var current=new int[6];
                    var previous=new int[6];
                    for(int i=0;i<6;i++)if(samples[i]>0) {
                        current[i]=reading(i,samples[i]);
                        if(samples[i]>1)previous[i]=reading(i,samples[i]-1);
                    }
                    tag.putIntArray("Readings",current);
                    tag.putIntArray("Previous",previous);
                    tag.putInt("Meter",charge);
                    tag.putInt("Isolated",isolated?fault:-1);
                    tag.putInt("FuseStage",fuseStage);
                    tag.putIntArray("Samples",samples);
                    tag.putInt("Lead",lead);
                    tag.putBoolean("Measuring",measureAt>=0);
                }
                case CONTACTS -> {
                    tag.putIntArray("Corrosion",Arrays.copyOf(cells,5));
                    tag.putIntArray("Force",Arrays.copyOf(targets,5));
                    tag.putIntArray("Spots",spots);
                    tag.putIntArray("ContactStage",contactStage);
                }
            }
            return tag;
        }

        private int reading(int branch,int sample){
            return branch==fault?(sample%2==1?61:14):(23+(branch+sample)%3);
        }

        String display() { return ""; }

        int quality(){return Math.clamp(100-errors*17-extra*4,0,100);}

        private int clampMinimum(){return 8+Math.max(1,seatedShape)*2;}

        boolean play(String command,long now){
            var words=command.toLowerCase(Locale.ROOT).split("\\s+");
            feedback="";
            try{
                if(words.length>4)return false;
                int tile=words.length>1?Integer.parseInt(words[1])-1:-1;
                int option=words.length>2?Integer.parseInt(words[2]):0;
                if(words[0].equals("startstroke")||words[0].equals("mark")||words[0].equals("endstroke")||words[0].equals("cancelstroke"))
                    return gesture(words[0],tile,option,now);
                if(words[0].equals("lift")||words[0].equals("fit")||words[0].equals("discard"))return replacement(words[0],tile);
                return switch(game){
                    case PIPES->pipes(words[0],tile,option,now);
                    case FIBER->fiber(words[0],tile);
                    case SHORT->electrical(words[0],tile,now);
                    case CONTACTS->contacts(words[0],tile,option,words.length==4?Integer.parseInt(words[3])-1:-1,now);
                };
            }catch(NumberFormatException ignored){return false;}
        }

        private boolean pipes(String action,int tile,int shape,long now){
            if(action.equals("valve")){
                valve=!valve;
                clampAt=-1;
                return false;
            }
            if(action.equals("unclamp")){
                clampAt=-1;
                return false;
            }
            if(tile<0||tile>=LEAKS||done[tile])return false;
            if(action.equals("seat")){
                if(shape<1||shape>SHAPES)return false;
                if(needsValve&&!valve||targets[tile]!=shape||patchStock[shape-1]==0){
                    mistake(needsValve&&!valve?"close_valve":"bad_shape");
                    if(++pressure>=5){reset();feedback="pressure_reset";}
                    return false;
                }
                clampAt=-1;
                seated=tile;
                seatedShape=shape;
                return false;
            }
            if(tile!=seated||needsValve&&!valve)return false;
            if(action.equals("clamp")){
                clampAt=now;
                return false;
            }
            if(!action.equals("seal")||clampAt<0)return false;
            long duration=now-clampAt;
            clampAt=-1;
            int minimum=clampMinimum();
            if(duration<minimum||duration>minimum+9){
                mistake(duration<minimum?"too_early":"too_late");
                return false;
            }
            extra+=(int)(Math.abs(duration-minimum-4)/3);
            patchStock[seatedShape-1]--;
            done[tile]=true;
            seated=-1;
            seatedShape=0;
            clampAt=-1;
            pressure=Math.max(0,pressure-1);
            return complete(LEAKS);
        }

        private boolean fiber(String action,int tile){
            if(action.equals("pulse")){
                if(trace(new int[FIBER_TILES],1)&&trace(new int[FIBER_TILES],2))return true;
                mistake("broken_signal");
                return false;
            }
            if(tile<0||tile>=FIBER_TILES)return false;
            if(fiberRepair[tile]==2){
                if(action.equals("tune"))calibration[tile]=(calibration[tile]+1)%4;
                else if(action.equals("lock")){
                    if(calibration[tile]==calibrationTarget[tile])fiberRepair[tile]=0;
                    else mistake("fiber_alignment");
                }
            } else if(fiberRepair[tile]==0&&(action.equals("rotate")||action.equals("rotate_back"))) {
                cells[tile]=turn(cells[tile],action.equals("rotate")?1:3);
                if(++moves>48)extra++;
            }
            return false;
        }

        private boolean electrical(String action,int tile,long now){
            if(isolated)return false;
            if(action.equals("disconnect")){
                lead=-1;
                measureAt=-1;
                return false;
            }
            if(tile<0||tile>=6||isolated)return false;
            if(action.equals("connect")){
                lead=tile;
                measureAt=-1;
                return false;
            }
            if(action.equals("measure")&&tile==lead&&charge>0){
                measureAt=now+METER_HOLD_TICKS;
                return false;
            }
            if(action.equals("probe")){
                if(tile!=lead||measureAt<0||now<measureAt)return false;
                measureAt=-1;
                if(charge<=0){feedback="meter_empty";return false;}
                samples[tile]++;
                if(samples[tile]>2)extra++;
                charge--;
                if(charge==0 && samples[fault]<3){mistake("meter_empty");reset();}
            } else if(action.equals("isolate")){
                if(samples[tile]<3) feedback="measure_three";
                else if(tile==fault){isolated=true;fuseStage=1;lead=-1;measureAt=-1;}
                else mistake("wrong_branch");
            }
            return false;
        }

        private boolean contacts(String action,int tile,int force,int spot,long now){
            if(tile<0||tile>=5)return false;
            if(cells[tile]==0)return false;
            if(!action.equals("clean")||force<1||force>3||cells[tile]<0||spot<0||spot>=6
                    ||(spots[tile]&(1<<spot))==0||now<nextBrush)return false;
            nextBrush=now+switch(force){case 1->5;case 2->3;default->2;};
            if(force<targets[tile])feedback="too_weak";
            else if(force>targets[tile]){
                cells[tile]=-1;
                mistake("trace_damaged");
            } else {
                spots[tile]&=~(1<<spot);
                cells[tile]=Integer.bitCount(spots[tile]);
            }
            return contactsComplete();
        }

        private boolean contactsComplete(){
            for(int i=0;i<5;i++)if(cells[i]!=0||contactStage[i]>0&&contactStage[i]<4)return false;
            return true;
        }

        private boolean gesture(String action,int tile,int option,long now){
            if(action.equals("cancelstroke")){
                if(stroke!=null)feedback="stroke_off_track";
                clearStroke();
                return false;
            }
            if(action.equals("startstroke")){
                Gesture next=Gesture.read(option);
                if(next!=null&&canUse(next,tile)){
                    stroke=next;
                    strokeTile=tile;
                    strokeStart=now;
                    marks=0;
                }
                return false;
            }
            if(stroke==null||tile!=strokeTile)return false;
            if(action.equals("mark")){
                if(option==marks+1&&option<=CHECKPOINTS)marks++;
                return false;
            }
            Gesture done=stroke;
            int visited=marks;
            long elapsed=now-strokeStart;
            clearStroke();
            if(!canUse(done,tile))return false;
            if(visited!=CHECKPOINTS){
                feedback="incomplete_stroke";
                return false;
            }
            if(elapsed<done.minTicks||done==Gesture.SOLDER&&elapsed>SOLDER_MAX){
                mistake(done==Gesture.SOLDER?(elapsed<done.minTicks?"solder_cold":"solder_hot"):"stroke_fast");
                return false;
            }
            if(done==Gesture.SPLICE){fiberRepair[tile]=2;return false;}
            if(done==Gesture.PASTE){cells[tile]=Integer.bitCount(spots[tile]);return false;}
            if(done==Gesture.CUT){
                if(game==Game.SHORT)fuseStage=2;
                else contactStage[tile]=2;
                return false;
            }
            extra+=(int)(Math.abs(elapsed-13)/4);
            if(game==Game.SHORT){fuseStage=4;return true;}
            contactStage[tile]=4;
            return contactsComplete();
        }

        private boolean canUse(Gesture tool,int tile){
            if(tile<0)return false;
            return switch(game){
                case PIPES->false;
                case FIBER->tile<FIBER_TILES&&fiberRepair[tile]==1&&tool==Gesture.SPLICE;
                case SHORT->isolated&&tile==fault&&(tool==Gesture.CUT&&fuseStage==1||tool==Gesture.SOLDER&&fuseStage==3);
                case CONTACTS->tile<5&&(tool==Gesture.PASTE&&cells[tile]<0
                        ||cells[tile]==0&&(tool==Gesture.CUT&&contactStage[tile]==1||tool==Gesture.SOLDER&&contactStage[tile]==3));
            };
        }

        private boolean replacement(String action,int tile){
            if(action.equals("discard")){partHeld=false;return false;}
            if(action.equals("lift")){
                if(game==Game.SHORT)partHeld=isolated&&fuseStage==2;
                else if(game==Game.CONTACTS)partHeld=Arrays.stream(contactStage).anyMatch(stage->stage==2);
                return false;
            }
            if(!partHeld)return false;
            partHeld=false;
            if(game==Game.SHORT&&isolated&&tile==fault&&fuseStage==2)fuseStage=3;
            else if(game==Game.CONTACTS&&tile>=0&&tile<5&&contactStage[tile]==2)contactStage[tile]=3;
            return false;
        }

        private void clearStroke(){
            stroke=null;
            strokeTile=-1;
            marks=0;
        }

        private void mistake(String why){errors++;feedback=why;}
        private boolean complete(int size){for(int i=0;i<size;i++)if(!done[i])return false;return true;}
    }
}
