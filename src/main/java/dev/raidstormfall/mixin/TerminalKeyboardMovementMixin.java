package dev.raidstormfall.mixin;

import dev.raidstormfall.TerminalKeyboard;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class TerminalKeyboardMovementMixin {
    @Shadow public ServerPlayer player;

    @Inject(method="handleMovePlayer",at=@At(value="INVOKE",shift=At.Shift.AFTER,
            target="Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"),
            cancellable=true)
    private void raidstormfall$keepKeyboardPath(ServerboundMovePlayerPacket packet,CallbackInfo callback){
        if(TerminalKeyboard.controlsMovement(player))callback.cancel();
    }
}
