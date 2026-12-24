package dev.raidstormfall;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

abstract class BunkerModuleScreen extends Screen {
    record Label(String text,int x,int y,int max,int color) {}
    static final int TEXT=0xFFE0E7DF, MUTED=0xFFA8BAB5, GOOD=0xFF9ED7AD, WARN=0xFFF4BB7D;
    final String kind;
    private CompoundTag view;
    CompoundTag form;
    int x,y,w,h,body,tab,page;
    private int pages=1;
    private final List<Label> labels=new ArrayList<>();

    static BunkerModuleScreen create(CompoundTag view) {
        return switch(view.getString("Kind")) {
            case "interface_configurator" -> new Interface(view);
            case "access_system" -> new Passes(view);
            case "power_controller" -> new Power(view);
            case "loadout_planner" -> new Loadout(view);
            default -> throw new IllegalArgumentException("Invalid bunker form");
        };
    }

    BunkerModuleScreen(CompoundTag view) {
        super(UiText.component("module."+view.getString("Kind")));
        this.kind=view.getString("Kind");
        this.view=view;
        form=view.getCompound("Form");
    }

    final void update(CompoundTag incoming) {
        if(!kind.equals(incoming.getString("Kind"))) return;
        view=incoming;
        form=incoming.getCompound("Form");
        if(this instanceof Passes && incoming.getString("Status").equals("module.pass_issued")){tab=0;page=0;}
        rebuildWidgets();
    }

    @Override protected final void init() {
        w=Math.min(width-12,426);
        h=Math.min(height-8,238);
        x=(width-w)/2;
        y=(height-h)/2;
        body=y+48;
        labels.clear();
        pages=1;
        btn(x+w-28,y+5,19,"×",false,true,this::onClose);
        layout();
        String status=view.getString("Status");
        if(!status.isEmpty()) label(UiText.text(status),x+12,y+h-14,w-96,status.equals("module.pass_issued")?GOOD:WARN);
    }

    final void formStatus(String status) {
        view.putString("Status",status);
        rebuildWidgets();
    }

    abstract void layout();

    static String t(String key,Object... values) { return UiText.text("module.form."+key,values); }

    static int accent() {
        var style=BunkerPanelScreen.style();
        return style.contains("color")?0xFF000000|style.getInt("color"):0xFF7CBAB1;
    }

    final void tabs(String... names) {
        int step=(w-24)/names.length;
        for(int i=0;i<names.length;i++){
            int index=i;
            btn(x+12+i*step,y+25,step-4,t(names[i]),tab==i,true,()->{tab=index;page=0;rebuildWidgets();});
        }
    }

    final void btn(int x,int y,int width,String label,boolean selected,boolean enabled,Runnable run) {
        var button=new FieldButton(x,y,width,17,label,accent(),selected,run);
        button.active=enabled;
        addRenderableWidget(button);
    }

    final void label(String text,int x,int y,int max,int color) {
        labels.add(new Label(text,x,y,max,color));
    }

    final void input(int x,int y,int width,String key,String value,int max,Consumer<String> change) {
        var hint=UiText.component("module.form."+key);
        var input=new EditBox(font,x,y,width,17,hint);
        input.setMaxLength(max);
        input.setHint(hint);
        input.setValue(value);
        input.setResponder(change);
        addRenderableWidget(input);
    }

    final void send(String action) {
        PacketDistributor.sendToServer(new BunkerPanel.Request(action));
    }

    final int pager(int total,int perPage) {
        pages=Math.max(1,(total+perPage-1)/perPage);
        page=Math.clamp(page,0,pages-1);
        if(pages>1) {
            int right=x+w-12, bottom=y+h-20;
            btn(right-84,bottom,20,"‹",false,page>0,()->{page--;rebuildWidgets();});
            btn(right-20,bottom,20,"›",false,page+1<pages,()->{page++;rebuildWidgets();});
            label((page+1)+" / "+pages,right-57,bottom+4,35,MUTED);
        }
        return page*perPage;
    }

