package ru.denchik.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import ru.denchik.DenchikMod;
import ru.denchik.SayPayload;

/** Тёмная полупрозрачная плашка с печатающимся текстом, плавно появляется и исчезает. */
final class Subtitles {
    private static final long VOICE_MS = 993; // длина voice.ogg
    private static final float VOLUME = 0.45f;
    private static final long SCREAM_MS = 2150; // длина scream.ogg
    private static final SoundEvent SCREAM = SoundEvent.createVariableRangeEvent(DenchikMod.id("scream"));
    private static final SoundEvent DEATH = SoundEvent.createVariableRangeEvent(DenchikMod.id("death"));
    private static final long FADE_MS = 250;
    private static final int HEAD = 16;
    private static final SoundEvent VOICE = SoundEvent.createVariableRangeEvent(DenchikMod.id("voice"));
    /** Лицо из скина вместе со слоем волос: 8x8 пикселей. */
    private static final int[] FACE = loadFace();

    private static String text;
    private static long start;
    private static long typing;
    private static SimpleSoundInstance playing;
    private static boolean screaming;

    private Subtitles() {
    }

    static void show(String line, String sound) {
        // Фраза от нейросети: если настроена озвучка Fish Audio, показывается вместе с голосом.
        if (sound.equals(SayPayload.AI)) {
            Voice.speak(line);
            return;
        }
        // Звук смерти идёт без субтитров, а прежняя реплика убирается.
        if (sound.equals(SayPayload.DEATH)) {
            text = null;
            play(DEATH, 1, 1);
            return;
        }
        text = line;
        start = System.currentTimeMillis();
        screaming = sound.equals(SayPayload.SCREAM);
        if (screaming) {
            typing = SCREAM_MS;
            play(SCREAM, 1, 1);
            return;
        }
        float pitch = 0.8f + (float) Math.random() * 0.4f;
        // Выше тон — быстрее звук, поэтому и текст печатается быстрее.
        typing = (long) (VOICE_MS / pitch);
        play(VOICE, pitch, VOLUME);
    }

    /** Субтитры под готовую озвучку: текст печатается за время, пока она звучит. */
    static void showSpoken(String line, long durationMs) {
        text = line;
        start = System.currentTimeMillis();
        screaming = false;
        typing = Math.max(600, durationMs);
        if (playing != null) Minecraft.getInstance().getSoundManager().stop(playing);
    }

    private static void play(SoundEvent sound, float pitch, float volume) {
        var sounds = Minecraft.getInstance().getSoundManager();
        if (playing != null) sounds.stop(playing);
        playing = SimpleSoundInstance.forUI(sound, pitch, volume);
        sounds.play(playing);
    }

    /** Крик из двух частей: буквы появляются вместе с каждой из них. */
    private static int screamShown(long age) {
        int first = text.indexOf(' ');
        if (first < 0) return text.length();
        if (age < 890) return (int) Math.max(0, Math.min(first, (age - 40) * first / 500));
        if (age < 1400) return first;
        return (int) Math.min(text.length(), first + (age - 1400) * (text.length() - first) / 450);
    }

    private static int[] loadFace() {
        int[] face = new int[64];
        try (InputStream in = Subtitles.class.getResourceAsStream("/assets/denchik/textures/entity/skin.png")) {
            BufferedImage skin = in == null ? null : ImageIO.read(in);
            if (skin == null || skin.getWidth() != 64 || skin.getHeight() != 64) return null;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int hat = skin.getRGB(40 + x, 8 + y);
                    face[y * 8 + x] = (hat >>> 24) > 127 ? hat : skin.getRGB(8 + x, 8 + y);
                }
            }
            return face;
        } catch (IOException e) {
            DenchikMod.LOG.warn("Не удалось прочитать лицо из скина", e);
            return null;
        }
    }

    static void extract(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        if (text == null) return;
        long age = System.currentTimeMillis() - start;
        long total = typing + 2000 + text.length() * 30L;
        if (age >= total) {
            text = null;
            return;
        }
        float alpha = Math.max(0, Math.min(1, Math.min(age, total - age) / (float) FADE_MS));
        Font font = Minecraft.getInstance().font;
        List<String> lines = wrap(font, text, Math.min(230, graphics.guiWidth() - 40));
        int nameOffset = FACE == null ? 0 : HEAD + 5;
        int header = FACE == null ? 10 : HEAD + 3;
        int width = nameOffset + font.width("Дэнчик");
        for (String line : lines) width = Math.max(width, font.width(line));

        int height = header + lines.size() * 10 + 8;
        int x = (graphics.guiWidth() - width) / 2;
        int y = graphics.guiHeight() - 68 - height + Math.round((1 - alpha) * 6);
        graphics.fill(x - 7, y, x + width + 7, y + height, color(alpha * 0.65f, 0x101014));
        // Почти прозрачный текст Minecraft рисует непрозрачным, поэтому пропускаем эти кадры.
        if (alpha < 0.05f) return;
        if (FACE != null) {
            int pixel = HEAD / 8;
            for (int i = 0; i < FACE.length; i++) {
                int left = x + i % 8 * pixel;
                int top = y + 5 + i / 8 * pixel;
                graphics.fill(left, top, left + pixel, top + pixel, color(alpha, FACE[i] & 0xFFFFFF));
            }
        }
        graphics.text(font, "Дэнчик", x + nameOffset, y + (FACE == null ? 5 : 9), color(alpha, 0xFFB347));
        int shown = screaming ? screamShown(age) : (int) Math.min(text.length(), age * text.length() / typing);
        for (int i = 0; i < lines.size() && shown > 0; i++) {
            String line = lines.get(i);
            graphics.text(font, line.substring(0, Math.min(shown, line.length())), x, y + 5 + header + i * 10,
                    color(alpha, 0xFFFFFF));
            shown -= line.length() + 1;
        }
    }

    private static int color(float alpha, int rgb) {
        return ((int) (alpha * 255) << 24) | rgb;
    }

    private static List<String> wrap(Font font, String source, int maxWidth) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : source.split(" ")) {
            if (!line.isEmpty() && font.width(line + " " + word) > maxWidth) {
                out.add(line.toString());
                line.setLength(0);
            }
            if (!line.isEmpty()) line.append(' ');
            line.append(word);
        }
        if (!line.isEmpty()) out.add(line.toString());
        return out;
    }
}
