package com.example.addon.managers;

import com.example.addon.events.ClientEvents.FireworkRocketTickEvent;
import com.example.addon.mixin.ClientInputAccessor;
import com.example.addon.events.ClientEvents.InventoryClickEvent;
import com.example.addon.events.ClientEvents.LivingEntityAiStepEvent;
import com.example.addon.events.ClientEvents.LivingEntityRotationEvent;
import com.example.addon.events.ClientEvents.LocalPlayerPreTickEvent;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.events.SendPositionEvent;
import com.example.addon.mixin.LocalPlayerAccessor;
import com.example.addon.modules.AntiCheat;
import com.example.addon.util.MovementDirection;
import com.example.addon.util.MovementInputProcessor;
import com.example.addon.util.RotationRequest;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Queue;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public final class RotationManager {
    private static RotationManager instance;
    private static AntiCheat antiCheat;
    private static Frustum frustum;

    // Render rotation state (for a player-renderer hook; nothing reads it until you add one)
    private float yaw;
    private float pitch;
    private float bodyYaw;
    private float previousPitch;
    private float previousBodyYaw;
    private float previousHeadYaw;
    private float headYaw;
    private float[] lastRotations;
    private int lastRotationTick;
    private int rotationHoldTicks;

    private final MovementInputProcessor movementInput = new MovementInputProcessor();
    private final Queue<Runnable> deferredActions = new ArrayDeque<>();
    private boolean collectingActions;
    private boolean executingAction;
    private RotationRequest request;
    private boolean forcedOverride;
    private float movementYaw;
    private boolean requestedYawForMovement;

    private RotationManager() {
    }

    /** Call once from your addon's onInitialize, after registerLambdaFactory. */
    public static void init() {
        if (instance != null) return;
        instance = new RotationManager();
        MeteorClient.EVENT_BUS.subscribe(instance);
    }

    public static RotationManager get() {
        return instance;
    }

    private static AntiCheat antiCheat() {
        if (antiCheat == null) antiCheat = Modules.get().get(AntiCheat.class);
        return antiCheat;
    }

    public static boolean is2b2tMode() {
        AntiCheat module = antiCheat();
        return module != null && module.is2b2tEnabled();
    }

    public static boolean isMovementSyncEnabled() {
        AntiCheat module = antiCheat();
        return module != null && module.isMovementSyncEnabled();
    }

    public static boolean isSilentRotationMode() {
        AntiCheat module = antiCheat();
        return module != null && module.isSilentRotations();
    }

    private boolean shouldOverrideRotation() {
        return request != null && (isMovementSyncEnabled() || forcedOverride);
    }

    // ------------------------------------------------------------------
    // Getters
    // ------------------------------------------------------------------

    public float getYaw() {
        return yaw;
    }

    public float getPitch() {
        return pitch;
    }

    public float getHeadYaw() {
        return headYaw;
    }

    public float getPreviousHeadYaw() {
        return previousHeadYaw;
    }

    public float getBodyYaw() {
        return bodyYaw;
    }

    public float getPreviousBodyYaw() {
        return previousBodyYaw;
    }

    public float getPreviousPitch() {
        return previousPitch;
    }

    public RotationRequest getRequest() {
        return request;
    }

    public boolean isExecutingAction() {
        return executingAction;
    }

    public boolean isRequestedYawUsedForMovement() {
        return requestedYawForMovement;
    }

    public void forceRotationOverride() {
        forcedOverride = true;
    }

    public void useRequestedYawForPriority(int priority) {
        if (request != null && request.priority() != priority) return;

        requestedYawForMovement = true;
    }

    // ------------------------------------------------------------------
    // Action deferral
    // ------------------------------------------------------------------

    public void executeAction(Runnable action) {
        boolean alreadyExecuting = executingAction;
        executingAction = true;
        try {
            action.run();
        } finally {
            executingAction = alreadyExecuting;
        }
    }

    private void runDeferredActions() {
        for (int index = 0; !deferredActions.isEmpty() && index < 500; index++) {
            Runnable action = deferredActions.poll();
            if (action != null) executeAction(action);
        }
        deferredActions.clear();
    }

    private void collectRotationRequests() {
        collectingActions = true;
        try {
            MeteorClient.EVENT_BUS.post(new RotationRequestEvent());
        } finally {
            collectingActions = false;
        }

        if (request == null) runDeferredActions();
    }

    private static void sendPacket(Packet<?> packet) {
        if (mc.getConnection() != null) mc.getConnection().send(packet);
    }

    // ------------------------------------------------------------------
    // Requests
    // ------------------------------------------------------------------

    /** Returns false if a higher priority request is already active. */
    public boolean requestRotation(RotationRequest incoming) {
        if (request != null && request.priority() > incoming.priority()) return false;

        request = incoming;
        requestedYawForMovement = false;
        return true;
    }

    public boolean requestRotation(float[] angles, int priority) {
        return requestRotation(angles, priority, false);
    }

    public boolean requestRotation(Float yaw, Float pitch, int priority, boolean force) {
        RotationRequest current = getRequest();

        float fallbackYaw = current != null ? current.angles()[0] : mc.player.getYRot();
        float fallbackPitch = current != null ? current.angles()[1] : mc.player.getXRot();

        float[] angles = new float[]{
            yaw != null ? yaw : fallbackYaw,
            pitch != null ? pitch : fallbackPitch
        };

        return requestRotation(angles, priority, force);
    }

    /**
     * Returns true if the rotation will be in place before the caller's action goes out.
     * Returns false if it was rejected: a container screen is open in 2b2t mode, a higher priority
     * request is active, or Silent mode was used outside a RotationRequestEvent. Callers should
     * skip their action when this returns false.
     */
    public boolean requestRotation(float[] angles, int priority, boolean force) {
        if (is2b2tMode() && mc.gui.screen() instanceof AbstractContainerScreen && !force) return false;

        if (!isSilentRotationMode() || force) {
            return requestRotation(new RotationRequest(angles, priority));
        }

        // Silent: send this rotation right away as its own packet
        if (!collectingActions) return false;

        updateRenderRotations(angles);

        float[] packetAngles = unwrapYaw(angles);
        LocalPlayer player = mc.player;

        sendPacket(new ServerboundMovePlayerPacket.PosRot(
            player.getX(), player.getY(), player.getZ(),
            packetAngles[0], packetAngles[1],
            player.onGround(), player.horizontalCollision
        ));

        return true;
    }

    /** Sends everything queued so far, in order. Only call between rotations in Silent mode. */
    public void flushActions() {
        runDeferredActions();
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST)
    private void onTickPre(TickEvent.Pre event) {
        request = null;
        forcedOverride = false;
        requestedYawForMovement = false;
    }

    @EventHandler
    private void onLocalPlayerPreTick(LocalPlayerPreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        if (isMovementSyncEnabled()) {
            runDeferredActions();
            collectRotationRequests();
        }
    }

    @EventHandler
    private void onSendPosition(SendPositionEvent event) {
        if (event.getStage() == SendPositionEvent.Stage.POST) {
            // Flush in every mode: with movement sync the actions were queued at the start of the
            // tick and must go out right after this tick's rotation packet
            runDeferredActions();
            return;
        }

        if (rotationHoldTicks > 0 && lastRotations != null) {
            updateRenderRotations(lastRotations);
            rotationHoldTicks--;
        }

        if (!isMovementSyncEnabled()) collectRotationRequests();

        if (request != null) {
            event.setRotation(unwrapYaw(request.angles()));
        }
    }

    @EventHandler
    private void onLivingEntityRotation(LivingEntityRotationEvent event) {
        if (!shouldOverrideRotation()) return;

        movementYaw = Mth.wrapDegrees(event.getYaw());
        event.cancel();

        float[] angles = request.angles();
        event.setYaw(angles[0]);
        event.setPitch(angles[1]);
    }

    @EventHandler
    private void onLivingEntityAiStep(LivingEntityAiStepEvent event) {
        if (request == null) return;
        if (mc.player == null || mc.level == null || forcedOverride || !isMovementSyncEnabled()) return;

        float[] angles = request.angles();

        float correctedMovementYaw = MovementInputProcessor.getMovementYaw(movementYaw);
        if (isRequestedYawUsedForMovement()) correctedMovementYaw = angles[0];

        ClientInput input = mc.player.input;
        ClientInputAccessor inputAccessor = (ClientInputAccessor) input;
        float rotationYaw = angles[0];

        MovementDirection direction = movementInput.getRelativeDirection(correctedMovementYaw, rotationYaw);
        Vec2 currentMoveVector = input.getMoveVector();
        Vec2 previousMoveVector = new Vec2(currentMoveVector.x, currentMoveVector.y);

        if (MovementInputProcessor.isLocalPlayerMoving()) {
            Vec2 directionVector = new Vec2(direction.getSidewaysInput(), direction.getForwardInput());
            inputAccessor.addon$setMoveVector(movementInput.normalizeInput(directionVector));
            input.keyPresses = direction.createInput(input.keyPresses);
        }

        movementInput.applyInputPreservingBobbing();
        inputAccessor.addon$setMoveVector(previousMoveVector);

        if (mc.player.zza <= 0.0F) mc.player.setSprinting(false);
    }

    @EventHandler
    private void onFireworkTick(FireworkRocketTickEvent event) {
        if (!shouldOverrideRotation()) return;

        float[] angles = request.angles();
        if (event.getYaw() == angles[0] && event.getPitch() == angles[1]) return;

        event.setYaw(angles[0]);
        event.setPitch(angles[1]);
    }

    @EventHandler
    private void onInventoryClick(InventoryClickEvent event) {
        if (!collectingActions) return;
        if (event.isCancelled() || executingAction) return;

        deferredActions.add(() -> replayInventoryClick(event));
        event.cancel();
    }

    private static void replayInventoryClick(InventoryClickEvent event) {
        MultiPlayerGameMode gameMode = mc.gameMode;
        if (gameMode == null || mc.player == null) return;

        gameMode.handleContainerInput(
            event.getContainerId(), event.getSlotId(), event.getButton(), event.getClickType(), mc.player
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    private void onPacketSend(PacketEvent.Send event) {
        if (!collectingActions || executingAction || event.isCancelled()) return;

        Packet<?> packet = event.packet;

        if (packet instanceof ServerboundMovePlayerPacket move) {
            // Send it now, tell the player what the server last saw, flush everything queued
            // before it, and cancel the original last (Meteor may reuse the event object)
            executeAction(() -> sendPacket(packet));

            if (move.hasRotation()) {
                LocalPlayerAccessor accessor = (LocalPlayerAccessor) mc.player;
                accessor.addon$setYRotLast(move.getYRot(0.0F));
                accessor.addon$setXRotLast(move.getXRot(0.0F));
            }

            runDeferredActions();
            event.cancel();
            return;
        }

        deferredActions.add(() -> sendPacket(packet));
        event.cancel();
    }

    // ------------------------------------------------------------------
    // Render rotations
    // ------------------------------------------------------------------

    public void updateRenderRotations(float[] angles) {
        setRenderRotations(angles, 0);
    }

    public void setRenderRotations(float[] angles, int holdTicks) {
        lastRotationTick = mc.player.tickCount;
        previousPitch = pitch;
        previousBodyYaw = bodyYaw;
        bodyYaw = calculateBodyYaw(angles[0], previousBodyYaw);
        previousHeadYaw = headYaw;
        headYaw = angles[0];
        yaw = angles[0];
        pitch = angles[1];
        lastRotations = angles;
        if (holdTicks > 0) rotationHoldTicks = holdTicks;
    }

    public void updateRenderRotationsIfNeeded(float yaw, float pitch) {
        if (mc.player.tickCount != lastRotationTick) {
            updateRenderRotations(new float[]{yaw, pitch});
        }
    }

    private float calculateBodyYaw(float yaw, float previousBodyYaw) {
        LocalPlayer player = mc.player;

        if (player.isPassenger()) return yaw;

        float bodyYaw = previousBodyYaw;

        double deltaX = player.getX() - player.xo;
        double deltaZ = player.getZ() - player.zo;

        if (deltaX * deltaX + deltaZ * deltaZ > 0.002500000176951289D) {
            float movementHeading = (float) Mth.atan2(deltaZ, deltaX) * 57.295776F - 90.0F;
            float absoluteDifference = Mth.abs(Mth.wrapDegrees(yaw) - movementHeading);

            bodyYaw = movementHeading;
            if (absoluteDifference > 95.0F && absoluteDifference < 265.0F) {
                bodyYaw = movementHeading - 180.0F;
            }
        }

        if (player.attackAnim > 0.0F) bodyYaw = yaw;

        float wrappedBodyDelta = Mth.wrapDegrees(bodyYaw - previousBodyYaw);
        bodyYaw = previousBodyYaw + wrappedBodyDelta * 0.3F;

        float wrappedHeadDelta = Mth.clamp(Mth.wrapDegrees(yaw - bodyYaw), -75.0F, 75.0F);
        bodyYaw = yaw - wrappedHeadDelta;

        if (wrappedHeadDelta * wrappedHeadDelta > 2500.0F) {
            bodyYaw += wrappedHeadDelta * 0.2F;
        }

        return bodyYaw;
    }

    // ------------------------------------------------------------------
    // Rotation math
    // ------------------------------------------------------------------

    public static float[] calculateRotations(Vec3 from, Vec3 to) {
        double deltaX = to.x - from.x;
        double deltaY = to.y - from.y;
        double deltaZ = to.z - from.z;
        double horizontalDistance = Math.sqrt(deltaX * deltaX + deltaZ * deltaZ);

        float yaw = (float) Mth.wrapDegrees(Math.toDegrees(Math.atan2(deltaZ, deltaX)) - 90.0D);
        float pitch = (float) Mth.wrapDegrees(Math.toDegrees(Math.atan2(-deltaY, horizontalDistance)));

        return new float[]{yaw, pitch};
    }

    public static float[] getRotationsToPosition(Vec3 position) {
        LocalPlayer player = mc.player;
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);

        return calculateRotations(player.getEyePosition(partialTick), position);
    }

    public static float[] getRotationsToBlock(BlockPos position) {
        return getRotationsToPosition(new Vec3(
            position.getX() + 0.5D,
            position.getY() + 0.5D,
            position.getZ() + 0.5D
        ));
    }

    public static float[] getRotationsToEntity(Entity entity) {
        Vec3 eye = mc.player.getEyePosition();
        AABB bounds = entity.getBoundingBox();

        Vec3 closest = new Vec3(
            Mth.clamp(eye.x, bounds.minX, bounds.maxX),
            Mth.clamp(eye.y, bounds.minY, bounds.maxY),
            Mth.clamp(eye.z, bounds.minZ, bounds.maxZ)
        );

        return getRotationsToPosition(closest);
    }

    public static float[] getRotationsToFace(Vec3 position, Direction face) {
        LocalPlayer player = mc.player;
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);

        Vec3 eyePosition = player.getEyePosition(partialTick);
        Vec3 target = face == null ? position : position.relative(face, 0.5D);

        return calculateRotations(eyePosition, target);
    }

    public static float[] unwrapYaw(float[] angles) {
        float reference = ((LocalPlayerAccessor) mc.player).addon$getYRotLast();
        float difference = Mth.wrapDegrees(angles[0] - reference);

        return new float[]{reference + difference, angles[1]};
    }

    public static float[] addYawJitter(float[] angles) {
        float offset = AntiCheat.ROTATION_JITTER_STEP * (mc.player.tickCount % 6);

        return new float[]{Mth.wrapDegrees(angles[0] + offset), angles[1]};
    }

    public static int getYawSector(float yaw) {
        return Mth.floor(yaw * 8.0F / 360.0F + 0.5D) & 7;
    }

    // ------------------------------------------------------------------
    // Visibility (needs a hook that calls setFrustum; returns true until then)
    // ------------------------------------------------------------------

    public static void setFrustum(Frustum sourceFrustum) {
        frustum = new Frustum(sourceFrustum);
    }

    public static boolean isVisible(AABB bounds) {
        return frustum == null || frustum.isVisible(bounds);
    }

    public static boolean isPositionVisible(Vec3 position) {
        return isVisible(new AABB(BlockPos.containing(position)));
    }
}
