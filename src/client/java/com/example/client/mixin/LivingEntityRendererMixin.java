package com.example.client.mixin;

import com.example.client.BlockBody;
import com.example.client.Symbiote;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ARGB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skin Deep no corpo do jogador local: o modelo normal vai sumindo (fade) enquanto os bloquinhos montam.
 * As camadas (armadura, item na mao...) continuam sendo desenhadas pelo jogo.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {
	private static final String SUBMIT =
		"submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V";

	@Inject(at = @At("HEAD"), method = SUBMIT, cancellable = true)
	private void skindeep$capturePose(LivingEntityRenderState state, PoseStack poseStack,
			SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
		if (state instanceof AvatarRenderState av && Symbiote.hidesAll(av.id)) {
			ci.cancel(); // virou gosma: o modelo (e as camadas) nao sao desenhados
			return;
		}
		BlockBody.captureEntityPose(poseStack);
	}

	@Redirect(
		method = SUBMIT,
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"))
	@SuppressWarnings({"rawtypes", "unchecked"})
	private void skindeep$submitModel(SubmitNodeCollector collector, Model model, Object state, PoseStack stack,
			RenderType type, int light, int overlay, int tint, TextureAtlasSprite sprite, int outline,
			ModelFeatureRenderer.CrumblingOverlay crumbling) {
		if (state instanceof AvatarRenderState sy && Symbiote.affects(sy.id)) {
			float a = Symbiote.bodyAlpha();
			if (a <= 0.02f) {
				return;
			}
			if (a < 0.99f) {
				type = RenderTypes.entityTranslucent(sy.skin.body().texturePath());
				tint = ARGB.multiply(tint, (Math.round(a * 255.0f) << 24) | 0xFFFFFF);
			}
		}
		if (state instanceof AvatarRenderState avatar && model instanceof PlayerModel player
				&& BlockBody.shouldReplace(avatar)) {
			BlockBody.submitBody(avatar, player, stack, collector);

			float alpha = BlockBody.bodyAlpha();
			if (alpha <= 0.02f) {
				return; // corpo normal ja sumiu
			}
			if (alpha < 0.99f) {
				type = RenderTypes.entityTranslucent(avatar.skin.body().texturePath());
				tint = ARGB.multiply(tint, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF);
			}
		}
		collector.submitModel(model, state, stack, type, light, overlay, tint, sprite, outline, crumbling);
	}
}
