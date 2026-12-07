package com.example.addon.events;

import meteordevelopment.meteorclient.events.Cancellable;
import net.minecraft.world.inventory.ContainerInput;

public final class ClientEvents {
    private ClientEvents() {
    }

    /**
     * Fired at the start of LocalPlayer.tick().
     */
    public static final class LocalPlayerPreTickEvent {
    }

    /**
     * Fired in LivingEntity.travel (jump = false) and jumpFromGround (jump = true).
     */
    public static final class LivingEntityRotationEvent extends Cancellable {
        private float yaw;
        private float pitch;
        private final boolean jump;

        public LivingEntityRotationEvent(float yaw, float pitch, boolean jump) {
            this.yaw = yaw;
            this.pitch = pitch;
            this.jump = jump;
        }

        public boolean isJump() {
            return jump;
        }

        public float getYaw() {
            return yaw;
        }

        public float getPitch() {
            return pitch;
        }

        public void setYaw(float yaw) {
            this.yaw = yaw;
        }

        public void setPitch(float pitch) {
            this.pitch = pitch;
        }
    }

    /**
     * Fired in LivingEntity.aiStep, right before the jump handling.
     */
    public static final class LivingEntityAiStepEvent {
        private final float yaw;
        private final float pitch;

        public LivingEntityAiStepEvent(float yaw, float pitch) {
            this.yaw = yaw;
            this.pitch = pitch;
        }

        public float getYaw() {
            return yaw;
        }

        public float getPitch() {
            return pitch;
        }
    }

    public static final class FireworkRocketTickEvent extends Cancellable {
        private float yaw;
        private float pitch;

        public FireworkRocketTickEvent(float yaw, float pitch) {
            this.yaw = yaw;
            this.pitch = pitch;
        }

        public float getYaw() {
            return yaw;
        }

        public float getPitch() {
            return pitch;
        }

        public void setYaw(float yaw) {
            this.yaw = yaw;
            cancel();
        }

        public void setPitch(float pitch) {
            this.pitch = pitch;
            cancel();
        }
    }

    public static final class InventoryClickEvent extends Cancellable {
        private final int containerId;
        private final int slotId;
        private final int button;
        private final ContainerInput clickType;

        public InventoryClickEvent(int containerId, int slotId, int button, ContainerInput clickType) {
            this.containerId = containerId;
            this.slotId = slotId;
            this.button = button;
            this.clickType = clickType;
        }

        public int getContainerId() {
            return containerId;
        }

        public int getSlotId() {
            return slotId;
        }

        public int getButton() {
            return button;
        }

        public ContainerInput getClickType() {
            return clickType;
        }
    }

}
