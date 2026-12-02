package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

public class HitParticles extends Module {
    public enum Mode { Orbiz, Stars, Hearts, Bloom, Text }
    public enum Physics { Fall, Fly }
    public enum ColorMode { Custom, Sync }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgText = settings.createGroup("Text");

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode").description("Particle shape.").defaultValue(Mode.Stars).build());

    private final Setting<Physics> physics = sgGeneral.add(new EnumSetting.Builder<Physics>()
        .name("physics").description("Fall = gravity, Fly = floats.").defaultValue(Physics.Fall).build());

    private final Setting<ColorMode> colorMode = sgGeneral.add(new EnumSetting.Builder<ColorMode>()
        .name("color-mode").defaultValue(ColorMode.Sync).build());

    private final Setting<SettingColor> color = sgGeneral.add(new ColorSetting.Builder()
        .name("color").description("Used when color mode is Custom.")
        .defaultValue(new SettingColor(0, 255, 0, 136))
        .visible(() -> colorMode.get() == ColorMode.Custom).build());

    private final Setting<Boolean> onlySelf = sgGeneral.add(new BoolSetting.Builder()
        .name("self").description("Only show particles when you get hit.").defaultValue(false).build());

    private final Setting<Integer> amount = sgGeneral.add(new IntSetting.Builder()
        .name("amount").defaultValue(2).range(1, 5).sliderRange(1, 5).build());

    private final Setting<Integer> lifeTime = sgGeneral.add(new IntSetting.Builder()
        .name("life-time").description("Seconds.").defaultValue(2).range(1, 10).sliderRange(1, 10).build());

    private final Setting<Integer> speed = sgGeneral.add(new IntSetting.Builder()
        .name("speed").defaultValue(2).range(1, 20).sliderRange(1, 20).build());

    private final Setting<Double> scale = sgGeneral.add(new DoubleSetting.Builder()
        .name("scale").defaultValue(3).range(1, 10).sliderRange(1, 10)
        .visible(() -> mode.get() != Mode.Orbiz && mode.get() != Mode.Text).build());

    private final Setting<Double> textScale = sgText.add(new DoubleSetting.Builder()
        .name("text-scale").defaultValue(1.2).range(0.5, 4).sliderRange(0.5, 4)
        .visible(() -> mode.get() == Mode.Text).build());

    private final Setting<String> customText = sgText.add(new StringSetting.Builder()
        .name("custom-text")
        .description("Text shown on hit. {hp} = health change. Empty = just the number.")
        .defaultValue("{hp}")
        .visible(() -> mode.get() == Mode.Text)
        .build());

    private final Setting<SettingColor> healColor = sgText.add(new ColorSetting.Builder()
        .name("heal-color").defaultValue(new SettingColor(48, 255, 16))
        .visible(() -> mode.get() == Mode.Text).build());

    private final Setting<SettingColor> damageColor = sgText.add(new ColorSetting.Builder()
        .name("damage-color").defaultValue(new SettingColor(241, 63, 51))
        .visible(() -> mode.get() == Mode.Text).build());

    private final Map<Integer, Float> healthMap = new HashMap<>();
    private final CopyOnWriteArrayList<Particle> particles = new CopyOnWriteArrayList<>();

    public HitParticles() {
        // Swap Categories.Render for your addon's category if you use a custom one.
        super(AddonTemplate.CATEGORY, "hit-particles", "Spawns particles when players get hit.");
    }

    @Override
    public void onDeactivate() {
        particles.clear();
        healthMap.clear();
    }

    private static double rand(double min, double max) {
        return min + ThreadLocalRandom.current().nextDouble() * (max - min);
    }

    private Color pickColor() {
        if (colorMode.get() == ColorMode.Custom) return new Color(color.get());
        // "Sync" = rainbow cycle (ThunderHack synced to HUD color; Meteor has no equivalent, so hue cycle)
        float hue = (float) ((System.currentTimeMillis() % 3000L) / 3000.0);
        int rgb = java.awt.Color.HSBtoRGB(hue, 0.75f, 1f);
        return new Color((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, 200);
    }

    // ------------------------------------------------------------------ tick
    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null) return;

        particles.removeIf(Particle::update);

        if (mode.get() == Mode.Text) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (!(entity instanceof LivingEntity lent) || !entity.isAlive()) continue;
                if (mc.player.distanceToSqr(entity) > 256) continue;

                float health = lent.getHealth() + lent.getAbsorptionAmount();
                float last = healthMap.getOrDefault(entity.getId(), health);
                healthMap.put(entity.getId(), health);
                if (last == health) continue;