    final void history() {
        var entries=form.getList("History",8);
        var lines=new ArrayList<String>();
        for(int i=entries.size()-1;i>=0;i--){
            String[] parts=entries.getString(i).split(" ",3);
            String line=parts[0];
            if(parts.length>=2) {
                String time=parts[0].length()>=16?parts[0].substring(0,16).replace('T',' '):parts[0];
                String key="module.form.event."+parts[1];
                var description=UiText.text(key);
                line=time+" UTC   "+(description.startsWith("raidstormfall.ui.")?parts[1]:description);
                if(parts.length==3) line+="   "+parts[2];
            }
            lines.addAll(net.minecraft.client.Minecraft.getInstance().font.split(net.minecraft.network.chat.Component.literal(line),w-34)
                    .stream().map(BunkerModuleScreen::plain).toList());
        }
        int count=Math.max(1,(h-76)/15);
        int start=pager(lines.size(),count);
        if(lines.isEmpty()) label(t("empty"),x+14,body+9,w-28,MUTED);
        for(int i=start;i<Math.min(lines.size(),start+count);i++) label(lines.get(i),x+14,body+7+(i-start)*15,w-28,TEXT);
    }

    private static String plain(net.minecraft.util.FormattedCharSequence line) {
        var text=new StringBuilder();
        line.accept((index,style,character)->{text.appendCodePoint(character);return true;});
        return text.toString();
    }

    @Override public final void render(GuiGraphics g,int mx,int my,float partial) {
        FieldUi.shade(g,width,height);
        FieldUi.terminalPanel(g,x,y,w,h);
        g.fill(x+8,body-3,x+w-8,y+h-23,0x85101A20);
        renderDetails(g);
        g.drawString(font,title,x+12,y+10,accent(),false);
        for(var label:labels) g.drawString(font,font.plainSubstrByWidth(label.text(),label.max()),label.x(),label.y(),label.color(),false);
        super.render(g,mx,my,partial);
        renderIcons(g,mx,my);
    }

    void renderDetails(GuiGraphics g) {}
    void renderIcons(GuiGraphics g,int mx,int my) {}
    // The panel is already drawn when Screen renders its widgets. A vanilla background
    // pass at that point would blur the panel and its labels along with the world.
    @Override public final void renderBackground(GuiGraphics g,int mx,int my,float partial) {}
    @Override public final boolean isPauseScreen() { return false; }
    @Override public final boolean mouseScrolled(double mx,double my,double horizontal,double vertical) {
        if(vertical!=0 && pages>1) {
            page=Math.clamp(page+(vertical<0?1:-1),0,pages-1);
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mx,my,horizontal,vertical);
    }

    static String itemName(String id) {
        var key=ResourceLocation.tryParse(id);
        return key!=null&&BuiltInRegistries.ITEM.containsKey(key)?BuiltInRegistries.ITEM.get(key).getDescription().getString():id;
    }

    static int setting(CompoundTag tag,String key,int fallback) { return tag.contains(key)?tag.getInt(key):fallback; }
    static boolean flag(CompoundTag tag,String key,boolean fallback) { return tag.contains(key)?tag.getBoolean(key):fallback; }
    static boolean validName(String value) { return !value.strip().isEmpty(); }
    static String onOff(boolean on) { return on?"on":"off"; }

    static final class Interface extends BunkerModuleScreen {
        private static final String[] TERMINAL_TABS={"raid","orders","heater","shop"};
        private static final int[] COLORS={0x7CBAB1,0xA8CA79,0xDEA96A,0x79B5E4,0xB9A1E1};
        private String profileName="",hex="",buttonName="";
        private int buttonIndex;
        Interface(CompoundTag view) { super(view); }

