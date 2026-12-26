package com.itemsage;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.lwjgl.glfw.GLFW;

/** Key bindings. Change them in Options > Controls > Key Binds > AI Chatty. */
final class Keys {
    /** Alt+G by default. Alt avoids clashing with typing in search boxes (JEI, creative tab). */
    static final KeyMapping IDENTIFY = new KeyMapping("key.aichatty.identify", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, "key.categories.aichatty");

    /** Alt+O by default. Opens the Goals GUI. */
    static final KeyMapping GOALS = new KeyMapping("key.aichatty.goals", KeyConflictContext.IN_GAME,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, "key.categories.aichatty");

    /** Alt+C by default. Copies the registry ID of a hovered inventory/JEI item, held item, or targeted block. */
    static final KeyMapping COPY_ID = new KeyMapping("key.aichatty.copy_id", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, "key.categories.aichatty");

    /** Alt+L by default. Opens the Shopping Lists GUI. */
    static final KeyMapping SHOPPING = new KeyMapping("key.aichatty.shopping", KeyConflictContext.IN_GAME,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_L, "key.categories.aichatty");

    /** Alt+H by default. Opens the AI Chat History GUI. */
    static final KeyMapping HISTORY = new KeyMapping("key.aichatty.history", KeyConflictContext.IN_GAME,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, "key.categories.aichatty");

    private Keys() {}
}
