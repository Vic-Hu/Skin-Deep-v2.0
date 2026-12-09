package com.example.mixin;

import com.example.SkinDeepState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Jogador transformado em bloquinhos: a flecha atravessa, sem acertar nem dar dano. */
@Mixin(AbstractArrow.class)
public abstract class AbstractArrowMixin {
	@Inject(at = @At("HEAD"), method = "canHitEntity(Lnet/minecraft/world/entity/Entity;)Z", cancellable = true)
	private void skindeep$passThrough(Entity entity, CallbackInfoReturnable<Boolean> cir) {
		if (entity instanceof Player player && SkinDeepState.isTransformed(player.getUUID())) {
			cir.setReturnValue(false);
		}
	}
}