        @Override void layout() {
            tabs("appearance","terminal_tabs","notices","details","profiles","button_labels");
            var style=BunkerPanelScreen.style();
            switch(tab) {
                case 0 -> {
                    stepper("contrast",style,44,0,100,10,body+8);
                    stepper("text_scale",style,100,75,125,5,body+30);
                    stepper("button_scale",style,100,75,125,5,body+52);
                    switchRow("compact",flag(style,"compact",false),body+74);
                    label(t("color"),x+14,body+112,w/4,MUTED);
                    for(int i=0;i<COLORS.length;i++){
                        int color=COLORS[i];
                        btn(x+14+i*27,body+124,24,"■",setting(style,"color",COLORS[0])==color,true,
                                ()->send("color "+String.format(Locale.ROOT,"%06X",color)));
                    }
                    int inline=Math.max(55,w-231);
                    input(x+w-inline-73,body+124,inline,"hex",hex,7,value->hex=value);
                    btn(x+w-67,body+124,53,t("apply"),false,true,()->{if(hex.matches("#?[0-9a-fA-F]{6}"))send("color "+hex);});
                }
                case 1 -> terminalTabs(style);
                case 2 -> {
                    switchRow("sound",flag(style,"sound",true),body+9);
                    switchRow("popup",flag(style,"popup",true),body+32);
                    switchRow("energy",flag(style,"energy",true),body+55);
                }
                case 3 -> {
                    stepper("dimming",style,32,0,100,8,body+9);
                    option("tone",style,"slate",new String[]{"slate","forest","bronze","neutral"},body+33);
                    option("frame",style,"corners",new String[]{"corners","line","outline"},body+57);
                    option("align",style,"center",new String[]{"center","left"},body+81);
                }
                case 4 -> profiles();
                case 5 -> buttonLabels();
                default -> {}
            }
        }

        private void stepper(String label,CompoundTag style,int fallback,int min,int max,int delta,int row) {
            String key=switch(label){case "text_scale"->"text";case "button_scale"->"buttons";default->label;};
            int value=setting(style,key,fallback);
            label(t(label,value),x+14,row+4,w-99,TEXT);
            btn(x+w-63,row,22,"−",false,value>min,()->send(key+" "+Math.max(min,value-delta)));
            btn(x+w-37,row,22,"+",false,value<max,()->send(key+" "+Math.min(max,value+delta)));
        }

        private void switchRow(String key,boolean value,int row) {
            label(t(key),x+14,row+4,w-130,TEXT);
            btn(x+w-120,row,106,t(onOff(value)),value,true,()->send(key+" "+onOff(!value)));
        }

        private void terminalTabs(CompoundTag style) {
            var orderSet=new LinkedHashSet<>(Arrays.asList(style.getString("order").split(",")));
            orderSet.remove("");
            orderSet.addAll(Arrays.asList(TERMINAL_TABS));
            var order=new ArrayList<>(orderSet);
            var hidden=new LinkedHashSet<>(Arrays.asList(style.getString("hide").split(",")));
            hidden.remove("");
            for(int i=0;i<order.size();i++){
                int index=i,row=body+8+i*26;
                String key=order.get(i);
                label(t("tab."+key),x+14,row+4,w-174,TEXT);
                btn(x+w-157,row,25,"↑",false,i>0,()->move(order,index,-1));
                btn(x+w-129,row,25,"↓",false,i+1<order.size(),()->move(order,index,1));
                btn(x+w-100,row,86,t(hidden.contains(key)?"hidden":"visible"),!hidden.contains(key),true,()->{
                    var next=new LinkedHashSet<>(hidden);
                    if(!next.remove(key)) next.add(key);
                    send("hide "+String.join(",",next));
                });
            }
        }

        private void move(List<String> order,int index,int delta) {
            var entries=new ArrayList<>(order);
            java.util.Collections.swap(entries,index,index+delta);
            send("order "+String.join(",",entries));
        }

        private void option(String id,CompoundTag style,String fallback,String[] options,int y){
            String value=style.contains(id)?style.getString(id):fallback;
            int index=java.util.Arrays.asList(options).indexOf(value);
            label(t(id),x+14,y+4,w-130,TEXT);
            btn(x+w-120,y,106,t(id+"."+value),false,true,()->send(id+" "+options[(index+1)%options.length]));
        }