                particles.add(new Particle(
                    lent.getX(), rand(lent.getY(), lent.getY() + lent.getBbHeight()), lent.getZ(),
                    pickColor(), rand(0, 180), rand(10, 60), health - last));
            }
            return;
        }

        for (Player player : mc.level.players()) {
            if (onlySelf.get() && player != mc.player) continue;
            if (player.hurtTime > 0) {
                Color c = pickColor();
                for (int i = 0; i < amount.get(); i++) {
                    particles.add(new Particle(
                        player.getX(), rand(player.getY(), player.getY() + player.getBbHeight()), player.getZ(),
                        c, rand(0, 180), rand(10, 60), 0));
                }
            }
        }
    }

    // ------------------------------------------------------------------ 3D shapes
    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.level == null || mc.player == null || mode.get() == Mode.Text) return;

        // Camera basis for billboarding (uses the player's view rotation, so third person will be slightly off)
        double yaw = Math.toRadians(mc.player.getViewYRot(event.tickDelta));
        double pitch = Math.toRadians(mc.player.getViewXRot(event.tickDelta));

        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);

        double rx = -Math.cos(yaw), ry = 0, rz = -Math.sin(yaw);

        // up = right x forward
        double ux = ry * fz - rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy - ry * fx;

        double[] right = {rx, ry, rz};
        double[] up = {ux, uy, uz};

        for (Particle p : particles) p.render(event, right, up);
    }

    // ------------------------------------------------------------------ text
    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (mc.level == null || mc.player == null || mode.get() != Mode.Text) return;

        Vector3d pos = new Vector3d();
        for (Particle p : particles) {
            double t = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
            pos.set(lerp(p.px, p.x, t), lerp(p.py, p.y, t) + 0.1, lerp(p.pz, p.z, t));

            if (!NametagUtils.to2D(pos, textScale.get())) continue;

            // NOTE: if your Meteor version wants a DrawContext, use NametagUtils.begin(pos, event.drawContext)
            NametagUtils.begin(pos);
            TextRenderer text = TextRenderer.get();
            text.beginBig(event.graphics);

            String amt = (p.health > 0 ? "+" : "") + String.format("%.1f", p.health);
            String template = customText.get();
            String s = template.isEmpty() ? amt : template.replace("{hp}", amt);

            Color c = new Color(p.health > 0 ? healColor.get() : damageColor.get());

            double w = text.getWidth(s, true);
            text.render(s, -w / 2, -text.getHeight(true) / 2, c, true);

            text.end();
            NametagUtils.end();
        }
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    // ------------------------------------------------------------------ particle
    private class Particle {
        double x, y, z, px, py, pz;
        double mx, my, mz;
        double rotation, rotationSpeed;
        float health;
        int age;
        Color color;

        Particle(double x, double y, double z, Color color, double rotation, double rotationSpeed, float health) {
            this.x = px = x;
            this.y = py = y;
            this.z = pz = z;
            double s = speed.get() / 50.0;
            mx = rand(-s, s);
            my = rand(-s, s);
            mz = rand(-s, s);
            this.color = color;
            this.rotation = rotation;
            this.rotationSpeed = rotationSpeed;
            this.health = health;
        }

        float alpha() {
            float life = lifeTime.get() * 20f;
            return Math.max(0f, Math.min(1f, 1f - (age / life) * (age / life)));
        }

        boolean update() {
            double sp = Math.sqrt(mx * mx + mz * mz);
            px = x; py = y; pz = z;

            x += mx; y += my; z += mz;

            if (solid(x, y - 0.1, z)) {
                my = -my / 1.1;
                mx /= 1.1;
                mz /= 1.1;
            } else if (solid(x - sp, y, z - sp) || solid(x + sp, y, z + sp)
                || solid(x + sp, y, z - sp) || solid(x - sp, y, z + sp)
                || solid(x + sp, y, z) || solid(x - sp, y, z)
                || solid(x, y, z + sp) || solid(x, y, z - sp)) {
                mx = -mx;
                mz = -mz;
            }

            if (physics.get() == Physics.Fall) my -= 0.035;

            mx /= 1.005;
            my /= 1.005;
            mz /= 1.005;

            rotation += rotationSpeed * 0.05; // per tick (original used deltaTime * speed)

            return ++age > lifeTime.get() * 20;
        }

        boolean solid(double x, double y, double z) {
            BlockPos pos = BlockPos.containing(x, y, z);
            BlockState state = mc.level.getBlockState(pos);
            return !state.isAir() && state.getFluidState().isEmpty();
        }

        void render(Render3DEvent event, double[] r, double[] u) {
            double t = event.tickDelta;
            double cx = lerp(px, x, t);
            double cy = lerp(py, y, t) + 0.1;
            double cz = lerp(pz, z, t);

            Color c = new Color(color);
            c.a = (int) (color.a * alpha());

            double size = scale.get() * 0.035; // radius in blocks
            double rot = Math.toRadians(rotation);

            switch (mode.get()) {
                case Stars -> star(event, cx, cy, cz, r, u, size, rot, c);
                case Hearts -> heart(event, cx, cy, cz, r, u, size, rot, c);
                case Bloom -> {
                    for (int i = 1; i <= 4; i++) {
                        Color bc = new Color(c);
                        bc.a = (int) (c.a * (1.0 - i * 0.2));
                        circle(event, cx, cy, cz, r, u, size * i * 0.5, 0, 0, bc);
                    }
                }
                case Orbiz -> {
                    // three stacked rings like the original (offsets 0 / -0.1 / -0.2, radii 0.3 / 0.5 / 0.7)
                    circle(event, cx, cy, cz, r, u, 0.021, 0, 0, c);
                    circle(event, cx, cy, cz, r, u, 0.035, 0, 0, c);
                    circle(event, cx, cy, cz, r, u, 0.049, 0, 0, c);
                }
                default -> {}
            }
        }
    }

    // ------------------------------------------------------------------ shape helpers
    // Plane point: center + r * (a) + u * (b)
    private void seg(Render3DEvent e, double cx, double cy, double cz, double[] r, double[] u,
                     double a1, double b1, double a2, double b2, Color c) {
        e.renderer.line(
            cx + r[0] * a1 + u[0] * b1, cy + r[1] * a1 + u[1] * b1, cz + r[2] * a1 + u[2] * b1,
            cx + r[0] * a2 + u[0] * b2, cy + r[1] * a2 + u[1] * b2, cz + r[2] * a2 + u[2] * b2,
            c);
    }

    private void star(Render3DEvent e, double cx, double cy, double cz, double[] r, double[] u,
                      double size, double rot, Color c) {
        int points = 5;
        double outer = size, inner = size * 0.4;
        double pa = 0, pb = 0;
        double fa = 0, fb = 0;
        for (int i = 0; i < points * 2; i++) {
            double rad = (i % 2 == 0) ? outer : inner;
            double ang = rot + Math.PI / 2 + i * Math.PI / points;
            double a = Math.cos(ang) * rad, b = Math.sin(ang) * rad;
            if (i == 0) { fa = a; fb = b; }
            else seg(e, cx, cy, cz, r, u, pa, pb, a, b, c);
            // spokes to the center make it look filled
            if (i % 2 == 0) seg(e, cx, cy, cz, r, u, 0, 0, a, b, c);
            pa = a; pb = b;
        }
        seg(e, cx, cy, cz, r, u, pa, pb, fa, fb, c);
    }

    private void heart(Render3DEvent e, double cx, double cy, double cz, double[] r, double[] u,
                       double size, double rot, Color c) {
        int n = 28;
        double pa = 0, pb = 0, fa = 0, fb = 0;
        double cos = Math.cos(rot), sin = Math.sin(rot);
        for (int i = 0; i <= n; i++) {
            double t = i * 2 * Math.PI / n;
            double hx = 16 * Math.pow(Math.sin(t), 3) / 17.0;
            double hy = (13 * Math.cos(t) - 5 * Math.cos(2 * t) - 2 * Math.cos(3 * t) - Math.cos(4 * t)) / 17.0;
            double a = (hx * cos - hy * sin) * size;
            double b = (hx * sin + hy * cos) * size;
            if (i == 0) { fa = a; fb = b; }
            else seg(e, cx, cy, cz, r, u, pa, pb, a, b, c);
            if (i % 4 == 0) seg(e, cx, cy, cz, r, u, 0, 0, a, b, c);
            pa = a; pb = b;
        }
    }

    private void circle(Render3DEvent e, double cx, double cy, double cz, double[] r, double[] u,
                        double radius, double offA, double offB, Color c) {
        int n = 16;
        double pa = radius + offA, pb = offB;
        for (int i = 1; i <= n; i++) {
            double ang = i * 2 * Math.PI / n;
            double a = Math.cos(ang) * radius + offA, b = Math.sin(ang) * radius + offB;
            seg(e, cx, cy, cz, r, u, pa, pb, a, b, c);
            pa = a; pb = b;
        }
    }
}
