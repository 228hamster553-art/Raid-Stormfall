package dev.raidstormfall;

import com.mojang.serialization.MapCodec;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

final class PowerCables {
    static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(RaidStormfall.ID);
    static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(RaidStormfall.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, RaidStormfall.ID);
    static final Direction[] DIRECTIONS = Direction.values();
    static final String[] IDS = {"low_voltage_wire", "medium_voltage_wire", "high_voltage_wire"};
    static final int TYPE_COUNT = IDS.length;
    static final int HEAT_RADIUS = 15;
    private static final int SEARCH_LIMIT = 4096;
    static final int MAX_HEATERS = SEARCH_LIMIT * 6;
    static final net.neoforged.neoforge.registries.DeferredBlock<WireBlock> WIRE =
            BLOCKS.register("wire", WireBlock::new);
    static final net.neoforged.neoforge.registries.DeferredBlock<Block> HEATER =
            BLOCKS.register("heater", () -> new Block(BlockBehaviour.Properties.of().strength(2).sound(SoundType.METAL)));
    static final net.neoforged.neoforge.registries.DeferredBlock<DeathLocker> LOCKER=BLOCKS.register("locker",DeathLocker::new);
    static final net.neoforged.neoforge.registries.DeferredBlock<EngineeringBench> ENGINEERING=BLOCKS.register("engineering_bench",EngineeringBench::new);
    private static final List<net.neoforged.neoforge.registries.DeferredItem<CableItem>> CABLES = new ArrayList<>();
    static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.BlockItem> HEATER_ITEM =
            ITEMS.registerSimpleBlockItem(HEATER);
    static final net.neoforged.neoforge.registries.DeferredHolder<BlockEntityType<?>, BlockEntityType<Wire>> ENTITY =
            ENTITIES.register("wire", () -> BlockEntityType.Builder.of(Wire::new, WIRE.get()).build(null));
    static {
        ITEMS.register("locker",DeathLocker.LockerItem::new);
        ITEMS.registerSimpleBlockItem(ENGINEERING);
        for (int type = 0; type < TYPE_COUNT; type++) {
            int id = type;
            CABLES.add(ITEMS.register(IDS[type], () -> new CableItem(id)));
        }
    }

    private PowerCables() {}

