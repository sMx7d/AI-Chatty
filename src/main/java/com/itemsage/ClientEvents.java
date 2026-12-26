package com.itemsage;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientChatEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Game event hooks. Every handler is wrapped so a bug here can never crash the game. */
public final class ClientEvents {
    private ClientEvents() {}

    @SubscribeEvent
    public static void onCommands(RegisterClientCommandsEvent e) {
        try { AskHandler.register(e.getDispatcher()); } catch (Throwable t) { Log.error("Command registration failed", t); }
    }

    @SubscribeEvent
    public static void onChat(ClientChatEvent e) {
        try {
            String prefix = Config.cur.chatPrefix;
            String m = e.getMessage();
            if (prefix.isEmpty()) {
                if (!m.isBlank() && !m.startsWith("/")) {
                    e.setCanceled(true);
                    Minecraft.getInstance().gui.getChat().addRecentChat(m);
                    AskHandler.ask(m);
                }
            } else if (m.startsWith(prefix) && m.length() > prefix.length()) {
                e.setCanceled(true);
                Minecraft.getInstance().gui.getChat().addRecentChat(m);
                // a second prefix character ("!!question") means "detailed answer", handled in AskHandler
                AskHandler.ask(m.substring(prefix.length()));
            }
        } catch (Throwable t) {
            Log.error("Chat hook failed", t);
        }
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post e) {
        try { IndexManager.onTick(); } catch (Throwable t) { Log.error("Tick failed", t); }
        try { CraftHelper.onTick(); } catch (Throwable t) { Log.error("Craft tick failed", t); }
        try { Hud.onTick(); } catch (Throwable t) { Log.error("HUD tick failed", t); }
        try {
            Minecraft mc = Minecraft.getInstance();
            while (Keys.IDENTIFY.consumeClick()) {
                if (mc.screen == null && mc.player != null) Explain.whatIsThis();
            }
            while (Keys.GOALS.consumeClick()) {
                if (mc.screen == null && mc.player != null) GoalsScreen.open();
            }
            while (Keys.COPY_ID.consumeClick()) {
                if (mc.screen == null && mc.player != null) copyWorldItemId(mc);
            }
            while (Keys.SHOPPING.consumeClick()) {
                if (mc.screen == null && mc.player != null) ShoppingListScreen.open();
            }
            while (Keys.HISTORY.consumeClick()) {
                if (mc.screen == null && mc.player != null) ChatHistoryScreen.open();
            }
        } catch (Throwable t) {
            Log.error("Key handling failed", t);
        }
    }

    /** Alt+G (identify) or Alt+C (copy item ID) over a slot in any inventory screen or JEI overlay. */
    @SubscribeEvent
    public static void onScreenKey(ScreenEvent.KeyPressed.Pre e) {
        try {
            if (e.getScreen() instanceof AbstractContainerScreen<?> acs && !(acs.getFocused() instanceof EditBox)) {
                InputConstants.Key key = InputConstants.getKey(e.getKeyCode(), e.getScanCode());
                if (Keys.IDENTIFY.isActiveAndMatches(key)) {
                    ItemStack stack = hoveredStack(acs);
                    if (!stack.isEmpty()) {
                        Explain.hover(stack);
                        e.setCanceled(true);
                    }
                } else if (Keys.COPY_ID.isActiveAndMatches(key)) {
                    ItemStack stack = hoveredStack(acs);
                    if (!stack.isEmpty()) {
                        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                        Minecraft.getInstance().keyboardHandler.setClipboard(id);
                        Hud.toast("Copied ID: " + id, 4000);
                        e.setCanceled(true);
                    }
                }
            }
        } catch (Throwable t) {
            Log.error("Screen key hook failed", t);
        }
    }

    private static ItemStack hoveredStack(AbstractContainerScreen<?> acs) {
        Slot slot = acs.getSlotUnderMouse();
        if (slot != null && slot.hasItem()) return slot.getItem();
        return JeiGate.hoveredItem();
    }

    private static void copyWorldItemId(Minecraft mc) {
        ItemStack stack = Explain.target(mc);
        if (stack.isEmpty()) {
            Chat.warn("Hold an item, look at a block, or hover an item in your inventory and press Alt+C to copy its ID.");
            return;
        }
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        mc.keyboardHandler.setClipboard(id);
        Chat.ok("Copied item ID: " + id);
    }

    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post e) {
        try { Hud.renderToast(e.getGuiGraphics(), e.getScreen().width); } catch (Throwable t) { Log.error("Screen render hook failed", t); }
    }

    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn e) {
        try { IndexManager.onLogin(); } catch (Throwable t) { Log.error("Login hook failed", t); }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        try { IndexManager.onLogout(); } catch (Throwable t) { Log.error("Logout hook failed", t); }
        try { CraftHelper.clear(); } catch (Throwable t) { Log.error("Craft clear failed", t); }
    }

    /** Adds an "AI Chatty" button to the crafting table screen when a craft target is waiting. */
    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post e) {
        try {
            if (e.getScreen() instanceof CraftingScreen cs && CraftHelper.targetRecipeId != null) {
                String label = "AI Chatty: Craft " + ItemEntry.cut(String.valueOf(CraftHelper.targetName), 22);
                int w = Math.min(210, Math.max(120, Minecraft.getInstance().font.width(label) + 16));
                e.addListener(Button.builder(Component.literal(label), b -> {
                    try { CraftHelper.fromScreen(cs.getMenu()); } catch (Throwable t) { Log.error("Craft button failed", t); }
                }).bounds(6, 6, w, 20).build());
            }
        } catch (Throwable t) {
            Log.error("Screen hook failed", t);
        }
    }
}
