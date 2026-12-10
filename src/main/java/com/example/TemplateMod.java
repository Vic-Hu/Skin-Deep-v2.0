package com.example;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TemplateMod implements ModInitializer {
	public static final String MOD_ID = "template-mod";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final Identifier SYMBIOTE_SCALE = id("symbiote_scale");
	private static final Identifier SYMBIOTE_SPEED = id("symbiote_speed");
	private static final java.util.Set<java.util.UUID> LAST_CUBE = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final Identifier SYMBIOTE_CAMERA = id("symbiote_camera");
	private static final Identifier CUBE_CAMERA = id("cube_camera");
	private static final Identifier CUBE_SPEED = id("cube_speed");

	@Override
	public void onInitialize() {
		// This code runs as soon as Minecraft is in a mod-load-ready state.
		// However, some things (like resources) may still be uninitialized.
		// Proceed with mild caution.

		LOGGER.info("Hello Fabric world!");

		// Symbiote: a gosma e pequena (hitbox encolhida) e mais lenta, para passar por vaos de 1 bloco.
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				boolean on = SkinDeepState.isSymbiote(player.getUUID());
				boolean cube = SkinDeepState.isCube(player.getUUID());
				if (cube != LAST_CUBE.contains(player.getUUID())) {
					if (cube) {
						LAST_CUBE.add(player.getUUID());
					} else {
						LAST_CUBE.remove(player.getUUID());
					}
					player.refreshDimensions(); // a hitbox troca entre o corpo e o cubo
				}
				applyModifier(player.getAttribute(Attributes.SCALE), SYMBIOTE_SCALE, -0.55, on);
				applyModifier(player.getAttribute(Attributes.MOVEMENT_SPEED), SYMBIOTE_SPEED, -0.30, on);
				applyModifier(player.getAttribute(Attributes.MOVEMENT_SPEED), CUBE_SPEED, -0.15, cube);
				// camera (3a pessoa) um pouco mais afastada
				applyModifier(player.getAttribute(Attributes.CAMERA_DISTANCE), SYMBIOTE_CAMERA, 1.2, on);
				// cubo: camera bem mais perto
				applyModifier(player.getAttribute(Attributes.CAMERA_DISTANCE), CUBE_CAMERA, -0.45, cube);
			}
		});
	}

	private static void applyModifier(AttributeInstance inst, Identifier id, double amount, boolean on) {
		if (inst == null) {
			return;
		}
		boolean has = inst.getModifier(id) != null;
		if (on && !has) {
			inst.addTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
		} else if (!on && has) {
			inst.removeModifier(id);
		}
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
