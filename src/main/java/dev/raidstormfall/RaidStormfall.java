package dev.raidstormfall;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(RaidStormfall.ID)
public final class RaidStormfall {
    public static final String ID = "raidstormfall";
    static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    static final net.minecraft.world.level.block.state.properties.BooleanProperty HEATING =
            net.minecraft.world.level.block.state.properties.BooleanProperty.create("heating");
    public static final DeferredBlock<Block> TERMINAL = station("terminal", true);
    public static final DeferredBlock<Block> ELEVATOR = station("elevator", false);
    public static final net.neoforged.neoforge.registries.DeferredItem<Toxins.Inhibitor> INHIBITOR =
            ITEMS.register("inhibitor", () -> new Toxins.Inhibitor(new net.minecraft.world.item.Item.Properties().stacksTo(16)));
    static final net.neoforged.neoforge.registries.DeferredItem<EnergyCase> ENERGY_CASE = ITEMS.register("energy_case", EnergyCase::new);
    static final net.neoforged.neoforge.registries.DeferredItem<EnergyCell> ENERGY_CELL = ITEMS.register("energy_cell", EnergyCell::new);
    private static final java.util.Map<String, net.neoforged.neoforge.registries.DeferredItem<FlashDrive>> FLASH_DRIVES =
            FlashDrive.register(ITEMS);
    public static final java.util.List<DeferredBlock<Block>> CRATES = java.util.stream.IntStream.rangeClosed(1, RaiderCrates.SKINS)
            .mapToObj(RaidStormfall::crate).toList();
    private static final String INITIALIZED = "raidstormfall_bunker_arrival";