        private void buttonLabels(){
            var keys=TerminalAppearance.keys();
            String key=keys.get(buttonIndex);
            String current=TerminalAppearance.label(key);
            label(t("original_label",TerminalAppearance.defaultName(key)),x+14,body+6,w-28,MUTED);
            btn(x+14,body+24,24,"‹",false,true,()->chooseButton(-1));
            btn(x+43,body+24,w-86,(buttonIndex+1)+"/"+keys.size()+"  ·  "+current,true,false,()->{});
            btn(x+w-38,body+24,24,"›",false,true,()->chooseButton(1));
            input(x+14,body+52,w-28,"new_label",buttonName,30,value->buttonName=value);
            btn(x+14,body+77,(w-32)/2,t("save"),false,true,()->{
                if(validName(buttonName))send("rename_button "+key+" "+buttonName.strip());
            });
            btn(x+w/2+2,body+77,(w-32)/2,t("reset_label"),false,true,()->{
                buttonName="";
                send("reset_button "+key);
            });
        }

        private void chooseButton(int delta){
            var keys=TerminalAppearance.keys();
            buttonIndex=Math.floorMod(buttonIndex+delta,keys.size());
            buttonName=BunkerPanelScreen.style().getCompound("Labels").getString(keys.get(buttonIndex));
            rebuildWidgets();
        }

        private void profiles() {
            input(x+14,body+5,w-111,"profile_name",profileName,30,value->profileName=value);
            btn(x+w-89,body+5,75,t("save"),false,true,()->{if(validName(profileName))send("profile save "+profileName.strip());});
            var profiles=form.getList("Profiles",8);
            int per=Math.max(1,(h-107)/20);
            int start=pager(profiles.size(),per);
            for(int i=start;i<Math.min(profiles.size(),start+per);i++){
                String name=profiles.getString(i);
                int row=body+30+(i-start)*20;
                label(name,x+14,row+4,w-145,TEXT);
                btn(x+w-128,row,83,t("load"),false,true,()->send("profile load "+name));
                btn(x+w-40,row,26,"×",false,true,()->send("profile delete "+name));
            }
            if(profiles.isEmpty())label(t("empty"),x+14,body+36,w-28,MUTED);
        }

        @Override void renderIcons(GuiGraphics g,int mx,int my) {
            if(tab!=0)return;
            for(int i=0;i<COLORS.length;i++){
                int left=x+14+i*27;
                g.fill(left+5,body+128,left+19,body+137,0xFF000000|COLORS[i]);
            }
        }
    }

    static final class Passes extends BunkerModuleScreen {
        private int who,right,mode;
        private String target="",minutes="60";
        Passes(CompoundTag view) { super(view); }

        @Override void layout() {
            tabs("passes","issue","history");
            if(tab==2) { history(); return; }
            if(tab==1) { issue(); return; }
            var passes=form.getList("Passes",10);
            int per=Math.max(1,(h-85)/28);
            int start=pager(passes.size(),per);
            if(passes.isEmpty()) label(t("no_passes"),x+14,body+8,w-28,MUTED);
            for(int i=start;i<Math.min(passes.size(),start+per);i++){
                var pass=passes.getCompound(i);
                int row=body+4+(i-start)*28;
                String id=pass.getString("ID");
                label(pass.getString("Name")+"  ·  "+t(pass.hasUUID("Group")?"group":"player"),x+14,row+2,w-116,TEXT);
                String state=pass.getBoolean("Used")?t("used"):pass.getLong("Until")<=System.currentTimeMillis()
                        ?t("expired"):t("duration."+pass.getString("Mode").replaceAll("[0-9]+","minutes"),pass.getString("Mode"));
                label(t("right."+pass.getString("Right"))+"  ·  "+state,x+14,row+13,w-116,MUTED);
                btn(x+w-99,row+4,85,t("revoke"),false,true,()->send("revoke "+id));
            }
        }

