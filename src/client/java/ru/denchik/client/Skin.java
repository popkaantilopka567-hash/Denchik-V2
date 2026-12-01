package ru.denchik.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import net.minecraft.resources.Identifier;
import ru.denchik.DenchikMod;

/** Выбирает текстуру и модель: свой skin.png (Steve/Alex определяется по рукам) или обычный Steve. */
record Skin(Identifier texture, boolean slim) {
    static Skin detect() {
        try (InputStream in = Skin.class.getResourceAsStream("/assets/denchik/textures/entity/skin.png")) {
            if (in != null) {
                BufferedImage image = ImageIO.read(in);
                if (image != null && image.getWidth() == 64 && image.getHeight() == 64) {
                    return new Skin(DenchikMod.id("textures/entity/skin.png"), isSlim(image));
                }
                DenchikMod.LOG.warn("skin.png должен быть 64x64, использую Steve");
            }
        } catch (IOException e) {
            DenchikMod.LOG.warn("Не удалось прочитать skin.png", e);
        }
        return new Skin(Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png"), false);
    }

    /** У тонких рук (Alex) полоса x=54..55, y=20..31 на текстуре прозрачна. */
    private static boolean isSlim(BufferedImage image) {
        for (int x = 54; x < 56; x++) {
            for (int y = 20; y < 32; y++) {
                if ((image.getRGB(x, y) >>> 24) != 0) return false;
            }
        }
        return true;
    }
}
