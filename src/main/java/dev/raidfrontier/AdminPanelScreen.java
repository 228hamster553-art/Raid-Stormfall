package dev.raidfrontier;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

final class AdminPanelScreen extends Screen {
    private static final int PANEL=0xF017252E, TEXT=0xFFE2E9DF, MUTED=0xFFABC0BA, ACCENT=0xFF81C2B8;

    private record Part(String name,boolean arg,String type,String range,String syntax) {
        int axes() {
            return switch(type){case "BlockPos","Vec3"->3;case "Vec2","ColumnPos"->2;default->0;};
        }
        String hint() {
            if(!range.isEmpty())return range;
            return switch(type){
                case "Entity","GameProfile"->"@s / @p / @a";
                case "ResourceLocation","Resource","ResourceKey"->"namespace:id";
                case "Bool"->"true / false";
                default->type;
            };
        }
    }

    private record Form(String title,List<Part> parts,List<Part> fields,AdminCommandCatalog.Section section,String description) {}

    private final List<Form> forms=new ArrayList<>();
    private final List<FieldButton> rowButtons=new ArrayList<>();
    private List<Form> matches=List.of();
    private List<String> groups=List.of();
    private Form selected;
    private String[][] values;
    private String category="all",group="all",search="",status="";
    private int panel,panelHeight,left,top,page,fieldPage,listCapacity,fieldCapacity,nav;

    private AdminPanelScreen(CompoundTag data) {
        super(UiText.component("admin.title"));
        for(var raw:data.getList("Commands",Tag.TAG_COMPOUND)){
            var parts=new ArrayList<Part>();
            var displayed=new StringJoiner(" ","/","");
            for(var element:((CompoundTag)raw).getList("Path",Tag.TAG_COMPOUND)){
                var tag=(CompoundTag)element;
                var part=new Part(tag.getString("Name"),tag.getBoolean("Arg"),
                        tag.getString("Type"),tag.getString("Range"),tag.getString("String"));
                displayed.add(part.arg()?"<"+part.name()+">":part.name());
                parts.add(part);
            }
            if(parts.isEmpty())continue;
            var literal=parts.stream().filter(part->!part.arg()).map(Part::name).toList();
            var section=AdminCommandCatalog.section(literal);
            forms.add(new Form(displayed.toString(),List.copyOf(parts),parts.stream().filter(Part::arg).toList(),
                    section,AdminCommandCatalog.describe(literal,section)));
        }
    }

    static void open(CompoundTag data){Minecraft.getInstance().setScreen(new AdminPanelScreen(data));}

    @Override protected void init(){
        panel=Math.min(570,width-12);
        panelHeight=Math.min(350,height-10);
        left=(width-panel)/2;
        top=(height-panelHeight)/2;
        nav=Math.min(126,panel/3);
        listCapacity=Math.max(1,(panelHeight-119)/19);
        fieldCapacity=Math.max(1,(panelHeight-120)/34);
        rowButtons.clear();
        if(selected==null)initList();
        else initForm();
    }

    private void initList(){
        int content=left+nav+12, contentWidth=panel-nav-22;
        int n=0;
        for(var key:AdminCommandCatalog.CATEGORIES){
            if(!key.equals("all")&&forms.stream().noneMatch(form->form.section().category().equals(key))) continue;
            widget(AdminCommandCatalog.category(key),left+8,top+29+n++*18,nav-9,category.equals(key),()->{
                category=key;group="all";search="";page=0;rebuildWidgets();
            });
        }
        groups=new ArrayList<>();
        groups.add("all");
        forms.stream().filter(form->category.equals("all")||category.equals(form.section().category()))
                .map(form->form.section().group()).distinct().sorted().forEach(groups::add);
        if(!category.equals("all")) {
            int subY=top+35+n*18;
            for(var key:groups) {
                if(subY+16>=top+panelHeight-8)break;
                widget(AdminCommandCatalog.group(key),left+14,subY,nav-15,group.equals(key),()->chooseGroup(key));
                subY+=17;
            }
        }
        var query=new EditBox(font,content,top+28,contentWidth,16,UiText.component("admin.search"));
        query.setHint(UiText.component("admin.search"));
        query.setMaxLength(120);
        query.setValue(search);
        query.setResponder(value->{search=value;page=0;updateRows();});
        addRenderableWidget(query);
        widget("‹",content,top+49,22,false,()->changeGroup(-1));
        widget("›",content+contentWidth-22,top+49,22,false,()->changeGroup(1));
        for(int i=0;i<listCapacity;i++){
            int index=i;
            var button=new FieldButton(content,top+73+i*19,contentWidth,17,"",ACCENT,false,()->select(page*listCapacity+index));
            rowButtons.add(addRenderableWidget(button));
        }
        footer("‹",content,25,()->changePage(-1));
        footer("›",content+28,25,()->changePage(1));
        footer(UiText.text("satellites.close"),left+panel-68,58,this::onClose);
        updateRows();
    }

