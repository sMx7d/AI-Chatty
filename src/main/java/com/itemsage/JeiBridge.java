package com.itemsage;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.world.item.ItemStack;

/** Talks to JEI. Only ever loaded when JEI is installed (see JeiGate). */
final class JeiBridge {
    static volatile IJeiRuntime runtime;

    private JeiBridge() {}

    static boolean show(ItemStack stack, boolean uses) {
        IJeiRuntime rt = runtime;
        if (rt == null) return false;
        IFocus<ItemStack> focus = rt.getJeiHelpers().getFocusFactory()
                .createFocus(uses ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack);
        rt.getRecipesGui().show(focus);
        return true;
    }

    static ItemStack hoveredItem() {
        IJeiRuntime rt = runtime;
        if (rt == null) return ItemStack.EMPTY;
        ItemStack stack = rt.getIngredientListOverlay().getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
        if (stack != null && !stack.isEmpty()) return stack;
        stack = rt.getBookmarkOverlay().getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
        return stack != null ? stack : ItemStack.EMPTY;
    }
}
