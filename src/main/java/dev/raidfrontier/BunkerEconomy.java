package dev.raidfrontier;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class BunkerEconomy {
    static final int LIMIT = 999_999_999;
    static final String PRICE_ID = "raidfrontier:data_drive";
    static final String CREDIT_ID = "raidfrontier:credit_chip";
    private static final String BALANCE = "TerminalData", DRIVE_BALANCE = "TerminalDrives",
            FREE = "RecyclerClaimed", VALUE = "RaidDataValue";
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(RaidFrontier.ID);
    static final net.neoforged.neoforge.registries.DeferredItem<Drive> DISK =
            ITEMS.register("data_drive",()->new Drive(true));
    static final net.neoforged.neoforge.registries.DeferredItem<Drive> CHIP =
            ITEMS.register("credit_chip",()->new Drive(false));

    static void register(IEventBus bus) { ITEMS.register(bus); Recycler.register(bus); }

    static int balance(ServerPlayer owner) {
        return Math.clamp(PdaProfile.get(owner).player(owner).getInt(BALANCE),0,LIMIT);
    }

    static int driveBalance(ServerPlayer owner) {
        return Math.clamp(PdaProfile.get(owner).player(owner).getInt(DRIVE_BALANCE),0,LIMIT);
    }

    private static void setBalance(ServerPlayer owner, String account, int amount) {
        var profiles=PdaProfile.get(owner);
        profiles.player(owner).putInt(account,amount);
        profiles.setDirty();
    }

    static boolean hasDrives(ServerPlayer owner, int amount) {
        long funds=driveBalance(owner);
        for (int i=0;i<owner.getInventory().getContainerSize() && funds<amount;i++) {
            var stack=owner.getInventory().getItem(i);
            if(isDisk(stack))funds+=(long)value(stack)*stack.getCount();
        }
        return funds>=amount;
    }

    static boolean spendDrives(ServerPlayer owner,int amount) {
        if(amount<0||!hasDrives(owner,amount))return false;
        int balance=driveBalance(owner);
        if(amount<=balance) {
            if(amount>0)setBalance(owner,DRIVE_BALANCE,balance-amount);
            return true;
        }
        int remaining=amount-balance;
        int change=0;
        var bag=owner.getInventory();
        for(int i=0;i<bag.getContainerSize()&&remaining>0;i++) {
            var disk=bag.getItem(i);
            if(!isDisk(disk))continue;
            int value=value(disk);
            int used=Math.min(disk.getCount(),(int)((remaining+(long)value-1)/value));
            disk.shrink(used);
            long paid=(long)used*value;
            if(paid>=remaining){change=(int)(paid-remaining);remaining=0;}
            else remaining-=(int)paid;
        }
        setBalance(owner,DRIVE_BALANCE,change);
        bag.setChanged();
        return true;
    }

    static boolean debit(ServerPlayer owner,int cost) {
        int now=balance(owner);
        if(cost<0||now<cost)return false;
        if(cost!=0)setBalance(owner,BALANCE,now-cost);
        return true;
    }

    static boolean firstRecycler(ServerPlayer owner) { return !PdaProfile.get(owner).player(owner).getBoolean(FREE); }

    enum Product {
        RECYCLER(5000,1), BENCH(5000,1), HEATER(2500,1), LOCKER(10000,1),
        LOW(500,16), MEDIUM(500,16), HIGH(500,16),
        INTERFACE(2500,1), ACCESS(3000,1), ENERGY(8000,1), LOADOUT(4000,1), CONTROL(20000,1),
        LOADOUT_EXTENDED(BunkerProfiles.UPGRADE_COST,1), ORE_SCANNER(50000,1), LABORATORY(10000,1), ENERGY_STORAGE(8000,1), ENERGY_WIRE(500,8);
        final int cost,count;
        Product(int cost,int count){this.cost=cost;this.count=count;}
        Item item() {
            return switch(this){
                case RECYCLER -> PhysicalRecycler.BLOCK.get().asItem();
                case BENCH -> PowerCables.ENGINEERING.get().asItem();
                case HEATER -> PowerCables.HEATER.get().asItem();
                case LOCKER -> PowerCables.LOCKER.get().asItem();
                case LOW,MEDIUM,HIGH -> PowerCables.cableItem(ordinal()-LOW.ordinal());
                case INTERFACE -> BunkerSystems.item(BunkerSystems.Kind.INTERFACE);
                case ACCESS -> BunkerSystems.item(BunkerSystems.Kind.ACCESS);
                case ENERGY -> BunkerSystems.item(BunkerSystems.Kind.ENERGY);
                case LOADOUT,LOADOUT_EXTENDED -> BunkerSystems.item(BunkerSystems.Kind.LOADOUT);
                case CONTROL -> BunkerSystems.item(BunkerSystems.Kind.CONTROL);
                case ORE_SCANNER -> BunkerSystems.item(BunkerSystems.Kind.ORE_SCANNER);
                case LABORATORY -> BunkerSystems.item(BunkerSystems.Kind.LABORATORY);
                case ENERGY_STORAGE -> EnergyStorage.BLOCK.get().asItem();
                case ENERGY_WIRE -> EnergyStorage.WIRE.get();
            };
        }
    }

    static boolean buy(ServerPlayer player,int selection) {
        if(selection<0||selection>=Product.values().length)return false;
        Product product=Product.values()[selection];
        if(product==Product.LOADOUT_EXTENDED)return BunkerProfiles.upgrade(player);
        int price=product==Product.RECYCLER&&firstRecycler(player)?0:product.cost;
        if(!debit(player,price))return false;
        if(product==Product.RECYCLER) {
            var profile=PdaProfile.get(player);
            profile.player(player).putBoolean(FREE,true);
            profile.setDirty();
        }
        player.getInventory().placeItemBackInInventory(new ItemStack(product.item(),product.count));
        return true;
    }

    static boolean withdraw(ServerPlayer player,int amount) {
        if(amount<=0||!debit(player,amount))return false;
        player.getInventory().placeItemBackInInventory(credit(amount));
        return true;
    }

    static boolean deposit(ServerPlayer player,ItemStack stack) {
        boolean cd=isDisk(stack);
        int value=value(stack), current=cd?driveBalance(player):balance(player);
        if(value<=0||value>LIMIT-current)return false;
        setBalance(player,cd?DRIVE_BALANCE:BALANCE,current+value);
        stack.shrink(1);
        player.getInventory().setChanged();
        return true;
    }

    static boolean isDisk(ItemStack stack) { return stack.is(DISK.get()); }
    static boolean isCredit(ItemStack stack) { return stack.is(CHIP.get()); }
    static boolean isMoney(ItemStack stack) { return isDisk(stack)||isCredit(stack); }
    static int value(ItemStack stack) {
        if(!isMoney(stack))return 0;
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY);
        return data.contains(VALUE)?Math.clamp(data.copyTag().getInt(VALUE),1,LIMIT):1;
    }

    static ItemStack disk(int value) { return currency(value,true); }
    static ItemStack credit(int value) { return currency(value,false); }

    static ItemStack currency(int value,boolean cd) {
        if(value<=0)return ItemStack.EMPTY;
        ItemStack stack=new ItemStack(cd?DISK.get():CHIP.get());
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.putInt(VALUE,Math.min(LIMIT,value)));
        return stack;
    }

    static long total(List<ItemStack> stacks,boolean cd) {
        long sum=0;
        for(var item:stacks) if(cd?isDisk(item):isCredit(item)) sum+=(long)value(item)*item.getCount();
        return sum;
    }

    static int salvage(ItemStack stack) {
        if(stack.isEmpty()||isMoney(stack))return 0;
        Item i=stack.getItem();
        if(i==Items.NETHER_STAR)return 1200;
        if(i==Items.NETHERITE_INGOT)return 720;
        if(i==Items.NETHERITE_SCRAP||i==Items.ANCIENT_DEBRIS)return 150;
        if(i==Items.DIAMOND||i==Items.EMERALD)return 85;
        if(i==Items.DIAMOND_BLOCK||i==Items.EMERALD_BLOCK)return 670;
        if(i==Items.GOLD_BLOCK)return 110;
        if(i==Items.IRON_BLOCK)return 85;
        if(i==Items.COPPER_BLOCK||i==Items.COAL_BLOCK||i==Items.REDSTONE_BLOCK||i==Items.LAPIS_BLOCK)return 24;
        if(i==Items.GOLD_INGOT||i==Items.QUARTZ)return 14;
        if(i==Items.IRON_INGOT||i==Items.AMETHYST_SHARD)return 11;
        if(i==Items.RAW_GOLD||i==Items.RAW_IRON)return 7;
        if(i==Items.COPPER_INGOT||i==Items.LAPIS_LAZULI||i==Items.REDSTONE)return 4;
        if(i==Items.RAW_COPPER||i==Items.COAL||i==Items.CHARCOAL)return 3;
        if(i==Items.OBSIDIAN||i==Items.CRYING_OBSIDIAN)return 5;
        if(i==Items.IRON_NUGGET||i==Items.GOLD_NUGGET)return 1;
        if(i instanceof BlockItem)return 1;
        return BuiltInRegistries.ITEM.getKey(i).getNamespace().equals("minecraft")?2:1;
    }

    private static final class Drive extends Item {
        private final boolean cd;
        Drive(boolean cd){super(new Item.Properties().stacksTo(1));this.cd=cd;}
        @Override public Component getName(ItemStack stack) {
            return UiText.component(cd?"economy.disk":"economy.credit_item",value(stack));
        }
        @Override public void appendHoverText(ItemStack stack,TooltipContext context,List<Component> lines,TooltipFlag flags) {
            lines.add(UiText.component(cd?"economy.deposit_drive":"economy.deposit_hint"));
            lines.add(UiText.component("economy.order_disk_hint"));
        }
    }
}