        private void issue() {
            int half=(w-32)/2, left=x+14, rightX=left+half+4;
            int row=body+8;
            btn(left,row,half,t("player"),who==0,true,()->{who=0;rebuildWidgets();});
            btn(rightX,row,half,t("group"),who==1,true,()->{who=1;rebuildWidgets();});
            input(left,row+24,w-28,who==1?"group_pda_code":"pda_code",target,16,value->target=value);
            String[] rights={"terminal","devices","both"};
            String[] modes={"always","once","minutes"};
            int third=(w-26)/3;
            for(int i=0;i<3;i++){
                int index=i;
                btn(left+i*third,row+49,third-4,t("right."+rights[i]),right==i,true,()->{right=index;rebuildWidgets();});
                btn(left+i*third,row+73,third-4,t("duration."+(i==2?"minutes_btn":modes[i])),mode==i,true,()->{mode=index;rebuildWidgets();});
            }
            if(mode==2) input(left,row+98,w-126,"minutes",minutes,6,value->minutes=value);
            btn(x+w-105,row+98,91,t("issue"),false,true,()->{
                String code=PdaProfile.normalizeCallSign(target);
                if(code.isEmpty()) { formStatus("module.pda_code_format"); return; }
                if(mode==2&&!minutes.matches("[1-9][0-9]{0,5}")) { formStatus("module.form.invalid"); return; }
                send((who==0?"player ":"group ")+code+" "+rights[right]+" "+(mode==2?minutes:modes[mode]));
            });
        }
    }

    static final class Power extends BunkerModuleScreen {
        private int refresh;
        Power(CompoundTag view){super(view);}

        @Override public void tick(){
            if(++refresh>=40){refresh=0;send("status");}
        }

        @Override void layout(){
            tabs("power");
            label(t("charge",form.getInt("Charge"),form.getInt("Capacity")),x+14,body+9,w-28,TEXT);
            label(UiText.text("cell.count",form.getInt("Cells"),Terminals.CELL_BAYS),x+14,body+40,w-28,MUTED);
            boolean shedding=form.getBoolean("Shedding");
            btn(x+14,body+67,w-28,t(shedding?"saving_active":"saving_inactive"),shedding,true,
                    ()->send("shedding "+onOff(!shedding)));
        }

        @Override void renderDetails(GuiGraphics g){
            int width=w-28;
            int fill=width*form.getInt("Charge")/Math.max(1,form.getInt("Capacity"));
            g.fill(x+14,body+25,x+14+width,body+30,0xFF344A4D);
            g.fill(x+14,body+25,x+14+fill,body+30,form.getInt("Charge")<=10?WARN:accent());
        }
    }

    static final class Loadout extends BunkerModuleScreen {
        private String name="",amount="";
        private int hotbar=1;
        Loadout(CompoundTag view) { super(view); }

        @Override void layout() {
            tabs("templates","kit_items","kit_drivers","reserve");
            switch(tab) {
                case 0 -> templates();
                case 1 -> equipment();
                case 2 -> drivers();
                case 3 -> reserve();
                default -> {}
            }
        }

        private void templates() {
            var entries=form.getList("Templates",8);
            int limit=form.getInt("Limit");
            label(t("template_count",entries.size(),limit),x+14,body+5,w-28,MUTED);
            input(x+14,body+17,w-111,"template_name",name,30,value->name=value);
            btn(x+w-89,body+17,75,t("create"),false,entries.size()<limit,()->{if(validName(name))send("new "+name.strip());});
            int per=Math.max(1,(h-117)/19);
            int start=pager(entries.size(),per);
            var active=form.getString("Selected");
            for(int i=start;i<Math.min(entries.size(),start+per);i++){
                int row=body+40+(i-start)*19;
                String kit=entries.getString(i);
                boolean selected=kit.equals(active);
                btn(x+14,row,w-62,kit,selected,true,()->send("select "+kit));
                btn(x+w-40,row,26,"×",false,true,()->send("delete "+kit));
            }
        }

