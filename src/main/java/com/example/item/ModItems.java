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
    // Same attack damage/speed baseline as the vanilla wooden axe (6.0 damage, -3.2 speed).
    public static final Item MACHADO = registerItem(
            "machado",
            properties -> new AxeItem(ToolMaterial.WOOD, 6.0F, -3.2F, properties),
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
                .register(output -> output.accept(MACHADO));
    }
}