package com.itemsage;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * Safe entry point for the optional JEI integration. This class never touches JEI types directly,
 * so the game runs fine without JEI; JeiBridge (which does) is only loaded when JEI is installed.
 */
final class JeiGate {
    private static Boolean loaded;

    private JeiGate() {}

    static boolean loaded() {
        if (loaded == null) {
            try { loaded = ModList.get().isLoaded("jei"); } catch (Throwable t) { loaded = false; }
        }
        return loaded;
    }

    /** Opens JEI's recipe screen for the item. Main thread only. */
    static void show(String itemId, boolean uses) {
        if (!loaded()) {
            Chat.warn("JEI isn't installed, so I can't open its recipe screen. The ID was not copied; use /aichatty craft or the [+List] button instead.");
            return;
        }
        try {
            ResourceLocation rl = ResourceLocation.tryParse(itemId.trim());
            if (rl == null) { Chat.warn("Invalid item ID '" + itemId.trim() + "'."); return; }
            var item = BuiltInRegistries.ITEM.getOptional(rl);
            if (item.isEmpty()) { Chat.warn("Unknown item '" + itemId.trim() + "'."); return; }
            if (!JeiBridge.show(new ItemStack(item.get()), uses)) {
                Chat.warn("JEI isn't ready yet (it finishes loading a moment after you join a world). Try again in a few seconds.");
            }
        } catch (Throwable t) {
            Log.error("JEI integration failed", t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, "JEI integration failed: " + t, t));
        }
    }

    /** Returns the ItemStack currently hovered in JEI's ingredient or bookmark overlay, or EMPTY. */
    static ItemStack hoveredItem() {
        if (!loaded()) return ItemStack.EMPTY;
        try {
            return JeiBridge.hoveredItem();
        } catch (Throwable t) {
            Log.warn("Could not read hovered JEI item: " + t);
            return ItemStack.EMPTY;
        }
    }
}