        private void equipment() {
            boolean active=!form.getString("Selected").isEmpty();
            label(active?form.getString("Selected"):t("choose_kit"),x+14,body+3,w-28,MUTED);
            hotbar(body+15);
            input(x+14,body+40,w-155,"amount",amount,4,value->amount=value);
            btn(x+w-135,body+40,121,t("add_item"),false,active,()->quantityAction("add"));
            var items=form.getList("Items",10);
            int per=Math.max(1,(h-134)/19);
            int start=pager(items.size(),per);
            if(items.isEmpty()&&active) label(t("no_items"),x+14,body+64,w-28,MUTED);
            for(int i=start;i<Math.min(items.size(),start+per);i++){
                var row=items.getCompound(i);
                int y=body+60+(i-start)*19;
                int have=row.getInt("Have"), need=row.getInt("Need");
                label(itemName(row.getString("Item")),x+14,y+4,w-133,TEXT);
                label(have+" / "+need,x+w-105,y+4,62,have>=need?GOOD:WARN);
                btn(x+w-40,y,26,"×",false,true,()->send("remove "+row.getString("Item")));
            }
        }

        private void drivers() {
            boolean active=!form.getString("Selected").isEmpty();
            label(active?form.getString("Selected"):t("choose_kit"),x+14,body+4,w-28,MUTED);
            var drivers=FlashDrive.Driver.values();
            int per=Math.max(1,(h-96)/20);
            int start=pager(drivers.length,per);
            for(int i=start;i<Math.min(drivers.length,start+per);i++){
                var driver=drivers[i];
                boolean installed=(form.getInt("InstalledDrivers")&driver.bit())!=0;
                boolean wanted=(form.getInt("WantedDrivers")&driver.bit())!=0;
                int row=body+17+(i-start)*20;
                label(itemName(RaidStormfall.ID+":"+driver.id),x+14,row+4,w-215,TEXT);
                label(t(installed?"installed":"missing"),x+w-196,row+4,89,installed?GOOD:MUTED);
                btn(x+w-102,row,88,t(wanted?"required":"optional"),wanted,active,()->send("driver "+driver.id));
            }
        }

        private void reserve() {
            var stored=form.getList("Reserved",10);
            label(t("reserve_count",stored.size(),18),x+14,body+3,w-120,MUTED);
            hotbar(body+15);
            input(x+14,body+40,w-234,"amount",amount,3,value->amount=value);
            btn(x+w-218,body+40,108,t("reserve_item"),false,stored.size()<18,()->quantityAction("reserve"));
            btn(x+w-106,body+40,92,t("claim"),false,!stored.isEmpty(),()->send("claim"));
            int per=Math.max(1,(h-134)/17);
            int start=pager(stored.size(),per);
            for(int i=start;i<Math.min(stored.size(),start+per);i++){
                var row=stored.getCompound(i);
                label(row.getInt("Count")+" × "+itemName(row.getString("Item")),x+14,body+64+(i-start)*17,w-28,TEXT);
            }
        }

        private void hotbar(int y) {
            int step=(w-27)/9;
            for(int i=1;i<=9;i++){
                int slot=i;
                btn(x+14+(i-1)*step,y,step-4,"",hotbar==i,true,()->{hotbar=slot;rebuildWidgets();});
            }
        }

        private void quantityAction(String action) {
            if(minecraft.player==null || minecraft.player.getInventory().getItem(hotbar-1).isEmpty())return;
            if(amount.isBlank()) send(action+" "+hotbar);
            else if(amount.matches("[1-9][0-9]{0,3}")) send(action+" "+hotbar+" "+amount);
        }

        @Override void renderIcons(GuiGraphics g,int mx,int my) {
            if((tab!=1&&tab!=3)||minecraft.player==null)return;
            int step=(w-27)/9;
            for(int i=0;i<9;i++){
                int left=x+14+i*step;
                var stack=minecraft.player.getInventory().getItem(i);
                g.drawString(font,Integer.toString(i+1),left+3,body+19,hotbar==i?GOOD:MUTED,false);
                if(!stack.isEmpty()) {
                    int icon=left+(step-16)/2+4;
                    g.renderItem(stack,icon,body+15);
                    g.renderItemDecorations(font,stack,icon,body+15);
                    if(mx>=left&&mx<left+step-4&&my>=body+15&&my<body+32) g.renderTooltip(font,stack,mx,my);
                }
            }
        }
    }
}
