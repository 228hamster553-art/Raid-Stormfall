package dev.raidstormfall;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Terminals extends SavedData {
    private static final Factory<Terminals> FACTORY = new Factory<>(Terminals::new, Terminals::load, null);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Map<BlockPos, Station> stations = new HashMap<>();
    private final Set<BlockPos> powered = new HashSet<>();
    private final Set<BlockPos> poweredModules = new HashSet<>();
    private final Map<BlockPos, Integer> moduleLoads = new HashMap<>();
    private final Map<BlockPos,BlockPos> engineeringSources=new HashMap<>();
    private final Map<BlockPos,BlockPos> recyclingSources=new HashMap<>();
    private final Map<String, BlockPos> addresses = new HashMap<>();
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, RaidStormfall.ID);
    static final DeferredHolder<MenuType<?>, MenuType<TerminalsMenu>> MENU = MENUS.register("station",
            () -> IMenuTypeExtension.create(TerminalsMenu::new));

    private static final class Station {
        final String address;
        String guest = "";
        byte[] salt = {};
        byte[] passwordHash = {};

        final SimpleContainer heater = new SimpleContainer(CELL_BAYS);
        int active=-1;

        Station(String address, Terminals data) {
            this.address = address;
            heater.addListener(ignored -> data.setDirty());
        }

        boolean locked() { return passwordHash.length > 0; }
    }

    static final int CELL_BAYS=4;
    static final int TOTAL_CHARGE=CELL_BAYS*EnergyCell.CAPACITY;

    static void register(IEventBus bus) {
        MENUS.register(bus);
        bus.addListener(TerminalsMenu::registerPayloads);
        bus.addListener(EnergyInsertion::register);
    }

    private static Terminals data(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_terminals");
    }

    static void openTerminal(ServerPlayer player, BlockPos pos) {
        if (!player.serverLevel().dimension().equals(Bunkers.KEY) || !near(player, pos)
                || !player.level().getBlockState(pos).is(RaidStormfall.TERMINAL.get())) return;
        if (player.containerMenu != player.inventoryMenu || !player.isAlive() || player.isSpectator()) return;
        Station station=data(player.server).ensure(pos);
        if(station==null){message(player,"terminal.limit");return;}
        if (!Bunkers.ownsTerminal(player,pos) && BunkerPanel.access(player,pos,"terminal",true)) {
            open(player,pos,TerminalsMenu.View.PASS,station.address,"",new byte[0],UiText.component("terminal.title"),null,InterfaceBoot.TICKS);
            return;
        }
        if(!Bunkers.ownsTerminal(player,pos) && !station.locked() && BunkerPanel.protectedByAccess(player,pos,false)) {
            BunkerPanel.hint(player,"module.denied");
            return;
        }
        showTerminal(player, pos, station, !station.locked(), InterfaceBoot.TICKS);
    }

    private Station ensure(BlockPos pos) {
        var existing=stations.get(pos);
        if(existing!=null)return existing;
        String address=newCode(false);
        if(address.isEmpty())return null;
        var station=new Station(address,this);
        stations.put(pos.immutable(),station);
        addresses.put(address,pos.immutable());
        setDirty();
        return station;
    }

    static int[] insertionBays(ServerPlayer player,BlockPos pos) {
        if(!player.isAlive()||player.isSpectator()||!near(player,pos)||!Bunkers.ownsTerminal(player,pos))return new int[0];
        var manager=data(player.server);
        var station=manager.ensure(pos);
        if(station==null)return new int[0];
        manager.updateHeater(player.serverLevel(),pos,station,EnergyCell.clock(player.serverLevel()),manager.moduleLoads.getOrDefault(pos,0));
        int[] bays=new int[CELL_BAYS];
        for(int i=0;i<bays.length;i++)bays[i]=remaining(station.heater.getItem(i));
        return bays;
    }

    static int insertCell(ServerPlayer player,BlockPos pos,int inventorySlot,int bay,int quality) {
        if(inventorySlot<0||inventorySlot>=36||bay<0||bay>=CELL_BAYS||!near(player,pos)||!Bunkers.ownsTerminal(player,pos))return 0;
        var manager=data(player.server);
        var station=manager.stations.get(pos);
        if(station==null||!station.heater.getItem(bay).isEmpty())return 0;
        var original=player.getInventory().getItem(inventorySlot);
        if(!EnergyCell.isCell(original))return 0;
        long now=EnergyCell.clock(player.serverLevel());
        var cell=original.copyWithCount(1);
        EnergyCell.update(cell,now,false);
        int charge=remaining(cell);
        if(charge==0)return 0;
        int usable=Math.max(1,charge*Math.clamp(quality,35,100)/100);
        cell.setDamageValue(EnergyCell.CAPACITY-usable);
        player.getInventory().removeItem(inventorySlot,1);
        player.getInventory().setChanged();
        station.heater.setItem(bay,cell);
        manager.updateHeater(player.serverLevel(),pos,station,now,manager.moduleLoads.getOrDefault(pos,0));
        return usable;
    }

    static int[] cellCharges(ServerLevel level,BlockPos pos) {
        var station=data(level.getServer()).stations.get(pos);
        int[] bays=new int[CELL_BAYS];
        if(station!=null)for(int i=0;i<CELL_BAYS;i++)bays[i]=remaining(station.heater.getItem(i));
        return bays;
    }

    static int cellCount(MinecraftServer server,BlockPos pos) {
        var station=data(server).stations.get(pos);
        if(station==null)return 0;
        int count=0;
        for(int i=0;i<CELL_BAYS;i++)if(remaining(station.heater.getItem(i))>0)count++;
        return count;
    }

    static void openElevator(ServerPlayer player, BlockPos pos) {
        if (!player.serverLevel().dimension().equals(Level.OVERWORLD) || !near(player, pos)
                || !player.level().getBlockState(pos).is(RaidStormfall.ELEVATOR.get())) return;
        if (Raids.hasCall(player) || !Raids.isParticipant(player)) {
            Raids.evacuate(player, pos);
            return;
        }
        var lift = Lifts.settings(player.server, pos);
        if (Lifts.broken(player.server, pos, lift)) {
            message(player, "terminal.broken");
            return;
        }
        if (player.containerMenu != player.inventoryMenu || !player.isAlive() || player.isSpectator()) return;
        open(player, pos, TerminalsMenu.View.ELEVATOR, "", "", new byte[0], Lifts.title(lift), null, InterfaceBoot.TICKS);
    }

    private static void showTerminal(ServerPlayer player, BlockPos pos, Station station, boolean authorized) {
        showTerminal(player, pos, station, authorized, 0);
    }

    private static void showTerminal(ServerPlayer player, BlockPos pos, Station station, boolean authorized, int startupTicks) {
        boolean owner = Bunkers.ownsTerminal(player, pos);
        TerminalsMenu.View view = !authorized ? TerminalsMenu.View.LOCKED
                : owner ? TerminalsMenu.View.OWNER : TerminalsMenu.View.VISITOR;
        open(player, pos, view, owner && authorized ? station.address : "",
                owner && authorized ? station.guest : "", station.passwordHash, UiText.component("terminal.title"), null, startupTicks);
    }

    private static void open(ServerPlayer player, BlockPos pos, TerminalsMenu.View view, String address,
                             String guest, byte[] credential, Component title, SimpleContainer heater) {
        open(player, pos, view, address, guest, credential, title, heater, 0);
    }

    private static void open(ServerPlayer player, BlockPos pos, TerminalsMenu.View view, String address,
                             String guest, byte[] credential, Component title, SimpleContainer heater, int startupTicks) {
        open(player, pos, view, address, guest, credential, title, heater, startupTicks, new CompoundTag());
    }

    private static void open(ServerPlayer player, BlockPos pos, TerminalsMenu.View view, String address,
                             String guest, byte[] credential, Component title, SimpleContainer heater, int startupTicks, CompoundTag zones) {
        var extra=zones.copy();
        if(view==TerminalsMenu.View.OWNER && !BunkerPanel.profile(player).getString("Loadout").isEmpty())
            extra.putString("Loadout",BunkerProfiles.checklist(player,true));
        player.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
                new TerminalsMenu(id, inventory, pos.immutable(), view, address, guest, credential, heater, startupTicks, extra),
                title), buf -> {
            buf.writeBlockPos(pos);
            buf.writeEnum(view);
            buf.writeUtf(address, 10);
            buf.writeUtf(guest, 6);
            buf.writeVarInt(startupTicks);
            buf.writeNbt(extra);
        });
    }

    private static void showShop(ServerPlayer player, BlockPos pos, Station station) {
        open(player, pos, TerminalsMenu.View.SHOP, "", "", station.passwordHash,
                UiText.component("economy.shop"), null);
    }

    private static void showZones(ServerPlayer player, BlockPos pos, Station station, int requestedPage, String status) {
        ListTag all = RaidLocations.get(player.server).zoneOptions(player);
        int perPage = TerminalsMenu.ZONES_PER_PAGE;
        int pages = Math.max(1, (all.size() + perPage - 1) / perPage);
        int page = Math.clamp(requestedPage, 0, pages - 1);
        var rows = new ListTag();
        for (int i = page * perPage; i < Math.min(all.size(), (page + 1) * perPage); i++) rows.add(all.get(i));
        var zones = new CompoundTag();
        zones.putInt("Page", page);
        zones.putInt("Pages", pages);
        zones.put("Rows", rows);
        zones.putString("Status", status);
        open(player, pos, TerminalsMenu.View.ZONES, "", "", station.passwordHash,
                UiText.component("economy.zones"), null, 0, zones);
    }

    static void act(ServerPlayer player, TerminalsMenu menu, TerminalsMenu.Action action, String text) {
        if (menu.loading() || !menu.stillValid(player) || menu.view==TerminalsMenu.View.PASS) return;
        if (menu.view == TerminalsMenu.View.ELEVATOR) {
            if (action != TerminalsMenu.Action.EVACUATE) return;
            String destination = text.strip().toUpperCase(Locale.ROOT);
            if (!destination.isEmpty() && !data(player.server).addresses.containsKey(destination)) {
                menu.feedback.set(1);
                return;
            }
            player.closeContainer();
            Raids.evacuate(player, menu.pos, destination);
            return;
        }
        Terminals data = data(player.server);
        Station station = data.stations.get(menu.pos);
        if (station == null) return;
        if (menu.view == TerminalsMenu.View.LOCKED) {
            if (action != TerminalsMenu.Action.UNLOCK) return;
            long now = player.server.overworld().getGameTime();
            if (now < player.getPersistentData().getLong("raidstormfall_next_unlock")) {
                menu.feedback.set(2);
                return;
            }
            player.getPersistentData().putLong("raidstormfall_next_unlock", now + 20);
            if (station.locked() && !MessageDigest.isEqual(station.passwordHash, hash(station.salt, text))) {
                menu.feedback.set(3);
                return;
            }
            showTerminal(player, menu.pos, station, true);
            return;
        }
        if (menu.credential != station.passwordHash) {
            showTerminal(player, menu.pos, station, !station.locked());
            return;
        }
        if (menu.view == TerminalsMenu.View.ZONES) {
            if (!Bunkers.ownsTerminal(player, menu.pos)) return;
            if (action == TerminalsMenu.Action.RETURN) {
                showShop(player, menu.pos, station);
            } else if (action == TerminalsMenu.Action.ZONE_PAGE) {
                try {
                    showZones(player, menu.pos, station, Integer.parseInt(text), "");
                } catch (NumberFormatException ignored) {
                    return;
                }
            } else if (action == TerminalsMenu.Action.BUY_ZONE) {
                ListTag rows = menu.zones.getList("Rows", Tag.TAG_COMPOUND);
                for (int i = 0; i < rows.size(); i++) {
                    var row = rows.getCompound(i);
                    if (!row.getString("Id").equals(text) || !row.hasUUID("AccessId")) continue;
                    String result = RaidLocations.get(player.server).buyZone(player, text,
                            row.getUUID("AccessId"), row.getInt("UnlockPrice"));
                    showZones(player, menu.pos, station, menu.zones.getInt("Page"),
                            result.isEmpty() ? "economy.zone_purchased" : result);
                    break;
                }
            }
            return;
        }
        if (menu.view == TerminalsMenu.View.SHOP) {
            if(!Bunkers.ownsTerminal(player,menu.pos))return;
            if (action == TerminalsMenu.Action.RETURN) showTerminal(player, menu.pos, station, true);
            if (action == TerminalsMenu.Action.ZONES) showZones(player, menu.pos, station, 0, "");
            if(action==TerminalsMenu.Action.BUY||action==TerminalsMenu.Action.WITHDRAW) {
                try {
                    int number=Integer.parseInt(text);
                    boolean ok=action==TerminalsMenu.Action.BUY?BunkerEconomy.buy(player,number):BunkerEconomy.withdraw(player,number);
                    menu.feedback.set(ok?6:7);
                } catch(NumberFormatException ignored) {
                    menu.feedback.set(7);
                }
            }
            return;
        }
        if (menu.view == TerminalsMenu.View.HEATER) {
            if (action == TerminalsMenu.Action.RETURN) showTerminal(player, menu.pos, station, true);
            return;
        }
        switch (action) {
            case UPGRADES -> {
                if(menu.view==TerminalsMenu.View.OWNER&&Bunkers.ownsTerminal(player,menu.pos))
                    showShop(player, menu.pos, station);
            }
            case DEPLOY -> {
                String missing=BunkerProfiles.checklist(player,false);
                if (!missing.isEmpty()) HudNotices.send(player,UiText.component("module.loadout_missing",missing));
                LocationsMenu.openPicker(player, menu.pos);
            }
            case ORDERS -> Orders.open(player, menu.pos);
            case HEATER -> {
                if (menu.view == TerminalsMenu.View.OWNER && Bunkers.ownsTerminal(player, menu.pos)) {
                    open(player, menu.pos, TerminalsMenu.View.HEATER, "", "", station.passwordHash,
                            UiText.component("heater.title"), station.heater);
                }
            }
            case ROTATE_GUEST, PASSWORD -> {
                if (!Bunkers.ownsTerminal(player, menu.pos)) return;
                if (action == TerminalsMenu.Action.ROTATE_GUEST) {
                    String next = data.newCode(true);
                    if (next.isEmpty()) { menu.feedback.set(4); return; }
                    data.addresses.remove(station.guest);
                    station.guest = next;
                    data.addresses.put(next, menu.pos);
                } else {
                    String password = text.strip();
                    if (password.isEmpty() || password.length() > 32) {
                        menu.feedback.set(5);
                        return;
                    }
                    station.salt = new byte[16];
                    RANDOM.nextBytes(station.salt);
                    station.passwordHash = hash(station.salt, password);
                    message(player, "terminal.password_saved");
                }
                data.setDirty();
                showTerminal(player, menu.pos, station, true);
            }
            default -> { }
        }
    }

    private String newCode(boolean guest) {
        int space = guest ? 10_000 : 1_000_000;
        int start = RANDOM.nextInt(space);
        for (int i = 0; i < space; i++) {
            int n = (start + i) % space;
            String code = guest ? String.format(Locale.ROOT, "G-%04d", n)
                    : String.format(Locale.ROOT, "XS-%03d-%03d", n / 1000, n % 1000);
            if (!addresses.containsKey(code)) return code;
        }
        return "";
    }

    static boolean arrive(ServerPlayer player, String destination) {
        if (destination.isEmpty()) return Bunkers.enter(player);
        BlockPos target = data(player.server).addresses.get(destination);
        ServerLevel level = player.server.getLevel(Bunkers.KEY);
        if (target == null || level == null || !level.getWorldBorder().isWithinBounds(target)) return false;
        level.getChunkAt(target);
        if (!level.getBlockState(target).is(RaidStormfall.TERMINAL.get())) return false;
        for (int radius = 1; radius <= 3; radius++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
                    BlockPos feet = target.offset(x, 0, z);
                    BlockState floor = level.getBlockState(feet.below());
                    if (!level.getWorldBorder().isWithinBounds(feet) || !level.isEmptyBlock(feet)
                            || !level.isEmptyBlock(feet.above()) || !floor.isFaceSturdy(level, feet.below(), Direction.UP)
                            || !floor.getFluidState().isEmpty() || floor.is(Blocks.MAGMA_BLOCK)
                            || floor.is(Blocks.CACTUS) || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)) continue;
                    if (player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
                            Set.of(), player.getYRot(), player.getXRot())) {
                        player.setDeltaMovement(Vec3.ZERO);
                        player.fallDistance = 0;
                        return true;
                    }
                    return false;
                }
            }
        }
        return false;
    }

    static void remove(ServerLevel level, BlockPos pos) {
        if (!level.dimension().equals(Bunkers.KEY)) return;
        Terminals data = data(level.getServer());
        Station old = data.stations.remove(pos);
        data.powered.remove(pos);
        data.moduleLoads.remove(pos);
        if (old != null) {
            data.addresses.remove(old.address);
            data.addresses.remove(old.guest);
            old.heater.clearContent();
            data.setDirty();
        }
    }

    static boolean heaterSession(ServerPlayer player, BlockPos pos, byte[] credential, SimpleContainer heater) {
        Station station = data(player.server).stations.get(pos);
        return station != null && station.passwordHash == credential && station.heater == heater && Bunkers.ownsTerminal(player, pos);
    }

    static boolean heating(MinecraftServer server, BlockPos pos) {
        return data(server).powered.contains(pos);
    }

    static boolean heated(ServerPlayer player) {
        if (!player.serverLevel().dimension().equals(Bunkers.KEY)) return false;
        for (BlockPos pos : data(player.server).powered) {
            if (player.position().distanceToSqr(Vec3.atCenterOf(pos)) <= 15 * 15) return true;
        }
        for (BlockPos pos : data(player.server).poweredModules) {
            if (player.position().distanceToSqr(Vec3.atCenterOf(pos)) <= PowerCables.HEAT_RADIUS * PowerCables.HEAT_RADIUS
                    && player.level().hasChunkAt(pos) && player.level().getBlockState(pos).is(PowerCables.HEATER.get())) return true;
        }
        return false;
    }

    static void tickHeaters(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        if (now % 20 != 0) return;
        ServerLevel level = server.getLevel(Bunkers.KEY);
        if (level == null) return;
        var data = data(server);
        data.poweredModules.clear();
        data.moduleLoads.clear();
        data.engineeringSources.clear();
        data.recyclingSources.clear();
        var systems=BunkerSystems.get(server);
        systems.beginScan(server);
        // One source supplies a module even when several terminals or voltages reach it.
        var positions = data.stations.keySet().stream().sorted(java.util.Comparator.comparingLong(BlockPos::asLong)).toList();
        for (var pos : positions) {
            Station station = data.stations.get(pos);
            Set<BlockPos> modules = new java.util.HashSet<>();
            if (level.hasChunkAt(pos) && level.getBlockState(pos).is(RaidStormfall.TERMINAL.get())) {
                var low=PowerCables.connectedDevices(level,pos,0,false);
                var medium=PowerCables.connectedDevices(level,pos,1,false);
                var high=PowerCables.connectedDevices(level,pos,2,false);
                var connected=new java.util.HashSet<>(low);
                connected.addAll(medium);
                connected.addAll(high);
                systems.attach(level,pos,connected,now);
                for(var module:low) if(pos.equals(systems.source(module)) && systems.available(module)
                        && level.getBlockState(module).is(PowerCables.HEATER.get())) modules.add(module);
                if(charge(level,pos)>0) {
                    for(var bench:high) if(pos.equals(systems.source(bench)) && systems.available(bench)
                            && level.getBlockState(bench).is(PowerCables.ENGINEERING.get()))
                        data.engineeringSources.putIfAbsent(bench,pos);
                    for(var module:medium) if(pos.equals(systems.source(module)) && systems.available(module)
                            && level.getBlockState(module).is(Recycler.BLOCK.get())) data.recyclingSources.putIfAbsent(module,pos);
                }
                data.updateHeater(level,pos,station,now,modules.size());
                systems.updateLamps(level,low,pos);
            } else data.updateHeater(level,pos,station,now,0);
            if (data.powered.contains(pos) && !modules.isEmpty()) {
                data.poweredModules.addAll(modules);
                data.moduleLoads.put(pos, modules.size());
            }
        }
        systems.finishScan(level);
    }

    static Set<BlockPos> ownerModules(ServerPlayer player,int voltage) {
        var level=player.server.getLevel(Bunkers.KEY);
        var terminal=Bunkers.terminalFor(player);
        if(level==null||terminal==null)return Set.of();
        var station=data(player.server).stations.get(terminal);
        if(station==null||total(station)==0)return Set.of();
        var result=PowerCables.connectedDevices(level,terminal,voltage,true);
        var systems=BunkerSystems.get(player.server);
        result.removeIf(pos->!systems.available(pos));
        return result;
    }

    static int recyclerCharge(ServerLevel level, BlockPos module) {
        if (!level.dimension().equals(Bunkers.KEY)) return 0;
        var data = data(level.getServer());
        BlockPos source = data.recyclingSources.get(module);
        if (source == null || !BunkerSystems.get(level.getServer()).available(module)
                || !level.hasChunkAt(source) || !level.getBlockState(source).is(RaidStormfall.TERMINAL.get())) return 0;
        var station = data.stations.get(source);
        if (station == null) return 0;
        return total(station);
    }

    static boolean spendRecycler(ServerLevel level, BlockPos module, int stacks) {
        if (stacks <= 0 || recyclerCharge(level,module) < stacks) return false;
        BlockPos source = data(level.getServer()).recyclingSources.get(module);
        return source != null && PowerCables.connectedDevices(level,source,1,false).contains(module)
                && spend(level,source,stacks);
    }

    static boolean engineeringPower(ServerLevel level,BlockPos module,int cost) {
        if(!level.dimension().equals(Bunkers.KEY))return false;
        var data=data(level.getServer());
        BlockPos source=data.engineeringSources.get(module);
        if(source==null || !BunkerSystems.get(level.getServer()).available(module) || !level.hasChunkAt(source)) return false;
        if(cost>0 && !PowerCables.connectedDevices(level,source,2,false).contains(module))return false;
        return spend(level,source,cost);
    }

    static int charge(ServerLevel level,BlockPos terminal) {
        var station=data(level.getServer()).stations.get(terminal);
        if(station==null) return 0;
        return total(station);
    }

    private static int remaining(ItemStack cell) {
        return EnergyCell.isCell(cell)?Math.max(0,EnergyCell.CAPACITY-cell.getDamageValue()):0;
    }

    private static int total(Station station) {
        int amount=0;
        for(int i=0;i<CELL_BAYS;i++)amount+=remaining(station.heater.getItem(i));
        return amount;
    }

    static boolean spend(ServerLevel level,BlockPos terminal,int amount) {
        var data=data(level.getServer());
        var station=data.stations.get(terminal);
        if(station==null || !level.getBlockState(terminal).is(RaidStormfall.TERMINAL.get()))return false;
        int modules=data.moduleLoads.getOrDefault(terminal,0);
        long now=EnergyCell.clock(level);
        data.updateHeater(level,terminal,station,now,modules);
        int available=total(station);
        if(available==0||amount<0||available<amount)return false;
        while(amount>0){
            int slot=station.active;
            var fuel=station.heater.getItem(slot);
            int use=Math.min(remaining(fuel),amount);
            if(use==remaining(fuel))station.heater.setItem(slot,ItemStack.EMPTY);
            else {fuel.setDamageValue(fuel.getDamageValue()+use);station.heater.setChanged();}
            amount-=use;
            data.updateHeater(level,terminal,station,now,modules);
        }
        return true;
    }

    static void heaterChanged(ServerPlayer player, BlockPos pos) {
        var data = data(player.server);
        Station station = data.stations.get(pos);
        if (station != null) data.updateHeater(player.serverLevel(), pos, station,
                EnergyCell.clock(player.serverLevel()), data.moduleLoads.getOrDefault(pos, 0));
    }

    private void updateHeater(ServerLevel level, BlockPos pos, Station station, long now, int modules) {
        int active=station.active;
        if(active>=0){
            var fuel=station.heater.getItem(active);
            if(EnergyCell.update(fuel,now,true,modules)){
                if(fuel.isEmpty())station.heater.setItem(active,ItemStack.EMPTY);
                else station.heater.setChanged();
            }
            if(remaining(fuel)==0){
                station.heater.setItem(active,ItemStack.EMPTY);
                station.active=-1;
                setDirty();
            }
        }
        if(station.active<0){
            for(int i=0;i<CELL_BAYS;i++){
                var candidate=station.heater.getItem(i);
                if(remaining(candidate)==0)continue;
                station.active=i;
                EnergyCell.activate(candidate,now,modules);
                station.heater.setChanged();
                break;
            }
        }
        boolean on=station.active>=0;
        if (on) powered.add(pos);
        else powered.remove(pos);
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return;
        BlockState state = chunk.getBlockState(pos);
        if (state.is(RaidStormfall.TERMINAL.get())) {
            if (state.getValue(RaidStormfall.HEATING) != on) level.setBlockAndUpdate(pos, state.setValue(RaidStormfall.HEATING, on));
        } else {
            powered.remove(pos);
        }
    }

    static boolean near(ServerPlayer player, BlockPos pos) {
        return player.position().distanceToSqr(Vec3.atCenterOf(pos)) <= 36.0;
    }

    private static byte[] hash(byte[] salt, String password) {
        PBEKeySpec key = new PBEKeySpec(password.toCharArray(), salt, 60000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot derive terminal password", e);
        } finally {
            key.clearPassword();
        }
    }

    private static void message(ServerPlayer player, String text) {
        player.sendSystemMessage(UiText.component(text));
    }

    private static Terminals load(CompoundTag tag, HolderLookup.Provider registries) {
        Terminals data = new Terminals();
        for (Tag item : tag.getList("Stations", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) item;
            BlockPos pos = BlockPos.of(entry.getLong("Pos"));
            Station station = new Station(entry.getString("Address"), data);
            if(entry.contains("Cells",Tag.TAG_LIST)){
                var cells=entry.getList("Cells",Tag.TAG_COMPOUND);
                for(int i=0;i<cells.size();i++){
                    var row=cells.getCompound(i);
                    int slot=row.getInt("Bay");
                    var fuel=ItemStack.parseOptional(registries,row.getCompound("Cell"));
                    if(slot>=0&&slot<CELL_BAYS&&remaining(fuel)>0)station.heater.setItem(slot,fuel);
                }
                int active=entry.getInt("Active");
                if(active>=0&&active<CELL_BAYS&&remaining(station.heater.getItem(active))>0)station.active=active;
            } else {
                var old=ItemStack.parseOptional(registries,entry.getCompound("HeaterCell"));
                if(remaining(old)>0){station.heater.setItem(0,old);station.active=0;}
            }
            station.guest = entry.getString("Guest");
            station.salt = entry.getByteArray("Salt");
            station.passwordHash = entry.getByteArray("Password");
            data.stations.put(pos, station);
            data.addresses.put(station.address, pos);
            if (!station.guest.isEmpty()) data.addresses.put(station.guest, pos);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        stations.forEach((pos, station) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("Pos", pos.asLong());
            entry.putString("Address", station.address);
            entry.putString("Guest", station.guest);
            entry.putByteArray("Salt", station.salt);
            entry.putByteArray("Password", station.passwordHash);
            var cells=new ListTag();
            for(int i=0;i<CELL_BAYS;i++){
                var fuel=station.heater.getItem(i);
                if(remaining(fuel)==0)continue;
                var row=new CompoundTag();
                row.putInt("Bay",i);
                row.put("Cell",fuel.save(registries));
                cells.add(row);
            }
            entry.put("Cells",cells);
            entry.putInt("Active",station.active);
            list.add(entry);
        });
        tag.put("Stations", list);
        return tag;
    }
}
