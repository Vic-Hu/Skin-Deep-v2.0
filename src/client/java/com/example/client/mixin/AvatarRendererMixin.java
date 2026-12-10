package com.example.client.mixin;

import com.example.client.BlockBody;
import com.example.client.Symbiote;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Troca a mao da primeira pessoa pelos bloquinhos do Skin Deep. */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {
	@Inject(at = @At("HEAD"), method = "renderRightHand", cancellable = true)
	private void skindeep$rightHand(PoseStack poseStack, SubmitNodeCollector collector, int light,
			Identifier texture, boolean sleeve, CallbackInfo ci) {
		if (Symbiote.handHidden()) {
			ci.cancel();
			return;
		}
		if (BlockBody.handActive()) {
			BlockBody.submitHand(poseStack, collector, light, texture, false);
			ci.cancel();
		}
	}

	@Inject(at = @At("HEAD"), method = "renderLeftHand", cancellable = true)
	private void skindeep$leftHand(PoseStack poseStack, SubmitNodeCollector collector, int light,
			Identifier texture, boolean sleeve, CallbackInfo ci) {
		if (Symbiote.handHidden()) {
			ci.cancel();
			return;
		}
		if (BlockBody.handActive()) {
			BlockBody.submitHand(poseStack, collector, light, texture, true);
			ci.cancel();
		}
	}
}
