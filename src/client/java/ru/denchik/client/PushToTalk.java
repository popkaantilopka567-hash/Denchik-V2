package ru.denchik.client;

import java.util.Map;
import org.lwjgl.glfw.GLFW;

/** Опрос клавиши push-to-talk напрямую у GLFW: так не нужны регистрация клавиши и её привязки в настройках игры. */
final class PushToTalk {
    private static final Map<String, Integer> KEYS = Map.ofEntries(
            Map.entry("LEFT_ALT", GLFW.GLFW_KEY_LEFT_ALT), Map.entry("RIGHT_ALT", GLFW.GLFW_KEY_RIGHT_ALT),
            Map.entry("LEFT_CONTROL", GLFW.GLFW_KEY_LEFT_CONTROL), Map.entry("RIGHT_CONTROL", GLFW.GLFW_KEY_RIGHT_CONTROL),
            Map.entry("LEFT_SHIFT", GLFW.GLFW_KEY_LEFT_SHIFT), Map.entry("RIGHT_SHIFT", GLFW.GLFW_KEY_RIGHT_SHIFT),
            Map.entry("CAPS_LOCK", GLFW.GLFW_KEY_CAPS_LOCK), Map.entry("GRAVE_ACCENT", GLFW.GLFW_KEY_GRAVE_ACCENT),
            Map.entry("TAB", GLFW.GLFW_KEY_TAB), Map.entry("SPACE", GLFW.GLFW_KEY_SPACE),
            Map.entry("ENTER", GLFW.GLFW_KEY_ENTER), Map.entry("BACKSPACE", GLFW.GLFW_KEY_BACKSPACE));

    private static String cachedName = "";
    private static int cachedKey = -1;
    private static int cachedMouse = -1;

    private PushToTalk() {
    }

    private static void resolve(String name) {
        cachedName = name;
        cachedKey = -1;
        cachedMouse = -1;
        if (name.length() == 1) {
            char c = name.charAt(0);
            if (c >= 'A' && c <= 'Z') cachedKey = GLFW.GLFW_KEY_A + (c - 'A');
            else if (c >= '0' && c <= '9') cachedKey = GLFW.GLFW_KEY_0 + (c - '0');
        } else if (name.matches("F([1-9]|1[0-2])")) {
            cachedKey = GLFW.GLFW_KEY_F1 + Integer.parseInt(name.substring(1)) - 1;
        } else if (name.equals("MIDDLE")) {
            cachedMouse = GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
        } else if (name.equals("MOUSE4")) {
            cachedMouse = GLFW.GLFW_MOUSE_BUTTON_4;
        } else if (name.equals("MOUSE5")) {
            cachedMouse = GLFW.GLFW_MOUSE_BUTTON_5;
        } else if (KEYS.containsKey(name)) {
            cachedKey = KEYS.get(name);
        }
    }

    /** Зажата ли клавиша. Вызывается в потоке клиента, где у GLFW есть текущее окно. */
    static boolean down(String name) {
        if (!name.equals(cachedName)) resolve(name);
        long window = GLFW.glfwGetCurrentContext();
        if (window == 0) return false;
        if (cachedKey >= 0) return GLFW.glfwGetKey(window, cachedKey) == GLFW.GLFW_PRESS;
        if (cachedMouse >= 0) return GLFW.glfwGetMouseButton(window, cachedMouse) == GLFW.GLFW_PRESS;
        return false;
    }
}
