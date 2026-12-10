package com.example.client;

import com.example.TemplateMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;

public class TemplateModClient implements ClientModInitializer {
	private static final KeyMapping.Category CATEGORY =
		KeyMapping.Category.register(TemplateMod.id("skin_deep"));

	/** Tecla R: transforma o corpo em bloquinhos (e volta ao normal). */
	private static final KeyMapping TOGGLE_BLOCKS = KeyMappingHelper.registerKeyMapping(
		new KeyMapping("key.template-mod.toggle_blocks", InputConstants.KEY_R, CATEGORY));

	private static boolean inWorld = false;
	private static boolean lastHintOn = false;
	/** Ticks desde a ultima renovacao da dica. */
	private static int hintTick = 0;

	private static void showHint(net.minecraft.client.Minecraft client, String key) {
		client.gui.hud.setOverlayMessage(Component.translatable(key, TOGGLE_BLOCKS.getTranslatedKeyMessage()), false);
	}

	@Override
	public void onInitializeClient() {
		LevelRenderEvents.COLLECT_SUBMITS.register(LooseCubes::render);
		// Dica fixa acima da hotbar enquanto estiver no mundo (idioma e tecla configurada)
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
			inWorld = true;
			lastHintOn = !BlockBody.isActive();
		}));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> inWorld = false);
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			// Dica fixa acima da hotbar: muda conforme o estado (o texto do jogo dura 3s, entao renova).
			if (inWorld && client.player != null) {
				boolean on = BlockBody.isActive();
				if (on != lastHintOn || ++hintTick >= 20) {
					lastHintOn = on;
					hintTick = 0;
					showHint(client, on ? "message.template-mod.hint_off" : "message.template-mod.hint_on");
				}
			}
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
		});
	}
}
