package dev.raidfrontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.Arrays;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class MedicalCommands {
    static void network(RegisterPayloadHandlersEvent event){
        var reg=event.registrar("1");
        reg.playToClient(Knockout.View.TYPE,Knockout.View.CODEC,(p,ctx)->ctx.enqueueWork(()->MedicalClient.down(p)));
        reg.playToServer(Knockout.Hold.TYPE,Knockout.Hold.CODEC,(p,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer player)Knockout.request(player,p.target());
        }));
        reg.playToClient(ToxinIllness.View.TYPE,ToxinIllness.View.CODEC,(p,ctx)->ctx.enqueueWork(()->MedicalClient.ill(p)));
        reg.playToClient(VeinGuide.Reading.TYPE,VeinGuide.Reading.CODEC,(p,ctx)->ctx.enqueueWork(()->MedicalClient.guide(p)));
        reg.playToClient(Laboratory.View.TYPE,Laboratory.View.CODEC,(p,ctx)->ctx.enqueueWork(()->LaboratoryScreen.receive(p.data())));
        reg.playToServer(Laboratory.Action.TYPE,Laboratory.Action.CODEC,(p,ctx)->ctx.enqueueWork(()->{
            if(ctx.player() instanceof ServerPlayer player)Laboratory.handle(player,p);
        }));
    }

    static void register(RegisterCommandsEvent event){
        var root=Commands.literal("raidmedical").requires(source->source.hasPermission(2))
                .executes(c->{c.getSource().sendSuccess(()->UiText.component("medical.help"),false);return 1;});
        root.then(Commands.literal("down").then(Commands.argument("player",EntityArgument.player()).executes(c->{
            ServerPlayer target=EntityArgument.getPlayer(c,"player");
            if(!Knockout.force(target)){c.getSource().sendFailure(UiText.component("medical.invalid_player"));return 0;}
            c.getSource().sendSuccess(()->UiText.component("medical.down_ok",target.getDisplayName()),false);return 1;
        })));
        root.then(Commands.literal("revive").then(Commands.argument("player",EntityArgument.player()).executes(c->{
            ServerPlayer target=EntityArgument.getPlayer(c,"player");
            if(!Knockout.recover(target)){c.getSource().sendFailure(UiText.component("medical.invalid_player"));return 0;}
            c.getSource().sendSuccess(()->UiText.component("medical.up_ok",target.getDisplayName()),false);return 1;
        })));
        root.then(Commands.literal("diagnose").then(Commands.argument("player",EntityArgument.player()).executes(c->{
            ServerPlayer target=EntityArgument.getPlayer(c,"player");
            c.getSource().sendSuccess(()->UiText.component("medical.diagnose",target.getDisplayName(),ToxinIllness.summary(target)),false);
            return 1;
        })));
        root.then(Commands.literal("symptom").then(Commands.argument("player",EntityArgument.player()).then(
                Commands.argument("effect",StringArgumentType.word()).suggests((c,b)->SharedSuggestionProvider.suggest(
                        Arrays.stream(ToxinIllness.Effect.values()).map(ToxinIllness.Effect::key),b)).executes(c->{
                    String key=StringArgumentType.getString(c,"effect");
                    var effect=Arrays.stream(ToxinIllness.Effect.values()).filter(e->e.key().equals(key)).findFirst().orElse(null);
                    if(effect==null){c.getSource().sendFailure(UiText.component("medical.invalid_effect"));return 0;}
                    ServerPlayer target=EntityArgument.getPlayer(c,"player");
                    ToxinIllness.force(target,effect);
                    c.getSource().sendSuccess(()->UiText.component("medical.effect_ok",target.getDisplayName(),UiText.component("illness."+key)),false);
                    return 1;
                }))));
        root.then(Commands.literal("lab").then(Commands.argument("recipe",StringArgumentType.word()).suggests((c,b)->
                SharedSuggestionProvider.suggest(Arrays.stream(Laboratory.Recipe.values()).map(Laboratory.Recipe::id),b))
                .then(Commands.argument("stage",IntegerArgumentType.integer(1,3)).executes(c->{
                    var id=StringArgumentType.getString(c,"recipe");
                    var recipe=Arrays.stream(Laboratory.Recipe.values()).filter(r->r.id().equals(id)).findFirst().orElse(null);
                    int stage=IntegerArgumentType.getInteger(c,"stage")-1;
                    if(recipe==null||stage>=recipe.sequence.length){
                        c.getSource().sendFailure(UiText.component("medical.invalid_recipe"));return 0;
                    }
                    Laboratory.practice(c.getSource().getPlayerOrException(),recipe,stage);
                    return 1;
                }))));
        event.getDispatcher().register(root);
    }
    private MedicalCommands(){}
}
