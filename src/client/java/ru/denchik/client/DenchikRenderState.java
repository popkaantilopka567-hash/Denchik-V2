package ru.denchik.client;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import ru.denchik.Gesture;

/** Данные для анимаций сверх обычного состояния игрока. */
public class DenchikRenderState extends AvatarRenderState {
    Gesture gesture = Gesture.NONE;
    /** Сколько тиков идёт жест. */
    float gestureTime;
    /** 0..1: насколько он сейчас бежит, летит и сидит. */
    float run;
    float air;
    float sit;
    boolean rising;
}
