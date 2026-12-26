package com.itemsage;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;

/** Lets JEI hand us its runtime so a click on an item in chat can open the recipe screen. */
@JeiPlugin
public class ItemSageJeiPlugin implements IModPlugin {
    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(ItemSage.MODID, "jei");
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        JeiBridge.runtime = jeiRuntime;
    }

    @Override
    public void onRuntimeUnavailable() {
        JeiBridge.runtime = null;
    }
}
