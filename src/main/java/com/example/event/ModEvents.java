package com.example.event;

import com.example.item.ModItems;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

public class ModEvents {
    public static void registerEvents() {
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (!state.is(BlockTags.LOGS)) {
                return;
            }
            // Machado de Madeira Robusto: chopping a log drops one extra log on top of the normal drop (total 2).
            if (player.getMainHandItem().getItem() == ModItems.MACHADO) {
                Block.popResource(level, pos, new ItemStack(state.getBlock()));
            }
            // Machado de Pedra Robusto: chopping a log drops 3 total instead of 1 (2 extra on top of the normal drop).
            if (player.getMainHandItem().getItem() == ModItems.MACHADO_PEDRA) {
                Block.popResource(level, pos, new ItemStack(state.getBlock(), 2));
            }
            // Machado de Cobre Robusto: chopping a log drops 4 total instead of 1 (3 extra on top of the normal drop).
            if (player.getMainHandItem().getItem() == ModItems.MACHADO_COBRE) {
                Block.popResource(level, pos, new ItemStack(state.getBlock(), 3));
            }
            // Machado de Ferro Robusto: chopping a log drops 5 total instead of 1 (4 extra on top of the normal drop).
            if (player.getMainHandItem().getItem() == ModItems.MACHADO_FERRO) {
                Block.popResource(level, pos, new ItemStack(state.getBlock(), 4));
            }
        });
    }
}
