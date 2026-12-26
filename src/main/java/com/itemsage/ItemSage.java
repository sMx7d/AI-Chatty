package com.itemsage;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** Client-only mod: it does nothing on a dedicated server. */
@Mod(value = ItemSage.MODID, dist = Dist.CLIENT)
public class ItemSage {
    public static final String MODID = "aichatty";

    public ItemSage(IEventBus modBus, ModContainer container) {
        Log.init();
        Log.info("AI Chatty starting");
        Config c = Config.load();
        Goals.load();
        Hud.loadSaved();
        NeoForge.EVENT_BUS.register(ClientEvents.class);
        modBus.addListener(ItemSage::registerKeys);
        modBus.addListener(ItemSage::registerLayers);
        container.registerExtensionPoint(IConfigScreenFactory.class, (mc, parent) -> new ConfigScreen(parent));
        if (c.llmEnabled && c.apiKey.isBlank()) {
            Log.warn("No API key set yet. Plain search will work; add llm.api_key in Mods -> AI Chatty -> Config (or config/aichatty.properties) for AI answers.");
        }
    }

    private static void registerKeys(RegisterKeyMappingsEvent e) {
        try {
            e.register(Keys.IDENTIFY);
            e.register(Keys.GOALS);
            e.register(Keys.COPY_ID);
            e.register(Keys.SHOPPING);
            e.register(Keys.HISTORY);
        } catch (Throwable t) { Log.error("Could not register key binding", t); }
    }

    private static void registerLayers(RegisterGuiLayersEvent e) {
        try {
            e.registerAboveAll(ResourceLocation.fromNamespaceAndPath(MODID, "shopping_list"), Hud::render);
        } catch (Throwable t) {
            Log.error("Could not register HUD layer", t);
        }
    }
}
