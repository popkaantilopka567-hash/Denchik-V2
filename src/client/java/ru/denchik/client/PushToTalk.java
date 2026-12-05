package ru.denchik.client;

import java.lang.reflect.Method;
import java.util.Map;
import ru.denchik.DenchikMod;

/**
 * Опрос клавиши push-to-talk напрямую у GLFW. Библиотека LWJGL недоступна при компиляции мода,
 * но есть в игре, поэтому вызовы идут через рефлексию, а коды клавиш записаны числами.
 */
final class PushToTalk {
    private static final Map<String, Integer> KEYS = Map.ofEntries(
            Map.entry("LEFT_ALT", 342), Map.entry("RIGHT_ALT", 346),
            Map.entry("LEFT_CONTROL", 341), Map.entry("RIGHT_CONTROL", 345),
            Map.entry("LEFT_SHIFT", 340), Map.entry("RIGHT_SHIFT", 344),
            Map.entry("CAPS_LOCK", 280), Map.entry("GRAVE_ACCENT", 96),
            Map.entry("TAB", 258), Map.entry("SPACE", 32),
            Map.entry("ENTER", 257), Map.entry("BACKSPACE", 259));
    private static final int PRESS = 1;

    private static String cachedName = "";
    private static int cachedKey = -1;
    private static int cachedMouse = -1;

    private static Method currentContext;
    private static Method getKey;
    private static Method getMouse;
    private static boolean failed;

    private PushToTalk() {
    }

    private static void resolve(String name) {
        cachedName = name;
        cachedKey = -1;
        cachedMouse = -1;
        if (name.length() == 1) {
            char c = name.charAt(0);
            if (c >= 'A' && c <= 'Z') cachedKey = 65 + (c - 'A');
            else if (c >= '0' && c <= '9') cachedKey = 48 + (c - '0');
        } else if (name.matches("F([1-9]|1[0-2])")) {
            cachedKey = 290 + Integer.parseInt(name.substring(1)) - 1;
        } else if (name.equals("MIDDLE")) {
            cachedMouse = 2;
        } else if (name.equals("MOUSE4")) {
            cachedMouse = 3;
        } else if (name.equals("MOUSE5")) {
            cachedMouse = 4;
        } else if (KEYS.containsKey(name)) {
            cachedKey = KEYS.get(name);
        }
    }

    private static boolean prepare() {
        if (failed) return false;
        if (currentContext != null) return true;
        try {
            Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW");
            currentContext = glfw.getMethod("glfwGetCurrentContext");
            getKey = glfw.getMethod("glfwGetKey", long.class, int.class);
            getMouse = glfw.getMethod("glfwGetMouseButton", long.class, int.class);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            failed = true;
            DenchikMod.LOG.warn("Push-to-talk недоступен: не найден GLFW ({})", e.toString());
            return false;
        }
    }

    /** Зажата ли клавиша. Вызывается в потоке клиента, где у GLFW есть текущее окно. */
    static boolean down(String name) {
        if (!prepare()) return false;
        if (!name.equals(cachedName)) resolve(name);
        try {
            long window = (Long) currentContext.invoke(null);
            if (window == 0) return false;
            if (cachedKey >= 0) return ((Integer) getKey.invoke(null, window, cachedKey)) == PRESS;
            if (cachedMouse >= 0) return ((Integer) getMouse.invoke(null, window, cachedMouse)) == PRESS;
        } catch (ReflectiveOperationException e) {
            failed = true;
            DenchikMod.LOG.warn("Push-to-talk не сработал: {}", e.toString());
        }
        return false;
    }
}
