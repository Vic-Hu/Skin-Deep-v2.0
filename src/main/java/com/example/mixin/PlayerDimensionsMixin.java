package com.example.mixin;

import com.example.SkinDeepState;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Jogador transformado no cubo (V): a hitbox vira o proprio cubo (0,9 x 0,9), entao ele colide com os blocos. */
@Mixin(LivingEntity.class)
public abstract class PlayerDimensionsMixin {
	private static final EntityDimensions SKINDEEP_CUBE = EntityDimensions.scalable(0.9f, 0.9f).withEyeHeight(0.7f);

	@Inject(at = @At("HEAD"), method = "getDefaultDimensions(Lnet/minecraft/world/entity/Pose;)Lnet/minecraft/world/entity/EntityDimensions;", cancellable = true)
	private void skindeep$cubeDimensions(Pose pose, CallbackInfoReturnable<EntityDimensions> cir) {
		if ((Object) this instanceof Player player && SkinDeepState.isCube(player.getUUID())) {
			cir.setReturnValue(SKINDEEP_CUBE);
		}
	}
}
