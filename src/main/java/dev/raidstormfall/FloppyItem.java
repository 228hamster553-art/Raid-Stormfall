package dev.raidstormfall;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class FloppyItem extends Item {
    static final int WIDTH=64, HEIGHT=32, INK_BYTES=WIDTH*HEIGHT/8;
    private static final String COLOR="FloppyColor", INK="FloppyInk";
    private static final Map<ServerPlayer,Drawing> DRAWINGS=new WeakHashMap<>();

    private record Drawing(InteractionHand hand,ItemStack disk,long token,long expires) {}

    FloppyItem(Properties properties){super(properties);}

    static boolean isFloppy(ItemStack stack){
        return !stack.isEmpty()&&(stack.getItem() instanceof FloppyItem||BunkerEconomy.isDisk(stack));
    }

    static DyeColor color(ItemStack stack){
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        return data.contains(COLOR)?DyeColor.byId(data.getInt(COLOR)):DyeColor.WHITE;
    }

    static ItemStack preview(DyeColor color){
        var stack=new ItemStack(Vant.DATA.get());
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.putInt(COLOR,color.getId()));
        return stack;
    }

    static byte[] ink(ItemStack stack){
        var bytes=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getByteArray(INK);
        return bytes.length==INK_BYTES?bytes:new byte[INK_BYTES];
    }

    static boolean marked(byte[] pixels,int x,int y){
        int index=y*WIDTH+x;
        return (pixels[index>>>3]&(1<<(index&7)))!=0;
    }

    static boolean blank(byte[] pixels){
        for(byte row:pixels)if(row!=0)return false;
        return true;
    }

    static void setInk(ItemStack stack,byte[] pixels){
        if(pixels.length!=INK_BYTES)return;
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
            if(blank(pixels))tag.remove(INK);
            else tag.putByteArray(INK,pixels.clone());
        });
    }

    static ItemStack eraseFiles(ItemStack disk){
        var empty=new ItemStack(disk.getItem());
        var data=disk.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        var appearance=new CompoundTag();
        for(String key:Arrays.asList(COLOR,INK)){
            if(data.contains(key))appearance.put(key,data.get(key).copy());
        }
        if(!appearance.isEmpty())empty.set(DataComponents.CUSTOM_DATA,CustomData.of(appearance));
        return empty;
    }

    static boolean dye(ItemStack disk,ItemStack dye,Player player){
        if(!(dye.getItem() instanceof DyeItem pigment)||color(disk)==pigment.getDyeColor())return false;
        CustomData.update(DataComponents.CUSTOM_DATA,disk,tag->tag.putInt(COLOR,pigment.getDyeColor().getId()));
        if(!player.getAbilities().instabuild)dye.shrink(1);
        return true;
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand){
        return useFloppy(level,player,hand);
    }

    static InteractionResultHolder<ItemStack> useFloppy(Level level,Player player,InteractionHand hand){
        var disk=player.getItemInHand(hand);
        var other=player.getItemInHand(hand==InteractionHand.MAIN_HAND?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
        if(player.isShiftKeyDown()){
            if(player instanceof ServerPlayer server){
                long token=server.getRandom().nextLong();
                DRAWINGS.put(server,new Drawing(hand,disk,token,level.getGameTime()+20*60*20));
                var arm=hand==InteractionHand.MAIN_HAND?player.getMainArm():player.getMainArm().getOpposite();
                PacketDistributor.sendToPlayer(server,new LabelOpen(token,color(disk),arm,ink(disk)));
            }
            return InteractionResultHolder.sidedSuccess(disk,level.isClientSide);
        }
        if(other.getItem() instanceof DyeItem){
            if(!level.isClientSide)dye(disk,other,player);
            return InteractionResultHolder.sidedSuccess(disk,level.isClientSide);
        }
        return InteractionResultHolder.pass(disk);
    }

    @Override public InteractionResult useOn(UseOnContext context){
        return FloppySurface.place(context);
    }

    private static void save(ServerPlayer player,LabelSave packet){
        var drawing=DRAWINGS.get(player);
        if(drawing==null||drawing.token()!=packet.token())return;
        DRAWINGS.remove(player);
        if(player.isAlive()&&player.level().getGameTime()<=drawing.expires()
                &&player.getItemInHand(drawing.hand())==drawing.disk()&&isFloppy(drawing.disk())){
            setInk(drawing.disk(),packet.ink());
            player.getInventory().setChanged();
        }
    }

    record LabelOpen(long token,DyeColor color,HumanoidArm arm,byte[] ink) implements CustomPacketPayload {
        static final Type<LabelOpen> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"floppy_held_inspection_open"));
        @Override public Type<LabelOpen> type(){return TYPE;}
    }

    record LabelSave(long token,byte[] ink) implements CustomPacketPayload {
        static final Type<LabelSave> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID,"floppy_label_save"));
        @Override public Type<LabelSave> type(){return TYPE;}
    }

    static void network(RegisterPayloadHandlersEvent event){
        var registrar=event.registrar("1");
        registrar.playToClient(LabelOpen.TYPE,net.minecraft.network.codec.StreamCodec.of(
                (buffer,packet)->{buffer.writeLong(packet.token());buffer.writeEnum(packet.color());buffer.writeEnum(packet.arm());buffer.writeByteArray(packet.ink());},
                buffer->new LabelOpen(buffer.readLong(),buffer.readEnum(DyeColor.class),buffer.readEnum(HumanoidArm.class),buffer.readByteArray(INK_BYTES))),
                (packet,context)->FloppyLabelScreen.open(packet));
        registrar.playToServer(LabelSave.TYPE,net.minecraft.network.codec.StreamCodec.of(
                (buffer,packet)->{buffer.writeLong(packet.token());buffer.writeByteArray(packet.ink());},
                buffer->new LabelSave(buffer.readLong(),buffer.readByteArray(INK_BYTES))),
                (packet,context)->{if(context.player() instanceof ServerPlayer player)save(player,packet);});
    }
}
