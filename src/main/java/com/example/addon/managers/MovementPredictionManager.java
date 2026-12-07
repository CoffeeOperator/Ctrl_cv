/*
 * Ported from Zio's MovementPredictionManager.
 * Licensed under the MIT License.
 *
 * Zio is not affiliated with or endorsed by Mio.
 * Provided "as is", without warranty of any kind.
 */

package com.example.addon.managers;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.EntityRemovedEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public final class MovementPredictionManager {
    private static final MovementPredictionManager INSTANCE = new MovementPredictionManager();
    private final Map<Integer, PlayerMotionPredictor> predictions = new HashMap<>();
    private Vec3 previousPosition;

    private MovementPredictionManager() {}

    public static void init() {
        MeteorClient.EVENT_BUS.subscribe(INSTANCE);
    }

    public static MovementPredictionManager get() {
        return INSTANCE;
    }

    public Vec3 getAdjustedLocalMotion() {
        if (previousPosition == null || mc.player == null) return Vec3.ZERO;
        LocalPlayer player = mc.player;
        Vec3 motion = player.position().subtract(previousPosition);
        if (player.isSprinting() && !player.isFallFlying()) motion = motion.multiply(0.9, 1.0, 0.9);
        return motion;
    }

    public Vec3 getPredictedEyePosition() {
        return mc.player.getEyePosition().add(getAdjustedLocalMotion());
    }

    public AABB getPredictedBoundingBox(Player player, int tickIndex) {
        PlayerMotionPredictor prediction = predictions.get(player.getId());
        if (prediction == null) return player.getBoundingBox();
        List<AABB> boxes = prediction.getPredictedBoxes();
        return boxes.isEmpty() ? player.getBoundingBox() : boxes.get(Math.min(tickIndex, boxes.size() - 1));
    }

    @EventHandler
    private void onTickPre(TickEvent.Pre event) {
        if (mc.player == null) return;
        previousPosition = new Vec3(mc.player.xo, mc.player.yo, mc.player.zo);
    }

    @EventHandler
    private void onTickPost(TickEvent.Post event) {
        if (mc.level == null || mc.player == null) return;
        for (AbstractClientPlayer player : mc.level.players()) {
            predictions.computeIfAbsent(player.getId(), id -> new PlayerMotionPredictor(player)).updatePredictions();
        }
    }

    @EventHandler
    private void onLeave(GameLeftEvent event) {
        predictions.clear();
    }

    @EventHandler
    private void onEntityRemoved(EntityRemovedEvent event) {
        predictions.remove(event.entity.getId());
    }

    public static final class PlayerMotionPredictor {
        private static final int TICKS = 10;
        private final Player player;
        private final List<AABB> boxes = new java.util.ArrayList<>();
        private Vec3 lastPos;
        private Vec3 velocity = Vec3.ZERO;

        public PlayerMotionPredictor(Player player) {
            this.player = player;
            this.lastPos = player.position();
        }

        public List<AABB> getPredictedBoxes() {
            return boxes;
        }

        public void updatePredictions() {
            Vec3 pos = player.position();
            velocity = pos.subtract(lastPos);
            lastPos = pos;
            boxes.clear();
            double vx = velocity.x, vy = velocity.y, vz = velocity.z;
            double x = 0, y = 0, z = 0;
            AABB base = player.getBoundingBox();
            for (int i = 0; i < TICKS; i++) {
                double friction = player.onGround() ? 0.546 : 0.91;
                vx *= friction;
                vz *= friction;
                vy = player.onGround() ? 0 : (vy - 0.08) * 0.98;
                x += vx;
                y += vy;
                z += vz;
                boxes.add(base.move(x, y, z));
            }
        }
    }
}