    static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }

    static Item cableItem(int voltage) { return CABLES.get(voltage).get(); }

    static void creative(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent event) {
        CABLES.forEach(item -> event.accept(item.get()));
        event.accept(HEATER_ITEM.get());
        event.accept(LOCKER.asItem());
        event.accept(ENGINEERING.asItem());
    }

    private static int bit(Direction face, int type) { return 1 << (face.ordinal() * TYPE_COUNT + type); }

    static final class Wire extends BlockEntity {
        private int cables;
        Wire(BlockPos pos, BlockState state) { super(ENTITY.get(), pos, state); }

        boolean has(Direction face, int voltage) { return (cables & bit(face, voltage)) != 0; }
        boolean on(Direction face) { return (cables & (7 << (face.ordinal() * TYPE_COUNT))) != 0; }

        void changed() {
            setChanged();
            if (level != null) {
                var state = getBlockState();
                level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
            }
        }

        @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider access) {
            super.saveAdditional(tag, access);
            tag.putInt("Cables", cables);
        }

        @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider access) {
            super.loadAdditional(tag, access);
            cables = tag.getInt("Cables") & ((1 << (DIRECTIONS.length * TYPE_COUNT)) - 1);
        }

        @Override public CompoundTag getUpdateTag(HolderLookup.Provider access) { return saveWithoutMetadata(access); }

        @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }

        List<ItemStack> drops() {
            var drops = new ArrayList<ItemStack>();
            for (int type = 0; type < TYPE_COUNT; type++) {
                int count = 0;
                for (Direction face : DIRECTIONS) if (has(face, type)) count++;
                if (count > 0) drops.add(new ItemStack(CABLES.get(type).get(), count));
            }
            return drops;
        }
    }

    static final class WireBlock extends Block implements EntityBlock {
        private static final MapCodec<WireBlock> CODEC = com.mojang.serialization.MapCodec.unit(WireBlock::new);
        private static final VoxelShape[] FACES = {
                box(0, 0, 0, 16, 1, 16), box(0, 15, 0, 16, 16, 16),
                box(0, 0, 0, 16, 16, 1), box(0, 0, 15, 16, 16, 16),
                box(0, 0, 0, 1, 16, 16), box(15, 0, 0, 16, 16, 16)
        };

        WireBlock() {
            super(BlockBehaviour.Properties.of().noCollission().noOcclusion().strength(.18F)
                    .sound(SoundType.COPPER).pushReaction(PushReaction.DESTROY));
        }

        @Override protected MapCodec<? extends Block> codec() { return CODEC; }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Wire(pos, state); }
        @Override protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state) {
            return net.minecraft.world.level.block.RenderShape.INVISIBLE;
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
            if (!(level.getBlockEntity(pos) instanceof Wire wire)) return Shapes.empty();
            VoxelShape shape = Shapes.empty();
            for (var face : DIRECTIONS) if (wire.on(face)) shape = Shapes.or(shape, FACES[face.ordinal()]);
            return shape;
        }

        @Override protected boolean canBeReplaced(BlockState state, net.minecraft.world.item.context.BlockPlaceContext ctx) {
            return ctx.getItemInHand().getItem() instanceof net.minecraft.world.item.BlockItem;
        }

        @Override protected void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moved) {
            if(level instanceof ServerLevel server && !next.is(this) && !next.isAir()
                    && level.getBlockEntity(pos) instanceof Wire wire) {
                CoveredWires.get(server).cover(pos,wire.cables);
            }
            super.onRemove(state,level,pos,next,moved);
        }

        @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder loot) {
            return loot.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof Wire wire ? wire.drops() : List.of();
        }

        @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block adjacent,
                                                 BlockPos changed, boolean moving) {
            if (!(level instanceof ServerLevel) || !(level.getBlockEntity(pos) instanceof Wire wire)) return;
            for (Direction face : DIRECTIONS) {
                if (!wire.on(face) || !changed.equals(pos.relative(face)) || !level.hasChunkAt(changed)
                        || anchor(level, pos, face)) continue;
                for (int type = 0; type < TYPE_COUNT; type++) if (wire.has(face, type)) {
                    wire.cables &= ~bit(face, type);
                    popResource(level, pos, new ItemStack(CABLES.get(type).get()));
                }
                if (wire.cables == 0) level.removeBlock(pos, false);
                else wire.changed();
                return;
            }
        }
    }

    private static final class CableItem extends Item {
        final int voltage;
        CableItem(int voltage) {
            super(new Item.Properties());
            this.voltage = voltage;
        }

        @Override public InteractionResult useOn(UseOnContext ctx) {
            Level level = ctx.getLevel();
            BlockPos hit = ctx.getClickedPos();
            BlockPos pos = hit.relative(ctx.getClickedFace());
            Direction side = ctx.getClickedFace().getOpposite();
            if (level.getBlockEntity(hit) instanceof Wire existing) {
                side = closestFace(existing, ctx.getClickLocation().subtract(Vec3.atLowerCornerOf(hit)));
                if (side == null) return InteractionResult.PASS;
                pos = hit;
            }
            if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos) || !anchor(level, pos, side)
                    || ctx.getPlayer() != null && !ctx.getPlayer().mayUseItemAt(pos, side.getOpposite(), ctx.getItemInHand())) {
                return InteractionResult.FAIL;
            }
            BlockState state = level.getBlockState(pos);
            if (state.is(WIRE.get())) {
                if (!(level.getBlockEntity(pos) instanceof Wire wire) || wire.has(side, voltage)) return InteractionResult.FAIL;
            } else if (!state.canBeReplaced() || !state.getFluidState().isEmpty()) return InteractionResult.FAIL;
            if (level.isClientSide) return InteractionResult.SUCCESS;
            if (!state.is(WIRE.get()) && !level.setBlock(pos, WIRE.get().defaultBlockState(), Block.UPDATE_ALL)) {
                return InteractionResult.FAIL;
            }
            if (!(level.getBlockEntity(pos) instanceof Wire wire)) return InteractionResult.FAIL;
            wire.cables |= bit(side, voltage);
            wire.changed();
            level.playSound(null, pos, SoundType.COPPER.getPlaceSound(), SoundSource.BLOCKS, .58F, 1.24F);
            if (ctx.getPlayer() == null || !ctx.getPlayer().getAbilities().instabuild) ctx.getItemInHand().shrink(1);
            return InteractionResult.CONSUME;
        }
    }

    private static Direction closestFace(Wire wire, Vec3 point) {
        Direction nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var face : DIRECTIONS) {
            if (!wire.on(face)) continue;
            double offset = switch (face) {
                case DOWN -> point.y;
                case UP -> 1 - point.y;
                case NORTH -> point.z;
                case SOUTH -> 1 - point.z;
                case WEST -> point.x;
                case EAST -> 1 - point.x;
            };
            if (offset >= distance) continue;
            distance = offset;
            nearest = face;
        }
        return nearest;
    }

    private static boolean anchor(Level level, BlockPos pos, Direction face) {
        BlockPos support = pos.relative(face);
        BlockState state = level.getBlockState(support);
        return socket(state) || state.isFaceSturdy(level, support, face.getOpposite());
    }

    private static boolean socket(BlockState state) {
        return BunkerSystems.module(state) || state.is(RaidStormfall.TERMINAL.get()) || state.is(HEATER.get()) || state.is(LOCKER.get()) || state.is(ENGINEERING.get()) || state.is(Recycler.BLOCK.get());
    }


    private record Node(BlockPos pos, Direction face, int voltage) {}

    private static boolean has(Level level, BlockPos pos, Direction face, int voltage) {
        if (!level.hasChunkAt(pos)) return false;
        int mask = level.getBlockEntity(pos) instanceof Wire wire ? wire.cables
                : level instanceof ServerLevel server && anchor(level,pos,face) ? CoveredWires.get(server).mask(pos) : 0;
        return (mask & bit(face, voltage)) != 0;
    }

    private static void visit(Level level, ArrayDeque<Node> pending, Set<Node> seen, BlockPos pos, Direction face, int voltage) {
        if (seen.size() < SEARCH_LIMIT && has(level,pos,face,voltage)) {
            var node = new Node(pos, face, voltage);
            if (seen.add(node)) pending.addLast(node);
        }
    }

    static boolean arm(Level level, BlockPos pos, Direction face, Direction tangent, int voltage) {
        BlockPos flat = pos.relative(tangent);
        if (!level.hasChunkAt(flat)) return false;
        if (matchesDevice(level.getBlockState(flat), voltage) || level.getBlockState(flat).is(RaidStormfall.TERMINAL.get())) return true;
        return has(level,pos,tangent,voltage) || has(level,flat,face,voltage)
                || canWrap(level,flat,face)
                        && has(level,flat.relative(face),tangent.getOpposite(),voltage);
    }

    static Set<BlockPos> connectedDevices(ServerLevel level, BlockPos terminal, int voltage, boolean loadChunks) {
        var seen = new HashSet<Node>();
        var pending = new ArrayDeque<Node>();
        var devices = new HashSet<BlockPos>();
        var attempted = new HashSet<Long>();
        if (loadChunks) load(level,terminal,attempted);
        for (var face : DIRECTIONS) visit(level,pending,seen,terminal,face,voltage);
        for (var step : DIRECTIONS) {
            var first = terminal.relative(step);
            if (loadChunks) load(level,first,attempted);
            for (var face : DIRECTIONS) if (face != step) visit(level,pending,seen,first,face,voltage);
        }
        while (!pending.isEmpty()) {
            Node n = pending.removeFirst();
            deviceAt(level,n.pos,devices,voltage);
            deviceAt(level,n.pos.relative(n.face),devices,voltage);
            for (var step : DIRECTIONS) {
                if (step.getAxis() == n.face.getAxis()) continue;
                visit(level, pending, seen, n.pos, step, voltage);
                var flat = n.pos.relative(step);
                if (loadChunks) load(level,flat,attempted);
                if (!level.hasChunkAt(flat)) continue;
                deviceAt(level,flat,devices,voltage);
                visit(level, pending, seen, flat, n.face, voltage);
                if (canWrap(level,flat,n.face)) {
                    visit(level, pending, seen, flat.relative(n.face), step.getOpposite(), voltage);
                }
            }
        }
        return devices;
    }

    private static boolean canWrap(Level level,BlockPos pos,Direction face) {
        return !level.getBlockState(pos).isFaceSturdy(level,pos,face)
                || level instanceof ServerLevel server && CoveredWires.get(server).mask(pos)!=0;
    }

    private static void load(ServerLevel level,BlockPos pos,Set<Long> attempted) {
        if (attempted.size() >= 24 || level.hasChunkAt(pos)) return;
        long key=net.minecraft.world.level.ChunkPos.asLong(pos);
        if (attempted.add(key)) level.getChunkAt(pos);
    }

    private static void deviceAt(ServerLevel level, BlockPos pos, Set<BlockPos> devices,int voltage) {
        if(!level.hasChunkAt(pos))return;
        var state=level.getBlockState(pos);
        if(matchesDevice(state,voltage))devices.add(state.is(Recycler.BLOCK.get())?Recycler.main(state,pos):pos);
    }

    private static boolean matchesDevice(BlockState state,int voltage) {
        return switch (voltage) {
            case 0 -> state.is(HEATER.get()) || BunkerSystems.module(state,0);
            case 1 -> state.is(LOCKER.get()) || state.is(Recycler.BLOCK.get()) || BunkerSystems.module(state,1);
            case 2 -> state.is(ENGINEERING.get()) || BunkerSystems.module(state,2);
            default -> false;
        };
    }

    static void restore(ServerLevel level,BlockPos pos,int mask) {
        int valid=0;
        for(var face:DIRECTIONS) {
            for(int type=0;type<TYPE_COUNT;type++) {
                int bit=bit(face,type);
                if((mask&bit)==0) continue;
                if(anchor(level,pos,face)) valid|=bit;
                else Block.popResource(level,pos,new ItemStack(CABLES.get(type).get()));
            }
        }
        if(valid!=0 && level.setBlock(pos,WIRE.get().defaultBlockState(),Block.UPDATE_CLIENTS)
                && level.getBlockEntity(pos) instanceof Wire wire) {
            wire.cables=valid;
            wire.changed();
            level.updateNeighborsAt(pos,WIRE.get());
        }
    }

}
