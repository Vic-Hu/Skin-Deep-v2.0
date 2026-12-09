package com.example.client.mixin;

import com.example.client.BlockBody;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Avisa o corpo de bloquinhos quando uma explosao acontece perto do jogador. */
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
	@Inject(method = "handleExplosion", at = @At("TAIL"))
	private void skindeep$onExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
		BlockBody.onExplosion(Minecraft.getInstance(), packet.center(), packet.radius());
	}
}
