package dev.raidstormfall;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

final class AdminPanelScreen extends Screen {
    private static final int TEXT=VantScreen.PALE, MUTED=VantScreen.DIM, ACCENT=VantScreen.GOLD;

    private static String appIcon(String category){
        return switch(category){
            case "raids"->"depart";
            case "bunker"->"shop";
            case "map"->"map";
            case "world"->"terrain";
            case "players"->"group";
            case "service"->"settings";
            default->"note";
        };
    }

    private static final class DesktopButton extends Button {
        private final String icon;
        private final boolean selected;

        private DesktopButton(int x,int y,int w,int h,String title,String icon,boolean selected,Runnable run){
            super(x,y,w,h,Component.literal(title),ignored->run.run(),DEFAULT_NARRATION);
            this.icon=icon;
            this.selected=selected;
        }

        @Override protected void renderWidget(GuiGraphics g,int mouseX,int mouseY,float delta){
            int x=getX(),y=getY(),w=getWidth();
            var font=Minecraft.getInstance().font;
            boolean highlight=isHoveredOrFocused()||selected;
            if(icon==null){
                VantScreen.drawButtonFace(g,font,x,y,w,getMessage().getString(),false,highlight);
            }else if(getHeight()>30){
                VantScreen.drawDesktopIcon(g,font,icon,getMessage(),x,y,w,getHeight(),highlight);
            }else{
                VantScreen.drawButtonFace(g,font,x,y,w,"",false,highlight);
                VantScreen.drawGlyph(g,icon,x+4,y+1);
                String label=font.plainSubstrByWidth(getMessage().getString(),Math.max(1,w-22));
                g.drawString(font,label,x+19,y+4,highlight?ACCENT:TEXT,false);
            }
        }
    }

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
    private static final int ICON_HEIGHT=47;
    private static final Map<String, IconPosition> ICON_LAYOUT=new HashMap<>();
    private final java.util.SequencedMap<String, DesktopButton> icons=new LinkedHashMap<>();
    private final java.util.SequencedMap<String, AppWindow> windows=new LinkedHashMap<>();
    private List<DesktopButton> header=List.of();
    private AppWindow active, movingWindow;
    private IconDrag iconDrag;
    private int panel,panelHeight,left,top,dragX,dragY;
    private boolean desktopOnly;

    private record IconPosition(double x,double y) {}

    private static final class IconDrag {
        final String key;
        final double startX,startY;
        final int offsetX,offsetY;
        boolean moved;

