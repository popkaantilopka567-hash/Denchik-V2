package ru.denchik.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Белый значок микрофона справа от хотбара: горит, пока мод слышит вашу речь и распознаёт её. */
final class MicIcon {
    /** Пиксельный значок 16x16. */
    private static final String[] BITMAP = {
            "................",
            "...##########...",
            "..#..........#..",
            ".#....####....#.",
            ".#...##..##...#.",
            ".#...##..##...#.",
            ".#...##..##...#.",
            ".#...##..##...#.",
            ".#....####....#.",
            ".#.....##.....#.",
            ".#...######...#.",
            ".#....####....#.",
            ".#.....##.....#.",
            "..#..........#..",
            "...##########...",
            "................",
    };

    private static long lastSeen;

    private MicIcon() {
    }

    static void extract(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        int state = Mic.state();
        long now = System.currentTimeMillis();
        if (state != 0) lastSeen = now;
        // После конца речи значок плавно гаснет, а не пропадает рывком.
        long since = now - lastSeen;
        if (state == 0 && since > 600) return;
        float alpha = state == 0 ? 1f - since / 600f : state == 2 ? 0.65f : 1f;
        int white = ((int) (alpha * 255) << 24) | 0xFFFFFF;
        int shadow = ((int) (alpha * 110) << 24);
        int x = graphics.guiWidth() / 2 + 91 + 34;
        int y = graphics.guiHeight() - 22;
        for (int row = 0; row < BITMAP.length; row++) {
            for (int column = 0; column < BITMAP[row].length(); column++) {
                if (BITMAP[row].charAt(column) != '#') continue;
                graphics.fill(x + column + 1, y + row + 1, x + column + 2, y + row + 2, shadow);
            }
        }
        for (int row = 0; row < BITMAP.length; row++) {
            for (int column = 0; column < BITMAP[row].length(); column++) {
                if (BITMAP[row].charAt(column) != '#') continue;
                graphics.fill(x + column, y + row, x + column + 1, y + row + 1, white);
            }
        }
    }
}
