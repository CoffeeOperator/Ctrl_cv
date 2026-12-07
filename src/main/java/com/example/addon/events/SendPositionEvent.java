package com.example.addon.events;

public class SendPositionEvent {
    public enum Stage { PRE, POST }

    private final Stage stage;
    private float[] rotation;

    public SendPositionEvent(Stage stage) {
        this.stage = stage;
    }

    public Stage getStage() {
        return stage;
    }

    public void setRotation(float[] rotation) {
        this.rotation = rotation;
    }

    public float[] getRotation() {
        return rotation;
    }

    public boolean hasRotation() {
        return rotation != null;
    }
}