        IconDrag(String key,DesktopButton icon,double x,double y){
            this.key=key;
            startX=x;
            startY=y;
            offsetX=(int)x-icon.getX();
            offsetY=(int)y-icon.getY();
        }
    }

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
        panel=Math.min(600,width-12);
        panelHeight=Math.min(370,height-10);
        left=(width-panel)/2;
        top=(height-panelHeight)/2;
        iconDrag=null;
        movingWindow=null;
        initDesktop();
        windows.values().forEach(AppWindow::layout);
        refreshInput();
    }

    private void initDesktop(){
        icons.clear();
        var apps=AdminCommandCatalog.CATEGORIES.stream().filter(key->key.equals("all")
                ||forms.stream().anyMatch(form->form.section().category().equals(key))).toList();
        int columns=Math.min(7,Math.max(4,(panel-18)/87));
        int rows=Math.ceilDiv(apps.size(),columns);
        int step=Math.min(90,(panel-18)/columns);
        int rowHeight=Math.min(57,Math.max(47,(panelHeight-43)/rows));
        int startX=left+(panel-columns*step)/2;
        int startY=top+panelHeight-16-rows*rowHeight;
        for(int i=0;i<apps.size();i++){
            String key=apps.get(i);
            String name=AdminCommandCatalog.category(key);
            var app=new DesktopButton(startX+i%columns*step,startY+i/columns*rowHeight,step-4,ICON_HEIGHT,
                    name,appIcon(key),false,()->openApp(key));
            var position=ICON_LAYOUT.get(key);
            if(position!=null){
                int x=left+2+(int)Math.round(position.x()*iconTravelX(app));
                int y=top+23+(int)Math.round(position.y()*iconTravelY());
                app.setX(x);
                app.setY(y);
            }
            app.setTooltip(Tooltip.create(Component.literal(name)));
            icons.put(key,app);
        }
    }

    private int iconTravelX(DesktopButton icon){return Math.max(0,panel-4-icon.getWidth());}
    private int iconTravelY(){return Math.max(0,panelHeight-39-ICON_HEIGHT);}

    private void refreshInput(){
        setFocused(null);
        clearWidgets();
        var exit=new DesktopButton(left+panel-57,top+4,52,15,UiText.text("vant.exit"),null,false,this::onClose);
        if(windows.isEmpty())header=List.of(exit);
        else{
            var desktop=new DesktopButton(left+panel-163,top+4,100,15,UiText.text("admin.desktop"),null,
                    desktopOnly,this::toggleDesktop);
            header=List.of(desktop,exit);
        }
        header.forEach(this::addWidget);
        if(desktopOnly||active==null)icons.values().forEach(this::addWidget);
        else active.widgets.forEach(this::addWidget);
    }

    private void toggleDesktop(){
        desktopOnly=!desktopOnly;
        refreshInput();
    }

    private void openApp(String key){
        var window=windows.get(key);
        if(window==null){
            window=new AppWindow(key,windows.size());
            window.layout();
        }
        desktopOnly=false;
        activate(window);
    }

    private void activate(AppWindow window){
        windows.remove(window.category);
        windows.put(window.category,window);
        active=window;
        refreshInput();
    }

    private void closeApp(AppWindow window){
        windows.remove(window.category);
        if(active==window)active=windows.isEmpty()?null:windows.lastEntry().getValue();
        refreshInput();
    }

    private AppWindow windowAt(double x,double y){
        if(desktopOnly)return null;
        for(var window:windows.reversed().values()){
            if(window.contains(x,y))return window;
        }
        return null;
    }

    private boolean clickWidget(List<? extends AbstractWidget> widgets,double x,double y,int button){
        for(var widget:widgets){
            if(!widget.mouseClicked(x,y,button))continue;
            if(children().contains(widget)){
                setFocused(widget);
                setDragging(button==0);
            }
            return true;
        }
        return false;
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        if(clickWidget(header,x,y,button))return true;
        var window=windowAt(x,y);
        if(window!=null){
            if(window!=active)activate(window);
            if(clickWidget(window.widgets,x,y,button))return true;
            if(button==0&&y<window.winY+19&&x<window.right()-24){
                movingWindow=window;
                dragX=(int)x-window.winX;
                dragY=(int)y-window.winY;
            }
            setFocused(null);
            return true;
        }
        if(button==0){
            for(var entry:icons.reversed().entrySet()){
                if(!entry.getValue().isMouseOver(x,y))continue;
                setFocused(null);
                iconDrag=new IconDrag(entry.getKey(),entry.getValue(),x,y);
                return true;
            }
        }
        return false;
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0)return super.mouseDragged(x,y,button,dx,dy);
        if(movingWindow!=null){
            movingWindow.move((int)x-dragX,(int)y-dragY);
            return true;
        }
        if(iconDrag!=null){
            moveIcon(x,y);
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }

    private void moveIcon(double x,double y){
        if(!iconDrag.moved&&Math.hypot(x-iconDrag.startX,y-iconDrag.startY)<3)return;
        iconDrag.moved=true;
        var icon=icons.get(iconDrag.key);
        icon.setX(Math.clamp((int)x-iconDrag.offsetX,left+2,left+2+iconTravelX(icon)));
        icon.setY(Math.clamp((int)y-iconDrag.offsetY,top+23,top+23+iconTravelY()));
    }

    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==0&&movingWindow!=null){
            movingWindow=null;
            return true;
        }
        if(button==0&&iconDrag!=null){
            moveIcon(x,y);
            var drag=iconDrag;
            iconDrag=null;
            var icon=icons.get(drag.key);
            if(drag.moved){
                ICON_LAYOUT.put(drag.key,new IconPosition(
                        (icon.getX()-left-2)/(double)Math.max(1,iconTravelX(icon)),
                        (icon.getY()-top-23)/(double)Math.max(1,iconTravelY())));
            }else if(icon.isMouseOver(x,y))openApp(drag.key);
            return true;
        }
        return super.mouseReleased(x,y,button);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        var window=windowAt(x,y);
        if(window==null||vertical==0)return super.mouseScrolled(x,y,horizontal,vertical);
        if(window!=active)activate(window);
        window.scroll((int)x,vertical<0?1:-1);
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE&&active!=null){
            if(desktopOnly)toggleDesktop();
            else if(active.selected!=null)active.backToFolder();
            else closeApp(active);
            return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float delta){}

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta){
        VantScreen.drawTerminalBackdrop(minecraft,g,width,height,delta);
        VantScreen.drawCrt(g,left,top,left+panel,top+panelHeight);
        VantScreen.drawWordmarkAt(g,font,left+panel/2,top+Math.min(85,panelHeight/3),
                Math.min(1.05f,(panel-35)/310f),VantScreen.GOLD,VantScreen.BORDER);
        g.fill(left+1,top+1,rightEdge()-1,top+21,VantScreen.PANEL);
        g.renderOutline(left,top,panel,panelHeight,VantScreen.BORDER);
        g.hLine(left,rightEdge()-1,top+21,VantScreen.BORDER);
        int titleWidth=windows.isEmpty()?panel-75:panel-181;
        fitted(g,title.getString(),left+9,top+7,titleWidth,ACCENT);
        g.fill(left+1,top+panelHeight-14,rightEdge()-1,top+panelHeight-1,VantScreen.PANEL);
        fitted(g,UiText.text("admin.desktop_open"),left+8,top+panelHeight-11,panel-16,MUTED);

        var hovered=windowAt(mouseX,mouseY);
        for(var entry:icons.entrySet()){
            if(iconDrag!=null&&iconDrag.moved&&iconDrag.key.equals(entry.getKey()))continue;
            renderWidget(entry.getValue(),g,mouseX,mouseY,delta,hovered==null&&iconDrag==null);
        }
        g.flush();
        int layer=0;
        if(!desktopOnly)for(var window:windows.values()){
            g.pose().pushPose();
            g.pose().translate(0,0,++layer*32);
            window.draw(g,mouseX,mouseY,delta,hovered==window&&movingWindow==null&&iconDrag==null);
            g.flush();
            g.pose().popPose();
        }
        g.pose().pushPose();
        g.pose().translate(0,0,(layer+1)*32);
        for(var button:header)renderWidget(button,g,mouseX,mouseY,delta,true);
        if(iconDrag!=null&&iconDrag.moved)
            renderWidget(icons.get(iconDrag.key),g,mouseX,mouseY,delta,false);
        g.flush();
        g.pose().popPose();
    }

    private int rightEdge(){return left+panel;}

    private static void renderWidget(AbstractWidget widget,GuiGraphics g,int mouseX,int mouseY,float delta,boolean hover){
        widget.render(g,hover?mouseX:-1,hover?mouseY:-1,delta);
    }

    private final class AppWindow {
        private final String category;
        private final List<AbstractWidget> widgets=new ArrayList<>();
        private final List<DesktopButton> rowButtons=new ArrayList<>();
        private List<Form> matches=List.of();
        private List<String> groups=List.of();
        private Form selected;
        private String[][] values;
        private String group="all",search="",status="";
        private int x,y,winX,winY,winWidth,winHeight;
        private int page,fieldPage,listCapacity,fieldCapacity,nav,folderPage;

        AppWindow(String category,int index){
            this.category=category;
            x=10+(index%5)*24;
            y=26+(index%5)*18;
        }

        private int bottom(){return winY+winHeight;}
        private int right(){return winX+winWidth;}

        private boolean contains(double x,double y){
            return x>=winX&&x<right()&&y>=winY&&y<bottom();
        }

        private void layout(){
            winWidth=Math.min(panel-14,Math.clamp(panel-70,235,420));
            winHeight=Math.min(panelHeight-37,Math.clamp(panelHeight-70,112,248));
            winX=Math.clamp(left+x,left+2,rightEdge()-2-winWidth);
            winY=Math.clamp(top+y,top+22,top+panelHeight-15-winHeight);
            nav=Math.min(128,winWidth/3);
            listCapacity=Math.max(1,(winHeight-85)/18);
            fieldCapacity=Math.max(1,(winHeight-106)/30);
            if(selected!=null)fieldPage=Math.clamp(fieldPage,0,lastPage(selected.fields().size(),fieldCapacity));
            rebuild();
        }

        private void move(int nextX,int nextY){
            nextX=Math.clamp(nextX,left+2,rightEdge()-2-winWidth);
            nextY=Math.clamp(nextY,top+22,top+panelHeight-15-winHeight);
            int dx=nextX-winX,dy=nextY-winY;
            for(var widget:widgets){
                widget.setX(widget.getX()+dx);
                widget.setY(widget.getY()+dy);
            }
            winX=nextX;
            winY=nextY;
            x=winX-left;
            y=winY-top;
        }

        private void rebuild(){
            widgets.clear();
            rowButtons.clear();
            widget("×",right()-22,winY+3,17,false,()->closeApp(this));
            if(selected==null)initList();
            else initForm();
            if(active==this&&!desktopOnly)refreshInput();
        }

        private void scroll(int x,int delta){
            if(selected==null&&x<winX+nav+7)changeFolderPage(delta,Math.max(1,(winHeight-75)/18));
            else changePage(delta);
        }

        private void draw(GuiGraphics g,int mouseX,int mouseY,float delta,boolean hover){
            VantScreen.drawWindowFrame(g,winX,winY,winWidth,winHeight,active==this);
            int titleWidth=winWidth-46;
            if(!status.isEmpty()){
                String notice=UiText.text("admin."+status);
                int noticeWidth=Math.min(titleWidth/2,font.width(notice));
                fitted(g,notice,right()-28-noticeWidth,winY+6,noticeWidth,TEXT);
                titleWidth-=noticeWidth+6;
            }
            fitted(g,AdminCommandCatalog.category(category),winX+15,winY+6,titleWidth,ACCENT);
            if(selected==null)drawList(g);
            else drawForm(g);
            for(var widget:widgets)renderWidget(widget,g,mouseX,mouseY,delta,hover);
        }

        private void initList(){
            int content=winX+nav+12, contentWidth=winWidth-nav-20;
            var query=input("admin.search",content,winY+25,contentWidth);
            query.setHint(UiText.component("admin.search"));
            query.setMaxLength(120);
            query.setValue(search);
            query.setResponder(value->{search=value;page=0;updateRows();});
            widgets.add(query);

            groups=new ArrayList<>();
            groups.add("all");
            forms.stream().filter(form->inCategory(form)).map(form->form.section().group())
                    .distinct().sorted().forEach(groups::add);
            int visibleFolders=Math.max(1,(winHeight-75)/18);
            folderPage=Math.clamp(folderPage,0,lastPage(groups.size(),visibleFolders));
            int folderStart=folderPage*visibleFolders;
            for(int i=folderStart;i<Math.min(groups.size(),folderStart+visibleFolders);i++){
                String key=groups.get(i);
                var folder=new DesktopButton(winX+7,winY+40+(i-folderStart)*18,nav-3,15,
                        AdminCommandCatalog.group(key),"folder",group.equals(key),()->chooseGroup(key));
                folder.setTooltip(Tooltip.create(Component.literal(AdminCommandCatalog.group(key))));
                widgets.add(folder);
            }
            if(groups.size()>visibleFolders){
                footer("‹",winX+8,22,()->changeFolderPage(-1,visibleFolders));
                footer("›",winX+33,22,()->changeFolderPage(1,visibleFolders));
            }

            for(int i=0;i<listCapacity;i++){
                int index=i;
                var button=new DesktopButton(content,winY+59+i*18,contentWidth,15,
                        "","note",false,()->select(page*listCapacity+index));
                rowButtons.add(button);
                widgets.add(button);
            }
            footer("‹",content,23,()->changePage(-1));
            footer("›",content+26,23,()->changePage(1));
            updateRows();
        }

        private boolean inCategory(Form form){
            return category.equals("all")||category.equals(form.section().category());
        }

        private void changeFolderPage(int delta,int capacity){
            folderPage=Math.clamp(folderPage+delta,0,lastPage(groups.size(),capacity));
            rebuild();
        }

        private void chooseGroup(String key){
            group=key;
            search="";
            page=0;
            rebuild();
        }

        private void select(int index){
            if(index>=matches.size())return;
            selected=matches.get(index);
            values=new String[selected.fields().size()][];
            for(int i=0;i<values.length;i++){
                values[i]=new String[Math.max(1,selected.fields().get(i).axes())];
                java.util.Arrays.fill(values[i],"");
            }
            fieldPage=0;status="";rebuild();
        }

        private void updateRows(){
            String filter=search.strip().toLowerCase(Locale.ROOT);
            matches=forms.stream().filter(this::inCategory)
                    .filter(form->group.equals("all")||group.equals(form.section().group()))
                    .filter(form->filter.isEmpty()||(form.title()+" "+form.description()+" "+
                            AdminCommandCatalog.group(form.section().group())).toLowerCase(Locale.ROOT).contains(filter))
                    .toList();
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
            else {fieldPage=Math.clamp(fieldPage+offset,0,lastPage(selected.fields().size(),fieldCapacity));rebuild();}
        }

        private static int lastPage(int size,int capacity){return Math.max(0,(size-1)/capacity);}

        private void initForm(){
            int begin=fieldPage*fieldCapacity;
            for(int i=begin;i<Math.min(begin+fieldCapacity,selected.fields().size());i++){
                var part=selected.fields().get(i);
                int y=winY+66+(i-begin)*30;
                if(part.axes()==0) {
                    field(i,0,winX+10,y,winWidth-20,part.hint(),256);
                    continue;
                }
                int step=(winWidth-146)/part.axes();
                for(int axis=0;axis<part.axes();axis++){
                    String name=axis==0?"X":part.axes()==2||axis==2?"Z":"Y";
                    field(i,axis,winX+10+axis*step,y,step-4,name,24);
                }
                int index=i;
                widget(UiText.text("admin.position_me"),right()-134,y,58,false,()->fill(index,false));
                widget(UiText.text("admin.position_target"),right()-72,y,63,false,()->fill(index,true));
            }
            if(selected.fields().size()>fieldCapacity){
                footer("‹",winX+78,23,()->changePage(-1));
                footer("›",winX+104,23,()->changePage(1));
            }
            footer(UiText.text("back_to_list"),winX+8,64,this::backToFolder);
            footer(UiText.text("admin.copy"),right()-144,63,()->submit(false));
            footer(UiText.text("admin.run"),right()-77,70,()->submit(true));
        }

        private EditBox input(String label,int x,int y,int width){
            return amberInput(UiText.component(label),x,y,width);
        }

        private EditBox amberInput(Component label,int x,int y,int width){
            var box=new EditBox(font,x+4,y+3,width-8,12,label);
            box.setTextColor(TEXT);
            box.setTextColorUneditable(MUTED);
            box.setBordered(false);
            return box;
        }

        private void backToFolder(){
            selected=null;
            status="";
            rebuild();
        }

        private void field(int index,int axis,int x,int y,int width,String hint,int max){
            var input=amberInput(Component.literal(hint),x,y,width);
            input.setMaxLength(max);
            input.setHint(Component.literal(hint));
            input.setValue(values[index][axis]);
            input.setResponder(value->{values[index][axis]=value;status="";});
            widgets.add(input);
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
            status="";rebuild();
        }

        private void widget(String text,int x,int y,int width,boolean selected,Runnable action){
            widgets.add(new DesktopButton(x,y,width,15,text,null,selected,action));
        }
        private void footer(String text,int x,int width,Runnable action){widget(text,x,bottom()-20,width,false,action);}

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

        private void drawList(GuiGraphics g){
            int content=winX+nav+12,contentWidth=winWidth-nav-20;
            g.vLine(winX+nav+5,winY+23,bottom()-5,VantScreen.BORDER);
            fitted(g,UiText.text("admin.folders"),winX+9,winY+27,nav-10,MUTED);
            inputFrame(g,content,winY+25,contentWidth);
            String label=!search.isBlank()?UiText.text("admin.search_results"):AdminCommandCatalog.group(group);
            fitted(g,label,content,winY+45,contentWidth,MUTED);
            fitted(g,UiText.text("admin.pages",page+1,lastPage(matches.size(),listCapacity)+1,matches.size()),
                    content+57,bottom()-17,contentWidth-57,MUTED);
            if(matches.isEmpty())fitted(g,UiText.text("admin.empty"),content+1,winY+62,contentWidth,TEXT);
        }

        private void drawForm(GuiGraphics g){
            var description=font.split(Component.literal(selected.description()),winWidth-20);
            for(int i=0;i<Math.min(2,description.size());i++)
                g.drawString(font,description.get(i),winX+10,winY+25+9*i,TEXT,false);
            fitted(g,"/"+command(true),winX+10,winY+45,winWidth-20,ACCENT);
            int begin=fieldPage*fieldCapacity;
            for(int i=begin;i<Math.min(begin+fieldCapacity,selected.fields().size());i++){
                var part=selected.fields().get(i);
                int y=winY+66+(i-begin)*30;
                String hint=part.axes()>0?"  ·  ~ / ^":"";
                fitted(g,part.name()+hint,winX+10,y-10,winWidth-20,MUTED);
                if(part.axes()==0)inputFrame(g,winX+10,y,winWidth-20);
                else{
                    int step=(winWidth-146)/part.axes();
                    for(int axis=0;axis<part.axes();axis++)inputFrame(g,winX+10+axis*step,y,step-4);
                }
            }
        }

    }

    private static void inputFrame(GuiGraphics g,int x,int y,int width){
        g.fill(x,y,x+width,y+15,VantScreen.BLACK);
        g.renderOutline(x,y,width,15,VantScreen.BORDER);
    }

    private void fitted(GuiGraphics g,String text,int x,int y,int width,int color){
        g.drawString(font,font.plainSubstrByWidth(text,Math.max(1,width)),x,y,color,false);
    }
}