    public RaidStormfall(IEventBus bus, ModContainer container) {
        BLOCKS.register(bus);
        ZoneWands.registerItems(ITEMS);
        Laboratory.register(ITEMS);
        ToxinIllness.register(bus);
        ITEMS.register(bus);
        PowerCables.register(bus);
        BunkerSystems.register(bus);
        BunkerEconomy.register(bus);
        Vant.register(bus);
        FloppySurface.register(bus);
        bus.addListener(FloppyItem::network);
        EnergyStorage.register(bus);
        CableClamp.register(bus);
        AuxiliaryDisplay.register(bus);
        CalibrationConsole.register(bus);
        PhysicalRecycler.register(bus);
        Veot.register(bus);
        StormfallCreative.register(bus);
        DeathLocker.register(bus);
        bus.addListener(CraftQueue::network);
        bus.addListener(AdminPanel::network);
        bus.addListener(PlayerCensor::network);
        Corpse.register(bus);
        EnergyCaseMenu.register(bus);
        BunkerHeat.register(bus);
        MissileIllumination.register(bus);
        RaiderCrates.register(bus);
        EquipmentMenu.register(bus);
        LocationsMenu.register(bus);
        PdaSlotsMenu.register(bus);
        bus.addListener(Pda::register);
        bus.addListener(FieldTerminal::network);
        bus.addListener(LocalChat::network);
        bus.addListener(RaidSignals::network);
        bus.addListener(Satellites::network);
        bus.addListener(RaidWorldEvents::network);
        bus.addListener(HudNotices::network);
        bus.addListener(AssistantArchive::network);
        bus.addListener(GuideEditorMenu::network);
        bus.addListener(PdaField::network);
        bus.addListener(OperationsMenu::network);
        bus.addListener(ZoneWands::network);
        bus.addListener(OreScanner::network);
        bus.addListener(MedicalCommands::network);
        NeoForge.EVENT_BUS.addListener(ZoneWands::leftClick);
        bus.addListener(PdaInterference::network);
        Terminals.register(bus);
        Orders.register(bus);
        container.registerConfig(ModConfig.Type.SERVER, RaidSettings.SPEC);
        bus.addListener(RaidStormfall::addCreativeItems);
        NeoForge.EVENT_BUS.addListener(RaidStormfall::onLogin);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.NameFormat event) -> {
            if (event.getEntity() instanceof ServerPlayer player ) {
                var name = FieldTerminal.name(player);
                if (name != null) event.setDisplayname(name);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.TabListNameFormat event) -> {
            if (event.getEntity() instanceof ServerPlayer player ) {
                var name = FieldTerminal.name(player);
                if (name != null) event.setDisplayName(name);
            }
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) -> FieldTerminal.requireIdentity(event));
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem event) -> FieldTerminal.requireIdentity(event));
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.LeftClickBlock event) -> FieldTerminal.requireIdentity(event));
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract event) -> FieldTerminal.requireIdentity(event));
        NeoForge.EVENT_BUS.addListener(FieldTerminal::usePort);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST,FieldTerminal::usePlayerPort);
        NeoForge.EVENT_BUS.addListener(MissileIllumination::tracking);
        NeoForge.EVENT_BUS.addListener(PlayerCensor::tracking);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, MissileIllumination::cured);
        NeoForge.EVENT_BUS.addListener(RaidStormfall::onRespawn);
        NeoForge.EVENT_BUS.addListener(RaidStormfall::onDimensionChange);
        NeoForge.EVENT_BUS.addListener(RaidStormfall::onLogout);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, RaidStormfall::onDeath);
        NeoForge.EVENT_BUS.addListener(RaidCombat::hit);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,Knockout::damage);
        NeoForge.EVENT_BUS.addListener(ToxinIllness::damage);
        NeoForge.EVENT_BUS.addListener(Knockout::attack);
        NeoForge.EVENT_BUS.addListener(Knockout::blockUse);
        NeoForge.EVENT_BUS.addListener(Knockout::itemUse);
        NeoForge.EVENT_BUS.addListener(Knockout::mining);
        NeoForge.EVENT_BUS.addListener(Knockout::entityUse);
        NeoForge.EVENT_BUS.addListener(ToxinIllness::blockUse);
        NeoForge.EVENT_BUS.addListener(ToxinIllness::itemUse);
        NeoForge.EVENT_BUS.addListener(LegacyAccess::interact);
        NeoForge.EVENT_BUS.addListener(Vant::quickEject);
        NeoForge.EVENT_BUS.addListener(LegacyAccess::place);
        NeoForge.EVENT_BUS.addListener(RaidStormfall::onServerTick);
        NeoForge.EVENT_BUS.addListener(DebugCommands::initializeCoordinates);
        NeoForge.EVENT_BUS.addListener(RaidStormfall::registerCommands);
        NeoForge.EVENT_BUS.addListener(Bunkers::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, LocalChat::chat);
        NeoForge.EVENT_BUS.addListener(LocalChat::command);
        NeoForge.EVENT_BUS.addListener(WorldSnapshots::beforeStart);
        NeoForge.EVENT_BUS.addListener(WorldSnapshots::beforeStop);
    }

    private static void registerCommands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        var before = AdminPanel.rootNames(event.getDispatcher());
        DebugCommands.register(event);
        MedicalCommands.register(event);
        event.getDispatcher().register(BunkerFloodedCavern.locator());
        BunkerOreVeins.commands(event);
        Vant.commands(event);
        FieldTerminal.commands(event);
        Veot.commands(event);
        LocationsMenu.commands(event);
        PdaMap.commands(event);
        Barriers.commands(event);
        ToxinZones.commands(event);
        Raids.commands(event);
        CraftQueue.commands(event);
        RaidSignals.commands(event);
        Satellites.commands(event);
        RaidWorldEvents.commands(event);
        OperationsMenu.commands(event);
        ZoneWands.commands(event);
        Notices.register(event);
        LocalChat.commands(event);
        WorldSnapshots.register(event);
        PlayerCensor.commands(event);
        AdminPanel.rememberCommands(event.getDispatcher(), before);
    }

    private static DeferredBlock<Block> station(String name, boolean terminal) {
        DeferredBlock<Block> block = BLOCKS.register(name, () -> terminal ? new TerminalBlock() : new StationBlock(false));
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    private static DeferredBlock<Block> crate(int variant) {
        String name = String.format(java.util.Locale.ROOT, "raider_crate_%02d", variant);
        DeferredBlock<Block> block = BLOCKS.register(name, CrateBlock::new);
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    private static void addCreativeItems(BuildCreativeModeTabContentsEvent event) {
        if(event.getTabKey().location().equals(ResourceLocation.withDefaultNamespace("functional_blocks"))){
            event.accept(Vant.COMPUTER.get());
            event.accept(Veot.BLOCK.get());
        }
    }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Vant.login(player);
            Bunkers.refreshTerminal(player);
            if (!player.getPersistentData().getBoolean(INITIALIZED) && Bunkers.enter(player)) {
                player.getPersistentData().putBoolean(INITIALIZED, true);
                if (Notices.enabled(player)) player.sendSystemMessage(Component.translatable("raidstormfall.bunker.welcome"));
            }
            WorldSnapshots.onLogin(player);
            PdaInterference.sync(player);
            PdaTeams.get(player.server).login(player);
            PlayerCensor.syncSelf(player);
            Satellites.sync(player);
            RaidWorldEvents.sync(player);
            BunkerProfiles.sync(player);
            CraftQueue.login(player);
            DeathLocker.sync(player);
            Raids.login(player);
            EnergyCase.removeFromBunkerInventory(player);
            BunkerHeat.updateEffect(player);
            Toxins.sync(player);
            FieldTerminal.login(player);
        }
    }

    private static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer respawned) {
            PdaInterference.sync(respawned);
            DeathLocker.sync(respawned);
        }
        if (!event.isEndConquered() && event.getEntity() instanceof ServerPlayer player && Bunkers.enter(player)) {
            player.getPersistentData().putBoolean(INITIALIZED, true);
        }
    }

    private static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RaidOperations.resetWarning(player);
            PdaInterference.sync(player);
            RaidSignals.finishPursuit(player);
            if (event.getTo().equals(Bunkers.KEY)) {
                Raids.enteredBunker(player);
                EnergyCase.removeFromBunkerInventory(player);
            }
            BunkerHeat.updateEffect(player);
            Toxins.sync(player);
        }
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer leaving) {Vant.logout(leaving);Veot.logout(leaving);FieldTerminal.logout(leaving);}
        if (event.getEntity() instanceof ServerPlayer player) {
            RaidOperations.forgetConnection(player);
            RaidSignals.finishPursuit(player);
            RaidCombat.logout(player);
            Raids.logout(player);
            PdaMusic.get(player.server).stop(player);
            PdaRadio.get(player.server).logout(player);
            PdaField.forget(player);
            PdaProfile.get(player).logout(player);
            EnergyInsertion.logout(player);
        }
    }

    private static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof ServerPlayer player)) return;
        Knockout.clear(player);
        PdaMusic.get(player.server).stop(player);
        PdaInterference.reset(player);
        PdaField.forget(player);
        RaidOperations.resetWarning(player);
        CraftQueue.cancel(player);
        DeathLocker.capture(player);
        if (Raids.isParticipant(player)) {
            Corpse.capture(player, Raids.corpseRaidId(player));
            Raids.death(player);
        } else if (PdaProfile.hasModules(player)) {
            Corpse.captureModules(player);
        }
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        Raids.holdClock(event.getServer());
        PlayerCensor.tick(event.getServer());
        Vant.tick(event.getServer());
        FieldTerminal.tick(event.getServer());
        VantAudio.tick(event.getServer());
        Knockout.tick(event.getServer());
        CraftQueue.tick(event.getServer());
        EnergyCase.tick(event.getServer());
        Toxins.tick(event.getServer());
        ToxinIllness.tick(event.getServer());
        PdaMusic.tick(event.getServer());
        LocalChat.tick(event.getServer());
        RaidSignals.tick(event.getServer());
        RaidOperations.tick(event.getServer());
        ZoneWands.tick(event.getServer());
        Barriers.tick(event.getServer());
        Raids.tick(event.getServer());
        WorldSnapshots.tick(event.getServer());
        PdaMap.tick(event.getServer());
    }

    private static final class CrateBlock extends Block {
        CrateBlock() {
            super(BlockBehaviour.Properties.of().strength(-1.0F, 3600000.0F).sound(SoundType.METAL));
            registerDefaultState(stateDefinition.any().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,
                    net.minecraft.core.Direction.NORTH).setValue(MachineFinishes.SKIN,0));
        }

        @Override protected void createBlockStateDefinition(
                net.minecraft.world.level.block.state.StateDefinition.Builder<Block,BlockState> builder){
            builder.add(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,MachineFinishes.SKIN);
        }

        @Override public BlockState getStateForPlacement(net.minecraft.world.item.context.BlockPlaceContext context){
            return defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,
                    context.getHorizontalDirection().getOpposite());
        }

        @Override protected net.minecraft.world.ItemInteractionResult useItemOn(net.minecraft.world.item.ItemStack stack,
                BlockState state,Level level,BlockPos pos,net.minecraft.world.entity.player.Player player,
                net.minecraft.world.InteractionHand hand,BlockHitResult hit){
            if(stack.getItem() instanceof net.minecraft.world.item.DyeItem dye){
                if(player instanceof net.minecraft.server.level.ServerPlayer server)
                    MachineFinishes.dye(server,pos,state,stack,MachineFinishes.Palette.CRATE.index(dye.getDyeColor()));
                return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        }



        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer serverPlayer) RaiderCrates.use(serverPlayer, pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
            if (!state.is(replacement.getBlock()) && level instanceof ServerLevel serverLevel
                    && level.dimension().equals(Level.OVERWORLD)) RaiderCrates.remove(serverLevel.getServer(), pos);
            super.onRemove(state, level, pos, replacement, moving);
        }
    }

    private static final class TerminalBlock extends StationBlock {
        private TerminalBlock() {
            super(true);
            registerDefaultState(stateDefinition.any().setValue(HEATING, false));
        }

        @Override protected net.minecraft.world.ItemInteractionResult useItemOn(net.minecraft.world.item.ItemStack stack,
                BlockState state,Level level,BlockPos pos,Player user,net.minecraft.world.InteractionHand hand,BlockHitResult hit) {
            if(EnergyCell.isCell(stack)){
                if(user instanceof ServerPlayer player)EnergyInsertion.open(player,pos);
                return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if(!BunkerEconomy.isMoney(stack))return super.useItemOn(stack,state,level,pos,user,hand,hit);
            if(user instanceof ServerPlayer player) {
                if(!Bunkers.ownsTerminal(player,pos)) HudNotices.send(player,UiText.component("economy.owner"));
                else {
                    int value=BunkerEconomy.value(stack);
                    boolean cd=BunkerEconomy.isDisk(stack);
                    if(BunkerEconomy.deposit(player,stack))HudNotices.send(player,UiText.component(
                            cd?"economy.drive_deposited":"economy.deposited",value));
                    else HudNotices.send(player,UiText.component("economy.limit"));
                }
            }
            return net.minecraft.world.ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override protected void createBlockStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(HEATING);
        }
    }

    private static class StationBlock extends Block {
        private final boolean terminal;

        private StationBlock(boolean terminal) {
            super(BlockBehaviour.Properties.of().strength(-1.0F, 3600000.0F).sound(SoundType.METAL)
                    .lightLevel(state -> state.hasProperty(HEATING) && state.getValue(HEATING) ? 8 : 0));
            this.terminal = terminal;
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moving) {
            if (!state.is(replacement.getBlock()) && level instanceof ServerLevel serverLevel) {
                if (terminal) Terminals.remove(serverLevel, pos);
                else if (level.dimension().equals(Level.OVERWORLD)) Lifts.remove(serverLevel.getServer(), pos);
            }
            super.onRemove(state, level, pos, replacement, moving);
        }

        @Override
        protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
            super.onPlace(state, level, pos, previous, moving);
            if (!terminal && !previous.is(this) && level instanceof ServerLevel serverLevel
                    && level.dimension().equals(Level.OVERWORLD)) Lifts.track(serverLevel.getServer(), pos);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer serverPlayer) {
                if (terminal && level.dimension().equals(Bunkers.KEY)) {
                    Terminals.openTerminal(serverPlayer, pos);
                } else if (!terminal && level.dimension().equals(Level.OVERWORLD)) {
                    Terminals.openElevator(serverPlayer, pos);
                } else {
                    HudNotices.send(serverPlayer, Component.translatable(
                            terminal ? "raidstormfall.terminal.dimension" : "raidstormfall.elevator.dimension"));
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
