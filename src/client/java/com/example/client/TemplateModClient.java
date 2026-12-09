package com.example.client;

import com.example.TemplateMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.KeyMapping;

public class TemplateModClient implements ClientModInitializer {
	private static final KeyMapping.Category CATEGORY =
		KeyMapping.Category.register(TemplateMod.id("skin_deep"));

	/** Tecla R: transforma o corpo em bloquinhos (e volta ao normal). */
	private static final KeyMapping TOGGLE_BLOCKS = KeyMappingHelper.registerKeyMapping(
		new KeyMapping("key.template-mod.toggle_blocks", InputConstants.KEY_R, CATEGORY));

	@Override
	public void onInitializeClient() {
		LevelRenderEvents.COLLECT_SUBMITS.register(LooseCubes::render);
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (TOGGLE_BLOCKS.consumeClick()) {
				if (client.player != null) {
					BlockBody.toggle(client);
				}
			}
			BlockBody.update();
			BlockBody.tickDeath(client);
			BlockBody.tickBoat(client);
			BlockBody.syncState(client);
			BlockBody.tickFall(client);
			BlockBody.tickPass(client);
		});
	}
}
