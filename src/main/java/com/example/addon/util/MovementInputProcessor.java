package com.example.addon.util;

import com.example.addon.mixin.LocalPlayerAccessor;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public final class MovementInputProcessor {
    public void applyInputPreservingBobbing() {
        LocalPlayer player = mc.player;

        float previousYawBob = player.yBobO;
        float previousPitchBob = player.xBobO;
        float pitchBob = player.xBob;
        float yawBob = player.yBob;

        player.applyInput();

        player.yBobO = previousYawBob;
        player.xBobO = previousPitchBob;
        player.xBob = pitchBob;
        player.yBob = yawBob;
    }

    public Vec2 normalizeInput(Vec2 input) {
        // 1.21.4 and older servers (2b2t) use the vanilla speed-factor scaling
        if (ProtocolCompat.olderEq1_21_4()) {
            return ((LocalPlayerAccessor) mc.player).addon$modifyInput(input);
        }

        return input.normalized();
    }

    public MovementDirection getRelativeDirection(float movementYaw, float rotationYaw) {
        double difference = (Mth.degreesDifference(movementYaw, rotationYaw) + 360.0D) % 360.0D;
        MovementDirection[] directions = MovementDirection.values();

        return directions[(int) Math.round(difference / 45.0D) % directions.length];
    }

    // ------------------------------------------------------------------
    // Physics helpers (from Zio's MovementPhysics)
    // ------------------------------------------------------------------

    public static boolean isLocalPlayerMoving() {
        Vec2 movement = mc.player.input.getMoveVector();

        return movement.y != 0.0F || movement.x != 0.0F;
    }

    public static double[] getHorizontalMotion(float yaw, ClientInput input, double speed) {
        Vec2 moveVector = input.getMoveVector();
        float forward = moveVector.y;
        float strafe = moveVector.x;
        if (forward != 0.0F) {
            if (strafe > 0.0F) {
                yaw += forward > 0.0F ? -45.0F : 45.0F;
            } else if (strafe < 0.0F) {
                yaw += forward > 0.0F ? 45.0F : -45.0F;
            }

            strafe = 0.0F;

            if (forward > 0.0F) {
                forward = 1.0F;
            } else if (forward < 0.0F) {
                forward = -1.0F;
            }
        }

        double radians = Math.toRadians(yaw);
        double x = forward * speed * -Math.sin(radians) + strafe * speed * Math.cos(radians);
        double z = forward * speed * Math.cos(radians) - strafe * speed * -Math.sin(radians);

        return new double[]{x, z};
    }

    public static float getMovementYaw(float yaw) {
        double[] motion = getHorizontalMotion(yaw, mc.player.input, 1.0D);

        return (float) (Math.toDegrees(Math.atan2(motion[1], motion[0])) - 90.0D);
    }
}
