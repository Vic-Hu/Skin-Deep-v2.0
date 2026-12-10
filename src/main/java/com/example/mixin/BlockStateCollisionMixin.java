package com.example.mixin;

import com.example.SkinDeepState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Jogador transformado em bloquinhos atravessa cercas e grades (barras de ferro, paineis de vidro). */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateCollisionMixin {
	@Shadow
	public abstract Block getBlock();

	@Inject(at = @At("HEAD"), method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;", cancellable = true)
	private void skindeep$passThroughBars(BlockGetter level, BlockPos pos, CollisionContext context,
		CallbackInfoReturnable<VoxelShape> cir) {
		if (context instanceof EntityCollisionContext ecc && ecc.getEntity() instanceof Player player
			&& (SkinDeepState.isTransformed(player.getUUID()) || SkinDeepState.isSymbiote(player.getUUID()))) {
			Block block = getBlock();
			if ((block instanceof FenceBlock || block instanceof IronBarsBlock) && (SkinDeepState.isSymbiote(player.getUUID())
				? SkinDeepState.isBarrierBlock(block) : SkinDeepState.isPassable(level, pos))) {
				cir.setReturnValue(Shapes.empty());
			}
		}
	}
}