    private void changeGroup(int delta){
        int index=groups.indexOf(group);
        chooseGroup(groups.get(Math.floorMod(index+delta,groups.size())));
    }

    private void chooseGroup(String key) {
        group=key;search="";page=0;rebuildWidgets();
    }

    private void select(int index){
        if(index>=matches.size())return;
        selected=matches.get(index);
        values=new String[selected.fields().size()][];
        for(int i=0;i<values.length;i++){
            values[i]=new String[Math.max(1,selected.fields().get(i).axes())];
            java.util.Arrays.fill(values[i],"");
        }
        fieldPage=0;status="";rebuildWidgets();
    }

    private void updateRows(){
        String filter=search.strip().toLowerCase(Locale.ROOT);
        matches=forms.stream().filter(form->{
            if(!filter.isEmpty())
                return (form.title()+" "+form.description()+" "+AdminCommandCatalog.group(form.section().group())+" "+
                        AdminCommandCatalog.category(form.section().category())).toLowerCase(Locale.ROOT).contains(filter);
            return (category.equals("all")||category.equals(form.section().category()))
                    &&(group.equals("all")||group.equals(form.section().group()));
        }).toList();
        page=Math.clamp(page,0,lastPage(matches.size(),listCapacity));
        for(int i=0;i<rowButtons.size();i++){
            int index=page*listCapacity+i;
            var button=rowButtons.get(i);
            button.visible=index<matches.size();
            if(button.visible){
                var form=matches.get(index);
                button.setMessage(Component.literal(form.title()));
                button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(form.description())));
            }
        }
    }

    private void changePage(int offset){
        if(selected==null){page=Math.clamp(page+offset,0,lastPage(matches.size(),listCapacity));updateRows();}
        else {fieldPage=Math.clamp(fieldPage+offset,0,lastPage(selected.fields().size(),fieldCapacity));rebuildWidgets();}
    }

    private static int lastPage(int size,int capacity){return Math.max(0,(size-1)/capacity);}

    private void initForm(){
        int begin=fieldPage*fieldCapacity;
        for(int i=begin;i<Math.min(begin+fieldCapacity,selected.fields().size());i++){
            var part=selected.fields().get(i);
            int y=top+86+(i-begin)*34;
            if(part.axes()==0) {
                field(i,0,left+12,y,panel-24,part.hint(),256);
                continue;
            }
            int step=(panel-156)/part.axes();
            for(int axis=0;axis<part.axes();axis++){
                String name=axis==0?"X":part.axes()==2||axis==2?"Z":"Y";
                field(i,axis,left+12+axis*step,y,step-5,name,24);
            }
            int index=i;
            widget(UiText.text("admin.position_me"),left+panel-137,y,58,false,()->fill(index,false));
            widget(UiText.text("admin.position_target"),left+panel-75,y,63,false,()->fill(index,true));
        }
        if(selected.fields().size()>fieldCapacity){
            footer("‹",left+83,23,()->changePage(-1));
            footer("›",left+110,23,()->changePage(1));
        }
        footer(UiText.text("back_to_list"),left+10,68,()->{selected=null;status="";rebuildWidgets();});
        footer(UiText.text("admin.copy"),left+panel-147,63,()->submit(false));
        footer(UiText.text("admin.run"),left+panel-80,70,()->submit(true));
    }

    private void field(int index,int axis,int x,int y,int width,String hint,int max){
        var input=new EditBox(font,x,y,width,16,Component.literal(hint));
        input.setMaxLength(max);
        input.setHint(Component.literal(hint));
        input.setValue(values[index][axis]);
        input.setResponder(value->{values[index][axis]=value;status="";});
        addRenderableWidget(input);
    }

    private void fill(int index,boolean target){
        var player=minecraft.player;
        if(player==null)return;
        var pos=player.position();
        if(target){
            var hit=player.pick(64,1,false);
            if(!(hit instanceof BlockHitResult block)||hit.getType()!=HitResult.Type.BLOCK){status="no_target";return;}
            pos=net.minecraft.world.phys.Vec3.atLowerCornerOf(block.getBlockPos());
        }
        var part=selected.fields().get(index);
        double[] coordinates=part.axes()==3?new double[]{pos.x,pos.y,pos.z}:new double[]{pos.x,pos.z};
        for(int i=0;i<coordinates.length;i++){
            double coordinate=coordinates[i];
            values[index][i]=part.type().equals("BlockPos")||part.type().equals("ColumnPos")
                    ?Integer.toString(net.minecraft.util.Mth.floor(coordinate)):String.format(Locale.ROOT,"%.2f",coordinate);
        }
        status="";rebuildWidgets();
    }

    private void widget(String text,int x,int y,int width,boolean selected,Runnable action){
        addRenderableWidget(new FieldButton(x,y,width,16,text,ACCENT,selected,action));
    }
    private void footer(String text,int x,int width,Runnable action){widget(text,x,top+panelHeight-22,width,false,action);}

    private String command(boolean preview){
        var result=new StringJoiner(" ");
        int arg=0;
        for(var part:selected.parts()){
            if(!part.arg()){result.add(part.name());continue;}
            var tokens=values[arg++];
            if(part.axes()>0){
                for(int i=0;i<tokens.length;i++){
                    String axis=tokens[i].strip();
                    if(axis.isEmpty()||axis.chars().anyMatch(Character::isWhitespace)){
                        if(!preview)return null;
                        axis=i==0?"<x>":tokens.length==2||i==2?"<z>":"<y>";
                    }
                    result.add(axis);
                }
                continue;
            }
            String text=tokens[0].strip().replace('\n',' ').replace('\r',' ');
            if(text.isEmpty()){
                if(!preview)return null;
                text="<"+part.name()+">";
            } else if(part.syntax().equals("QUOTABLE_PHRASE")&&!text.startsWith("\""))
                text=StringArgumentType.escapeIfRequired(text);
            result.add(text);
        }
        return result.toString();
    }

    private void submit(boolean run){
        String text=command(false);
        if(text==null){status="missing_value";return;}
        if(text.length()>256){status="command_too_long";return;}
        if(!run){minecraft.keyboardHandler.setClipboard("/"+text);status="copied";}
        else if(minecraft.getConnection()!=null){onClose();minecraft.getConnection().sendCommand(text);}
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(vertical==0)return super.mouseScrolled(x,y,horizontal,vertical);
        changePage(vertical<0?1:-1);return true;
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float delta){}

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta){
        FieldUi.shade(g,width,height);
        g.fill(left,top,left+panel,top+panelHeight,PANEL);
        g.fill(left,top,left+panel,top+2,ACCENT);
        g.drawString(font,title,left+10,top+9,TEXT,false);
        if(selected==null){
            g.fill(left+nav+4,top+26,left+nav+5,top+panelHeight-9,0x80648083);
            String label=!search.isBlank()?UiText.text("admin.search_results"):AdminCommandCatalog.group(group);
            g.drawCenteredString(font,font.plainSubstrByWidth(label,panel-nav-74),left+nav+12+(panel-nav-22)/2,top+53,MUTED);
            int footerX=left+nav+70;
            fitted(g,UiText.text("admin.pages",page+1,lastPage(matches.size(),listCapacity)+1,matches.size()),
                    footerX,top+panelHeight-18,left+panel-74-footerX,MUTED);
            if(matches.isEmpty())fitted(g,UiText.text("admin.empty"),left+nav+14,top+77,panel-nav-25,MUTED);
        } else {
            var section=selected.section();
            fitted(g,AdminCommandCatalog.category(section.category())+"  /  "+AdminCommandCatalog.group(section.group()),
                    left+12,top+24,panel-24,ACCENT);
            var description=font.split(Component.literal(selected.description()),panel-24);
            for(int i=0;i<Math.min(2,description.size());i++)g.drawString(font,description.get(i),left+12,top+39+10*i,TEXT,false);
            fitted(g,"/"+command(true),left+12,top+63,panel-24,MUTED);
            int begin=fieldPage*fieldCapacity;
            for(int i=begin;i<Math.min(begin+fieldCapacity,selected.fields().size());i++){
                var part=selected.fields().get(i);
                String hint=part.axes()>0?"  ·  ~ / ^":"";
                fitted(g,part.name()+hint,left+12,top+75+(i-begin)*34,panel-24,TEXT);
            }
            if(!status.isEmpty())fitted(g,UiText.text("admin."+status),left+12,top+panelHeight-35,panel-24,ACCENT);
        }
        super.render(g,mouseX,mouseY,delta);
    }

    private void fitted(GuiGraphics g,String text,int x,int y,int width,int color){
        g.drawString(font,font.plainSubstrByWidth(text,Math.max(1,width)),x,y,color,false);
    }
}
