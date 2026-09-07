package com.example.item;

import com.example.TemplateMod;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ToolMaterial;

import java.util.function.Function;

public class ModItems {
    // Same as ToolMaterial.WOOD but with 115 durability instead of 59.
    private static final ToolMaterial MACHADO_MATERIAL = new ToolMaterial(
            ToolMaterial.WOOD.incorrectBlocksForDrops(),
            115,
            ToolMaterial.WOOD.speed(),
            ToolMaterial.WOOD.attackDamageBonus(),
            ToolMaterial.WOOD.enchantmentValue(),
            ToolMaterial.WOOD.repairItems());

    // Tooltip stats: attack damage 5 (1 base + 4.0 here), attack speed 0.6 (4.0 base - 3.4 here).
    public static final Item MACHADO = registerItem(
            "machado",
            properties -> new AxeItem(MACHADO_MATERIAL, 4.0F, -3.4F, properties),
            new Item.Properties());

    // Placeholder: same as ToolMaterial.STONE but with 180 durability instead of 131.
    private static final ToolMaterial MACHADO_PEDRA_MATERIAL = new ToolMaterial(
            ToolMaterial.STONE.incorrectBlocksForDrops(),
            180,
            ToolMaterial.STONE.speed(),
            ToolMaterial.STONE.attackDamageBonus(),
            ToolMaterial.STONE.enchantmentValue(),
            ToolMaterial.STONE.repairItems());

    // Tooltip stats: attack damage 7 (1 base + 1.0 material bonus + 5.0 here), attack speed 0.6 (4.0 base - 3.4 here).
    // Still no crafting recipe yet.
    public static final Item MACHADO_PEDRA = registerItem(
            "machado_pedra",
            properties -> new AxeItem(MACHADO_PEDRA_MATERIAL, 5.0F, -3.4F, properties),
            new Item.Properties());

    // Placeholder: same as ToolMaterial.COPPER but with 240 durability instead of 190.
    private static final ToolMaterial MACHADO_COBRE_MATERIAL = new ToolMaterial(
            ToolMaterial.COPPER.incorrectBlocksForDrops(),
            240,
            ToolMaterial.COPPER.speed(),
            ToolMaterial.COPPER.attackDamageBonus(),
            ToolMaterial.COPPER.enchantmentValue(),
            ToolMaterial.COPPER.repairItems());

    // Tooltip stats: attack damage 7 (1 base + 1.0 material bonus + 5.0 here), attack speed 0.6 (4.0 base - 3.4 here).
    // Still no crafting recipe or special behavior yet.
    public static final Item MACHADO_COBRE = registerItem(
            "machado_cobre",
            properties -> new AxeItem(MACHADO_COBRE_MATERIAL, 5.0F, -3.4F, properties),
            new Item.Properties());

    // Placeholder: same as ToolMaterial.IRON but with 560 durability instead of 250.
    private static final ToolMaterial MACHADO_FERRO_MATERIAL = new ToolMaterial(
            ToolMaterial.IRON.incorrectBlocksForDrops(),
            560,
            ToolMaterial.IRON.speed(),
            ToolMaterial.IRON.attackDamageBonus(),
            ToolMaterial.IRON.enchantmentValue(),
            ToolMaterial.IRON.repairItems());

    // Tooltip stats: attack damage 7 (1 base + 2.0 material bonus + 4.0 here), attack speed 0.7 (4.0 base - 3.3 here).
    public static final Item MACHADO_FERRO = registerItem(
            "machado_ferro",
            properties -> new AxeItem(MACHADO_FERRO_MATERIAL, 4.0F, -3.3F, properties),
            new Item.Properties());

    // Just exists for now: plain item, no axe behavior, no stats, no recipe.
    public static final Item MACHADO_FORCA_RUBI = registerItem(
            "machado_forca_rubi",
            new Item.Properties());

    // Just exists for now: plain item, no pickaxe behavior, no stats, no recipe.
    public static final Item PICARETA_RADIOATIVA = registerItem(
            "picareta_radioativa",
            new Item.Properties());

    private static Item registerItem(String path, Item.Properties properties) {
        return registerItem(path, Item::new, properties);
    }

    private static Item registerItem(String path, Function<Item.Properties, Item> factory, Item.Properties properties) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, TemplateMod.id(path));
        properties.setId(key);
        Item item = factory.apply(properties);
        return Registry.register(BuiltInRegistries.ITEM, key, item);
    }

    public static void registerModItems() {
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(output -> {
                    output.accept(MACHADO);
                    output.accept(MACHADO_PEDRA);
                    output.accept(MACHADO_COBRE);
                    output.accept(MACHADO_FERRO);
                    output.accept(MACHADO_FORCA_RUBI);
                    output.accept(PICARETA_RADIOATIVA);
                });
    }
}