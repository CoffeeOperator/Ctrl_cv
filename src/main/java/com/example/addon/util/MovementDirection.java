package com.example.addon.util;

import net.minecraft.world.entity.player.Input;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public enum MovementDirection {
    FORWARD(1.0F, 0.0F),
    FORWARD_RIGHT(1.0F, 1.0F),
    RIGHT(0.0F, 1.0F),
    BACKWARD_RIGHT(-1.0F, 1.0F),
    BACKWARD(-1.0F, 0.0F),
    BACKWARD_LEFT(-1.0F, -1.0F),
    LEFT(0.0F, -1.0F),
    FORWARD_LEFT(1.0F, -1.0F);

    private final float forwardInput;
    private final float sidewaysInput;

    MovementDirection(float forwardInput, float sidewaysInput) {
        this.forwardInput = forwardInput;
        this.sidewaysInput = sidewaysInput;
    }

    public float getForwardInput() {
        return forwardInput;
    }

    public float getSidewaysInput() {
        return sidewaysInput;
    }

    public Input createInput(Input input) {
        return new Input(
            forwardInput > 0.0F,
            forwardInput < 0.0F,
            sidewaysInput > 0.0F,
            sidewaysInput < 0.0F,
            input.jump(),
            input.shift(),
            mc.player.isSprinting() && forwardInput > 0.0F
        );
    }
}
