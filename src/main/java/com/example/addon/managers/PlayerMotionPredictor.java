/*
 * Ported from Zio's PlayerMotionPredictor.
 * Licensed under the MIT License.
 *
 * Zio is not affiliated with or endorsed by Mio.
 * Provided "as is", without warranty of any kind.
 */

package com.example.addon.managers;

import net.minecraft.core.Direction.Axis;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.function.ToDoubleFunction;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public final class PlayerMotionPredictor {
    private static final int PREDICTION_TICKS = 20;
    private static final float BASE_SPEED = 0.1F;
    private static final float SNEAK_MIN_SPEED = BASE_SPEED * 0.3F;
    private static final float MAX_HORIZONTAL_SPEED = BASE_SPEED * 1.4F + 0.2F;

    private final Player player;
    private final MotionHistory history = new MotionHistory(10);
    private final List<AABB> predictedBoxes = new ArrayList<>();
    private final Vector3d motion = new Vector3d(0.0);
    private final Vector3d lastObserved = new Vector3d(0.0);

    public PlayerMotionPredictor(Player player) {
        this.player = player;
    }

    public List<AABB> getPredictedBoxes() {
        return predictedBoxes;
    }

    public void reset() {
        history.clear();
    }

    public void updatePredictions() {
        motion.set(player.getX(), player.getY(), player.getZ());
        if (lastObserved.equals(motion)) return;
        lastObserved.set(motion);
        predictedBoxes.clear();
        motion.sub(player.xo, player.yo, player.zo);

        MotionSample prev = history.latest();
        double accX = prev == null ? 0.0 : motion.x - prev.motionX();
        double accZ = prev == null ? 0.0 : motion.z - prev.motionZ();
        double vertical = motion.y;
        boolean below = hasCollisionBelow(player);
        history.append(new MotionSample(motion.x, motion.y, motion.z, accX, accZ));
        motion.set(history.weightedAverage(MotionSample::motionX), vertical, history.weightedAverage(MotionSample::motionZ));

        double speedLimit = player.isFallFlying() ? 1.8 : MAX_HORIZONTAL_SPEED;
        double minSpeed = player.isShiftKeyDown() ? SNEAK_MIN_SPEED : BASE_SPEED;
        double horizontal = Math.hypot(motion.x, motion.z);
        if (horizontal > 0.0001) {
            double speed = Mth.clamp(horizontal, minSpeed, speedLimit);
            motion.set(motion.x / horizontal * speed, motion.y, motion.z / horizontal * speed);
        } else {
            motion.set(0.0, motion.y, 0.0);
        }
        if (below && motion.y > 0.0) motion.y = -0.0784;

        AABB bounds = player.getBoundingBox();
        if (horizontal < 0.0001 && Math.abs(motion.y) < 0.01) {
            predictedBoxes.addAll(Collections.nCopies(PREDICTION_TICKS, bounds));
            return;
        }

        double avgAccX = history.average(MotionSample::accelerationX);
        double avgAccZ = history.average(MotionSample::accelerationZ);
        for (int tick = 0; tick < PREDICTION_TICKS; tick++) {
            boolean grounded = hasBlockCollision(bounds.move(0.0, -0.01, 0.0));
            double drag = grounded ? 0.54 : 0.98;
            double weight = Math.max(0.0, 1.0 - tick * 0.15);
            motion.set((motion.x + avgAccX * weight) * drag, motion.y, (motion.z + avgAccZ * weight) * drag);
            double predicted = Math.hypot(motion.x, motion.z);
            if (predicted > speedLimit) {
                motion.set(motion.x / predicted * speedLimit, motion.y, motion.z / predicted * speedLimit);
            }
            motion.y = grounded ? -0.0784 : (player.isFallFlying() ? motion.y : (motion.y - 0.08) * 0.98);
            bounds = moveWithCollisions(bounds, motion.x, motion.y, motion.z);
            predictedBoxes.add(bounds);
        }
    }

    private static boolean hasCollisionBelow(Player player) {
        return mc.level.getBlockCollisions(player, player.getBoundingBox().move(0.0, -0.001, 0.0)).iterator().hasNext();
    }

    private boolean hasBlockCollision(AABB bounds) {
        return mc.level.getBlockCollisions(player, bounds).iterator().hasNext();
    }

    private AABB moveWithCollisions(AABB bounds, double x, double y, double z) {
        AABB area = bounds.expandTowards(x, y, z);
        ArrayList<VoxelShape> collisions = new ArrayList<>(mc.level.getEntityCollisions(player, area));
        for (VoxelShape shape : mc.level.getBlockCollisions(player, area)) collisions.add(shape);
        return resolveMovement(bounds, collisions, x, y, z);
    }

    private static AABB resolveMovement(AABB bounds, List<VoxelShape> collisions, double x, double y, double z) {
        if (collisions.isEmpty()) return bounds.move(x, y, z);
        AABB original = bounds;
        if (y != 0.0) {
            y = Shapes.collide(Axis.Y, bounds, collisions, y);
            if (y != 0.0) bounds = bounds.move(0.0, y, 0.0);
        }
        boolean zFirst = Math.abs(x) < Math.abs(z);
        if (zFirst && z != 0.0) {
            z = Shapes.collide(Axis.Z, bounds, collisions, z);
            if (z != 0.0) bounds = bounds.move(0.0, 0.0, z);
        }
        if (x != 0.0) {
            x = Shapes.collide(Axis.X, bounds, collisions, x);
            if (!zFirst && x != 0.0) bounds = bounds.move(x, 0.0, 0.0);
        }
        if (!zFirst && z != 0.0) z = Shapes.collide(Axis.Z, bounds, collisions, z);
        return original.move(x, y, z);
    }

    private record MotionSample(double motionX, double motionY, double motionZ, double accelerationX, double accelerationZ) {}

    private static final class MotionHistory {
        private final Deque<MotionSample> samples = new ArrayDeque<>();
        private final int max;

        MotionHistory(int max) {
            this.max = max;
        }

        void append(MotionSample sample) {
            samples.addLast(sample);
            if (samples.size() > max) samples.removeFirst();
        }

        MotionSample latest() {
            return samples.peekLast();
        }

        void clear() {
            samples.clear();
        }

        double average(ToDoubleFunction<MotionSample> f) {
            if (samples.isEmpty()) return 0.0;
            double sum = 0.0;
            for (MotionSample s : samples) sum += f.applyAsDouble(s);
            return sum / samples.size();
        }

        double weightedAverage(ToDoubleFunction<MotionSample> f) {
            if (samples.isEmpty()) return 0.0;
            double sum = 0.0, weights = 0.0;
            int i = 1;
            for (MotionSample s : samples) {
                sum += f.applyAsDouble(s) * i;
                weights += i++;
            }
            return sum / weights;
        }
    }
}
