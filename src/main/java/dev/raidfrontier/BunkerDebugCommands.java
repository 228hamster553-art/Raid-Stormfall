package dev.raidfrontier;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

final class BunkerDebugCommands {
    private enum Action { STATUS, CHECK, BREAK, DRAIN, RESET, REPAIR }

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root=Commands.literal("module").requires(source->source.hasPermission(2))
                .executes(context->success(context.getSource(),UiText.component("module.debug.help")));
        for(var action:new Action[]{Action.STATUS,Action.CHECK,Action.BREAK,Action.DRAIN,Action.RESET})
            root.then(targeted(name(action),action,null));
        var repair=Commands.literal("repair");
        var practice=Commands.literal("practice");
        for(var game:BunkerRepair.Game.values()) {
            repair.then(targeted(name(game),Action.REPAIR,game));
            practice.then(Commands.literal(name(game)).executes(context->practice(context.getSource(),game)));
        }
        return root.then(repair).then(practice);
    }

    private static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }

    private static LiteralArgumentBuilder<CommandSourceStack> targeted(String name,Action action,BunkerRepair.Game game) {
        return Commands.literal(name)
                .executes(context->execute(context,lookedAt(context.getSource().getPlayerOrException()),action,game))
                .then(Commands.argument("pos",BlockPosArgument.blockPos())
                        .executes(context->execute(context,BlockPosArgument.getLoadedBlockPos(context,"pos"),action,game)));
    }

    private static BlockPos lookedAt(ServerPlayer player) {
        var hit=player.pick(6,1,false);
        return hit instanceof BlockHitResult block && hit.getType()==HitResult.Type.BLOCK?block.getBlockPos():null;
    }

    private static int practice(CommandSourceStack source,BunkerRepair.Game game) throws CommandSyntaxException {
        var player=source.getPlayerOrException();
        if(!player.isAlive() || player.isSpectator()) return failure(source,"module.debug.player");
        player.closeContainer();
        BunkerRepair.debug(player,null,null,game);
        return 1;
    }

    private static int execute(CommandContext<CommandSourceStack> context,BlockPos pos,Action action,
                               BunkerRepair.Game game) throws CommandSyntaxException {
        var source=context.getSource();
        var player=source.getPlayerOrException();
        var level=player.serverLevel();
        if(!level.dimension().equals(Bunkers.KEY)) return failure(source,"module.debug.dimension");
        if(pos==null || !level.hasChunkAt(pos)) return failure(source,"module.debug.target");
        var state=level.getBlockState(pos);
        if(state.is(Recycler.BLOCK.get())) pos=Recycler.main(state,pos);
        var data=BunkerSystems.get(player.server);
        var terminal=data.source(pos);
        if(terminal==null || !level.hasChunkAt(terminal) || !level.getBlockState(terminal).is(RaidFrontier.TERMINAL.get()))
            return failure(source,"module.debug.target");
        var row=data.device(pos);
        var block=level.getBlockState(pos).getBlock();
        if(!BuiltInRegistries.BLOCK.getKey(block).toString().equals(row.getString("Type")))
            return failure(source,"module.debug.target");
        var title=block.getName();
        long now=BunkerPanel.now(player);
        return switch(action) {
            case STATUS -> {
                boolean broken=row.getBoolean("Broken");
                var condition=UiText.component(broken?"module.debug.broken":row.getBoolean("Off")||row.getBoolean("Shed")
                        ?"module.debug.off":"module.debug.working");
                long seconds=Math.ceilDiv(Math.max(0,row.getLong(broken?"Drain":"Check")-now),20);
                yield success(source,UiText.component("module.debug.status",title,BunkerSystems.label(pos),condition,
                        Math.clamp(row.getInt("Chance"),10,100),row.getInt("Quality"),seconds,Terminals.charge(level,terminal)));
            }
            case CHECK -> {
                if(row.getBoolean("Broken")) yield failure(source,"module.debug.already_broken");
                int chance=Math.clamp(row.getInt("Chance"),10,100);
                if(data.checkFailure(level,terminal,pos,now))
                    yield success(source,UiText.component("module.debug.checked_broken",title,chance));
                yield success(source,UiText.component("module.debug.checked_working",title,chance,row.getInt("Chance")));
            }
            case BREAK -> data.fail(terminal,pos,now)
                    ?success(source,UiText.component("module.debug.broke",title))
                    :failure(source,"module.debug.already_broken");
            case DRAIN -> {
                if(!row.getBoolean("Broken")) yield failure(source,"module.debug.need_broken");
                int consumed=data.drainBroken(level,terminal,pos,now,1);
                yield success(source,UiText.component("module.debug.drained",consumed,Terminals.charge(level,terminal)));
            }
            case RESET -> data.repaired(pos,0,now)?success(source,UiText.component("module.debug.restored",title))
                    :failure(source,"module.debug.need_broken");
            case REPAIR -> {
                if(!row.getBoolean("Broken")) yield failure(source,"module.debug.need_broken");
                if(!player.isAlive() || player.isSpectator()) yield failure(source,"module.debug.player");
                if(!Terminals.near(player,pos)) yield failure(source,"module.debug.near");
                player.closeContainer();
                BunkerRepair.debug(player,pos,terminal,game);
                yield 1;
            }
        };
    }

    private static int success(CommandSourceStack source,Component message) {
        source.sendSuccess(()->message,false);
        return 1;
    }

    private static int failure(CommandSourceStack source,String key) {
        source.sendFailure(UiText.component(key));
        return 0;
    }

    private BunkerDebugCommands() {}
}
