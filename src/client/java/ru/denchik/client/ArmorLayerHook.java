package ru.denchik.client;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.function.Function;
import ru.denchik.DenchikMod;

/**
 * Пытается подключить к модели Дэнчика обычный слой брони (HumanoidArmorLayer), чтобы надетая броня была видна.
 * Всё через рефлексию: устройство этого слоя менялось от версии к версии, и если подобрать его не удалось,
 * Дэнчик просто остаётся без видимой брони (она всё равно защищает), а игра не ломается.
 */
final class ArmorLayerHook {
    private ArmorLayerHook() {
    }

    static void install(Object renderer, Object context) {
        try {
            Class<?> layerClass = Class.forName("net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer");
            Object layer = null;
            Throwable last = null;
            for (Constructor<?> constructor : layerClass.getConstructors()) {
                try {
                    Object[] args = arguments(constructor.getParameterTypes(), renderer, context);
                    if (args == null) continue;
                    layer = constructor.newInstance(args);
                    break;
                } catch (Throwable t) {
                    last = t;
                }
            }
            if (layer == null) {
                DenchikMod.LOG.warn("Слой брони для Дэнчика не подобран, броня на модели не видна{}",
                        last == null ? "" : ": " + last);
                return;
            }
            for (Class<?> type = renderer.getClass(); type != null; type = type.getSuperclass()) {
                for (Method method : type.getDeclaredMethods()) {
                    if (method.getName().equals("addLayer") && method.getParameterCount() == 1
                            && method.getParameterTypes()[0].isInstance(layer)) {
                        method.setAccessible(true);
                        method.invoke(renderer, layer);
                        DenchikMod.LOG.info("Слой брони Дэнчика подключён");
                        return;
                    }
                }
            }
            DenchikMod.LOG.warn("Не найден addLayer для слоя брони");
        } catch (Throwable t) {
            DenchikMod.LOG.warn("Слой брони для Дэнчика не подключился: {}", t.toString());
        }
    }

    /** Подбирает аргументы конструктора по типам; null, если какой-то тип неизвестен. */
    private static Object[] arguments(Class<?>[] types, Object renderer, Object context) throws Exception {
        Object[] args = new Object[types.length];
        int models = 0;
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i];
            String name = type.getSimpleName();
            if (type.isInstance(renderer)) {
                args[i] = renderer;
            } else if (name.equals("ArmorModelSet")) {
                args[i] = armorModelSet(type, context);
            } else if (name.contains("EquipmentRenderer") || name.contains("EquipmentLayerRenderer")) {
                args[i] = call(context, "getEquipmentRenderer");
            } else if (name.equals("HumanoidModel") || Class.forName("net.minecraft.client.model.HumanoidModel")
                    .isAssignableFrom(type)) {
                args[i] = bake(context, models++ == 0 ? "PLAYER_INNER_ARMOR" : "PLAYER_OUTER_ARMOR");
            } else {
                return null;
            }
            if (args[i] == null) return null;
        }
        return args;
    }

    private static Object armorModelSet(Class<?> setClass, Object context) throws Exception {
        Class<?> layers = Class.forName("net.minecraft.client.model.geom.ModelLayers");
        Object layerSet = layers.getField("PLAYER_ARMOR").get(null);
        Object modelSet = call(context, "getModelSet");
        Function<Object, Object> factory = part -> {
            try {
                return Class.forName("net.minecraft.client.model.HumanoidModel")
                        .getConstructor(Class.forName("net.minecraft.client.model.geom.ModelPart")).newInstance(part);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        };
        for (Method method : setClass.getDeclaredMethods()) {
            if (!method.getName().equals("bake") || !Modifier.isStatic(method.getModifiers())) continue;
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 3) return method.invoke(null, layerSet, modelSet, factory);
        }
        return null;
    }

    private static Object bake(Object context, String field) throws Exception {
        Class<?> layers = Class.forName("net.minecraft.client.model.geom.ModelLayers");
        Object location = layers.getField(field).get(null);
        Object part = call(context, "bakeLayer", location);
        return Class.forName("net.minecraft.client.model.HumanoidModel")
                .getConstructor(Class.forName("net.minecraft.client.model.geom.ModelPart")).newInstance(part);
    }

    private static Object call(Object target, String method, Object... args) throws Exception {
        for (Method candidate : target.getClass().getMethods()) {
            if (candidate.getName().equals(method) && candidate.getParameterCount() == args.length) {
                return candidate.invoke(target, args);
            }
        }
        throw new NoSuchMethodException(method);
    }
}
