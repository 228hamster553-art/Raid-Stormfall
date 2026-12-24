package dev.raidstormfall;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

final class EnergyCell extends Item {
    static final int CAPACITY = 60;
    static final long GRACE = 15 * 60 * 20L;
    static final int WEAR_UNIT = 2 * 60 * 20;
    private static final String CLOCK = "RaidStormfallEnergy";

    record Wear(long graceUntil, long lastTick, int remainder, boolean installed, int heaters) {
        Wear(long graceUntil, long lastTick, int remainder, boolean installed) {
            this(graceUntil, lastTick, remainder, installed, 0);
        }
    }
    record Age(Wear state, int damage) {}

    EnergyCell() {
        super(new Item.Properties().durability(CAPACITY).setNoRepair());
    }

    static boolean isCell(ItemStack stack) { return !stack.isEmpty() && stack.getItem() instanceof EnergyCell; }

    static int finish(ItemStack stack){
        return Math.clamp(stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY)
                .copyTag().getInt("CellFinish"),0,MachineFinishes.COUNT-1);
    }

    @Override public net.minecraft.world.InteractionResultHolder<ItemStack> use(Level level,
            net.minecraft.world.entity.player.Player player,net.minecraft.world.InteractionHand hand){
        ItemStack cell=player.getItemInHand(hand);
        ItemStack other=player.getItemInHand(hand==net.minecraft.world.InteractionHand.MAIN_HAND
                ?net.minecraft.world.InteractionHand.OFF_HAND:net.minecraft.world.InteractionHand.MAIN_HAND);
        if(other.getItem() instanceof net.minecraft.world.item.DyeItem dye){
            int skin=MachineFinishes.Palette.ENERGY_CELL.index(dye.getDyeColor());
            if(!level.isClientSide&&skin!=finish(cell)){
                CustomData.update(DataComponents.CUSTOM_DATA,cell,tag->tag.putInt("CellFinish",skin));
                if(!player.isCreative())other.shrink(1);
            }
            return net.minecraft.world.InteractionResultHolder.sidedSuccess(cell,level.isClientSide);
        }
        return super.use(level,player,hand);
    }

    static long clock(ServerLevel level) { return level.getServer().overworld().getGameTime(); }

    static Age age(Wear state, int damage, long now, boolean installed) {
        return age(state, damage, now, installed, 0);
    }

    private static Age age(Wear state, int damage, long now, boolean installed, int heaters) {
        long start = state.installed() ? state.lastTick() : Math.max(state.lastTick(), state.graceUntil());
        long elapsed = Math.clamp(now - start, 0, (long) WEAR_UNIT * CAPACITY);
        long units = state.remainder() + elapsed * (state.installed() ? 1L + state.heaters() : 2L);
        int next = (int) Math.min(CAPACITY, damage + units / WEAR_UNIT);
        return new Age(new Wear(state.graceUntil(), Math.max(now, state.lastTick()), (int) (units % WEAR_UNIT), installed, heaters), next);
    }

    static void activate(ItemStack stack,long now,int heaters) {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
            var timing=tag.getCompound(CLOCK);
            timing.putLong("Last",now);
            timing.putBoolean("Installed",true);
            timing.putInt("Heaters",Math.clamp(heaters,0,PowerCables.MAX_HEATERS));
            tag.put(CLOCK,timing);
        });
    }

    static int remaining(ItemStack cell){return cell.isEmpty()?0:Math.max(0,CAPACITY-cell.getDamageValue());}

    static boolean spend(Iterable<ItemStack> cells,int amount){
        int total=0;
        for(var cell:cells)total+=remaining(cell);
        if(total<amount)return false;
        for(var cell:cells){
            int available=remaining(cell);
            if(available==0)continue;
            int debit=Math.min(available,amount);
            if(debit==available)cell.setCount(0);else cell.setDamageValue(cell.getDamageValue()+debit);
            amount-=debit;
            if(amount==0)break;
        }
        return true;
    }

    static void returnRemoved(net.minecraft.server.level.ServerPlayer player,ItemStack cell){
        park(cell,clock(player.serverLevel()));
        int left=remaining(cell)/2;
        if(left>0){
            cell.setDamageValue(CAPACITY-left);
            player.getInventory().placeItemBackInInventory(cell);
        }
        EnergyStorage.hint(player,"vant.cell_released");
    }

    static void park(ItemStack stack,long now){
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
            var timing=tag.getCompound(CLOCK);
            timing.putLong("Last",now);
            timing.putBoolean("Installed",true);
            timing.putInt("Heaters",0);
            tag.put(CLOCK,timing);
        });
    }

    static boolean update(ItemStack stack, long now, boolean installed) {
        return update(stack, now, installed, 0);
    }

    static boolean update(ItemStack stack, long now, boolean installed, int heaters) {
        if (!isCell(stack)) return false;
        int load = installed ? Math.clamp(heaters, 0, PowerCables.MAX_HEATERS) : 0;
        var custom = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag data = custom.contains(CLOCK) ? custom.copyTag().getCompound(CLOCK) : new CompoundTag();
        boolean initialized = data.contains("Last", Tag.TAG_LONG);
        Wear previous = initialized
                ? new Wear(data.getLong("Grace"), data.getLong("Last"), Math.clamp(data.getInt("Remainder"), 0, WEAR_UNIT - 1), data.getBoolean("Installed"), Math.clamp(data.getInt("Heaters"), 0, PowerCables.MAX_HEATERS))
                : new Wear(now + GRACE, now, 0, false);
        int damage = stack.getDamageValue();
        Age age = age(previous, damage, now, installed, load);
        if (age.damage() >= CAPACITY) {
            stack.setCount(0);
            return true;
        }
        if (initialized && damage == age.damage() && installed == previous.installed() && load == previous.heaters()) return false;
        Wear next = age.state();
        if (damage != age.damage()) stack.setDamageValue(age.damage());
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            CompoundTag timing = new CompoundTag();
            timing.putLong("Grace", next.graceUntil());
            timing.putLong("Last", next.lastTick());
            timing.putInt("Remainder", next.remainder());
            timing.putBoolean("Installed", next.installed());
            timing.putInt("Heaters", next.heaters());
            tag.put(CLOCK, timing);
        });
        return true;
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (level instanceof ServerLevel serverLevel) {
            long now = clock(serverLevel);
            if (now % 20 == 0 || !stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(CLOCK)) {
                update(stack, now, false);
            }
        }
    }

    @Override
    public int getEntityLifespan(ItemStack stack, Level level) {
        return (int) (GRACE + (long) WEAR_UNIT * CAPACITY / 2 + 20);
    }

    @Override
    public boolean onEntityItemUpdate(ItemStack stack, ItemEntity entity) {
        if (entity.level() instanceof ServerLevel level) {
            long now = clock(level);
            if (now % 20 == 0 || !stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(CLOCK)) {
                if (update(stack, now, false) && !stack.isEmpty()) entity.setItem(stack.copy());
            }
        }
        return false;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(UiText.component("cell.durability", Math.max(0, CAPACITY - stack.getDamageValue()), CAPACITY));
        tooltip.add(UiText.component("cell.tooltip"));
    }
}
