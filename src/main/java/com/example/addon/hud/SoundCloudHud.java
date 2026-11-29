package com.example.addon.hud;

import com.example.addon.AddonTemplate;
import com.example.addon.modules.SoundCloudPlayer;
import com.mojang.blaze3d.platform.NativeImage;
import static meteordevelopment.meteorclient.MeteorClient.mc;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.systems.hud.HudElementInfo;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;

public class SoundCloudHud extends HudElement {
    public static final HudElementInfo<SoundCloudHud> INFO = new HudElementInfo<>(
        AddonTemplate.HUD_GROUP, "soundcloud", "Shows the current SoundCloud track.", SoundCloudHud::new);

    private static final int SIZE = 40;
    private String loadedUrl;
    private volatile Identifier texture;

    public SoundCloudHud() {
        super(INFO);
    }

    private void loadArt(String url) {
        loadedUrl = url;
        texture = null;
        Thread t = new Thread(() -> {
            try {
                var out = new ByteArrayOutputStream();
                ImageIO.write(ImageIO.read(URI.create(url).toURL()), "png", out);
                NativeImage img = NativeImage.read(new ByteArrayInputStream(out.toByteArray()));
                mc.execute(() -> {
                    Identifier id = Identifier.fromNamespaceAndPath("ctrl", "soundcloud_art");
                    mc.getTextureManager().register(id, new DynamicTexture(() -> "soundcloud_art", img));
                    texture = id;
                });
            } catch (Exception ignored) {}
        }, "SoundCloudArt");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void render(HudRenderer renderer) {
        SoundCloudPlayer sc = Modules.get().get(SoundCloudPlayer.class);
        if (sc == null) return;
        String text = sc.status();
        if (text == null) {
            if (!isInEditor()) return;
            text = "Track Title 0:00/3:00";
        }

        String art = sc.artwork();
        if (art != null && !art.equals(loadedUrl)) loadArt(art);

        double textW = renderer.textWidth(text, true);
        setSize(SIZE + 4 + textW, SIZE);

        if (texture != null) renderer.texture(texture, x, y, SIZE, SIZE, Color.WHITE);
        renderer.text(text, x + SIZE + 4, y + (SIZE - renderer.textHeight(true)) / 2, Color.WHITE, true);
    }
}
