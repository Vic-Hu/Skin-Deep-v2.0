package com.example.client.mixin;

import com.example.client.ClientConfig;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.gui.components.FriendsButton;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Esconde o botao de amigos da tela inicial e centraliza os botoes que sobram
 * (idioma e acessibilidade).
 * Para desfazer: ClientConfig.HIDE_FRIENDS_BUTTON = false (ou remova este mixin do json).
 */
@Mixin(TitleScreen.class)
public class TitleScreenMixin {
	@Shadow
	private @Nullable FriendsButton friends;

	@Inject(at = @At("TAIL"), method = "init()V")
	private void hideFriendsButton(CallbackInfo info) {
		if (!ClientConfig.HIDE_FRIENDS_BUTTON || this.friends == null) {
			return;
		}
		this.friends.visible = false;
		this.friends.active = false;

		// Botoes de icone que estavam na mesma linha do de amigos (idioma e acessibilidade).
		Screen screen = (Screen) (Object) this;
		List<SpriteIconButton> rest = screen.children().stream()
			.filter(w -> w instanceof SpriteIconButton && w != this.friends)
			.map(w -> (SpriteIconButton) w)
			.filter(b -> b.getY() == this.friends.getY())
			.sorted(Comparator.comparingInt(SpriteIconButton::getX))
			.toList();

		int gap = 4;
		int total = 0;
		for (SpriteIconButton b : rest) {
			total += b.getWidth();
		}
		total += gap * Math.max(0, rest.size() - 1);

		int x = screen.width / 2 - total / 2;
		for (SpriteIconButton b : rest) {
			b.setX(x);
			x += b.getWidth() + gap;
		}
	}
}
