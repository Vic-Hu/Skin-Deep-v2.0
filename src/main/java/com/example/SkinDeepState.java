package com.example;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quais jogadores estao transformados em bloquinhos. O cliente marca o proprio jogador; no mundo de um jogador
 * (servidor integrado) o servidor le isto para as flechas atravessarem quem esta transformado.
 */
public final class SkinDeepState {
	private static final Set<UUID> TRANSFORMED = ConcurrentHashMap.newKeySet();

	private static final Set<UUID> SYMBIOTE = ConcurrentHashMap.newKeySet();

	private static final Set<UUID> CUBE = ConcurrentHashMap.newKeySet();

	/** Jogador transformado no cubo (tecla V): hitbox pequena, velocidade menor. */
	public static void setCube(UUID player, boolean on) {
		if (on) {
			CUBE.add(player);
		} else {
			CUBE.remove(player);
		}
	}

	public static boolean isCube(UUID player) {
		return CUBE.contains(player);
	}

	private SkinDeepState() {}

	/** Jogador transformado na gosma (Symbiote): o servidor encolhe a hitbox e reduz a velocidade. */
	public static void setSymbiote(UUID player, boolean on) {
		if (on) {
			SYMBIOTE.add(player);
		} else {
			SYMBIOTE.remove(player);
		}
	}

	public static boolean isSymbiote(UUID player) {
		return SYMBIOTE.contains(player);
	}

	public static void set(UUID player, boolean transformed) {
		if (transformed) {
			TRANSFORMED.add(player);
		} else {
			TRANSFORMED.remove(player);
		}
	}

	public static boolean isTransformed(UUID player) {
		return TRANSFORMED.contains(player);
	}

	/** Cerca ou barras (nao paineis de vidro): a gosma pequena passa por qualquer uma, mesmo de 1 bloco. */
	public static boolean isBarrierBlock(net.minecraft.world.level.block.Block b) {
		return isBarrier(b);
	}

	private static boolean isBarrier(net.minecraft.world.level.block.Block b) {
		if (b instanceof net.minecraft.world.level.block.FenceBlock) {
			return true;
		}
		// Barras (ferro, cobre...) sim; paineis de vidro (tambem IronBarsBlock) nao.
		return b instanceof net.minecraft.world.level.block.IronBarsBlock
			&& net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath().endsWith("bars");
	}

	/** Cerca/grade que o corpo de bloquinhos atravessa: precisa ter 2 blocos de altura (o tamanho do jogador). */
	public static boolean isPassable(net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos) {
		if (!isBarrier(level.getBlockState(pos).getBlock())) {
			return false;
		}
		return isBarrier(level.getBlockState(pos.above()).getBlock())
			|| isBarrier(level.getBlockState(pos.below()).getBlock());
	}
}
