package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3d;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class BetterNameTags extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Boolean> self = sgGeneral.add(new BoolSetting.Builder().name("self").description("Shows your own tag in third person.").defaultValue(false).build());
    private final Setting<Boolean> gamemode = sgGeneral.add(new BoolSetting.Builder().name("gamemode").defaultValue(false).build());
    private final Setting<Boolean> ping = sgGeneral.add(new BoolSetting.Builder().name("ping").defaultValue(true).build());
    private final Setting<Boolean> health = sgGeneral.add(new BoolSetting.Builder().name("health").defaultValue(true).build());
    private final Setting<Boolean> distance = sgGeneral.add(new BoolSetting.Builder().name("distance").defaultValue(false).build());
    private final Setting<Boolean> pops = sgGeneral.add(new BoolSetting.Builder().name("totem-pops").defaultValue(true).build());
    private final Setting<Boolean> items = sgGeneral.add(new BoolSetting.Builder().name("items").defaultValue(true).build());
    private final Setting<Boolean> durability = sgGeneral.add(new BoolSetting.Builder().name("durability").defaultValue(true).visible(items::get).build());
    private final Setting<Double> maxRange = sgGeneral.add(new DoubleSetting.Builder().name("max-range").defaultValue(128.0).min(8).sliderMax(256).build());

    private final Setting<Double> scale = sgRender.add(new DoubleSetting.Builder().name("scale").defaultValue(1.1).min(0.3).sliderMax(3).build());
    private final Setting<Double> heightOffset = sgRender.add(new DoubleSetting.Builder().name("height-offset").defaultValue(0.4).min(0).sliderMax(2).build());
    private final Setting<Boolean> shadow = sgRender.add(new BoolSetting.Builder().name("shadow").defaultValue(true).build());
    private final Setting<SettingColor> background = sgRender.add(new ColorSetting.Builder().name("background").defaultValue(new SettingColor(0, 0, 0, 110)).build());
    private final Setting<SettingColor> accent = sgRender.add(new ColorSetting.Builder().name("accent").defaultValue(new SettingColor(255, 255, 255, 255)).build());

    private final Map<UUID, Integer> popCount = new ConcurrentHashMap<>();
    private final Vector3d pos = new Vector3d();
    private final List<Seg> segs = new ArrayList<>();

    private record Seg(String text, Color color) {}

    public BetterNameTags() {
        super(AddonTemplate.CATEGORY, "better-nametags", "ThunderHack-style nametags with pops, ping, health and gear.");
    }

    @Override
    public void onActivate() {
        popCount.clear();
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (mc.level == null) return;
        if (event.packet instanceof ClientboundEntityEventPacket p && p.getEventId() == 35 && p.getEntity(mc.level) instanceof Player pl) {
            popCount.merge(pl.getUUID(), 1, Integer::sum);
        }
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (mc.level == null || mc.player == null) return;

        List<Player> players = new ArrayList<>();
        for (Player p : mc.level.players()) {
            if (p.isDeadOrDying()) {
                popCount.remove(p.getUUID());
                continue;
            }
            if (p == mc.player && (!self.get() || mc.options.getCameraType().isFirstPerson())) continue;
            if (mc.player.distanceTo(p) > maxRange.get()) continue;
            players.add(p);
        }

        players.sort(Comparator.comparingDouble(p -> -mc.player.distanceTo(p)));

        for (Player p : players) {
            Utils.set(pos, p, event.tickDelta);
            pos.add(0, p.getBbHeight() + heightOffset.get(), 0);
            if (!NametagUtils.to2D(pos, scale.get())) continue;
            draw(event, p);
        }
    }

    private void draw(Render2DEvent event, Player p) {
        buildSegments(p);

        NametagUtils.begin(pos, event.graphics);
        TextRenderer t = TextRenderer.get();
        boolean sh = shadow.get();

        t.beginBig(event.graphics);
        double gap = t.getWidth(" ", sh);
        double w = 0;
        for (Seg s : segs) w += t.getWidth(s.text, sh) + gap;
        w -= gap;
        double h = t.getHeight(sh);
        double x = -w / 2, y = -h;
        t.end();

        Renderer2D.COLOR.begin();
        Renderer2D.COLOR.quad(x - 3, y - 2, w + 6, h + 4, background.get());
        Renderer2D.COLOR.quad(x - 3, y + h + 2, w + 6, 1, accent.get());
        Renderer2D.COLOR.render();

        t.beginBig(event.graphics);
        double cx = x;
        for (Seg s : segs) {
            t.render(s.text, cx, y, s.color, sh);
            cx += t.getWidth(s.text, sh) + gap;
        }
        t.end();

        if (items.get()) drawItems(event, p, t, y - 4, h);

        NametagUtils.end(event.graphics);
    }

    private void drawItems(Render2DEvent event, Player p, TextRenderer t, double bottom, double textH) {
        ItemStack[] stacks = {
            p.getMainHandItem(), p.getItemBySlot(EquipmentSlot.HEAD), p.getItemBySlot(EquipmentSlot.CHEST),
            p.getItemBySlot(EquipmentSlot.LEGS), p.getItemBySlot(EquipmentSlot.FEET), p.getOffhandItem()
        };

        int count = 0;
        for (ItemStack s : stacks) if (!s.isEmpty()) count++;
        if (count == 0) return;

        double dh = durability.get() ? textH : 0;
        double iy = bottom - 32 - dh;
        double ix = -count * 32 / 2.0;

        for (ItemStack s : stacks) {
            if (s.isEmpty()) continue;
            RenderUtils.drawItem(event.graphics, s, (int) ix, (int) iy, 2, true);
            ix += 32;
        }

        if (!durability.get()) return;

        t.beginBig(event.graphics);
        ix = -count * 32 / 2.0;
        for (ItemStack s : stacks) {
            if (s.isEmpty()) continue;
            if (s.isDamageableItem()) {
                int max = s.getMaxDamage();
                int pct = (max - s.getDamageValue()) * 100 / max;
                String str = pct + "%";
                t.render(str, ix + 16 - t.getWidth(str, true) / 2, iy + 32, ratioColor(pct / 100f), true);
            }
            ix += 32;
        }
        t.end();
    }

    private void buildSegments(Player p) {
        segs.clear();
        PlayerInfo info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(p.getUUID()) : null;

        if (gamemode.get() && info != null) segs.add(new Seg("[" + info.getGameMode().getShortDisplayName().getString() + "]", Color.GRAY));
        segs.add(new Seg(p.getName().getString(), PlayerUtils.getPlayerColor(p, Color.WHITE)));
        if (ping.get() && info != null) segs.add(new Seg(info.getLatency() + "ms", Color.GRAY));

        if (health.get()) {
            float hp = p.getHealth() + p.getAbsorptionAmount();
            segs.add(new Seg(String.format("%.1f", hp), ratioColor(hp / p.getMaxHealth())));
        }

        if (distance.get()) segs.add(new Seg(String.format("%.0fm", mc.player.distanceTo(p)), Color.GRAY));

        Integer n = popCount.get(p.getUUID());
        if (pops.get() && n != null) segs.add(new Seg("-" + n, new Color(255, 80, 80)));
    }

    private Color ratioColor(float r) {
        r = Mth.clamp(r, 0f, 1f);
        return r > 0.66f ? new Color(80, 255, 80) : r > 0.33f ? new Color(255, 220, 60) : new Color(255, 60, 60);
    }
}
