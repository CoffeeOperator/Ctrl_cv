package com.example.addon.managers;

import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.game.GameJoinedEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Read-only view of what the SERVER thinks we are holding.
 * Answers "what is held?". It never swaps anything; that is the SwapManager's job.
 */
public class HoldingManager {
    private static final HoldingManager INSTANCE = new HoldingManager();
    private int slot = -1;

    private HoldingManager() {}

    public static void init() {
        MeteorClient.EVENT_BUS.subscribe(INSTANCE);
    }

    public static HoldingManager get() {
        return INSTANCE;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private void onSend(PacketEvent.Send event) {
        if (event.isCancelled()) return;
        if (event.packet instanceof ServerboundSetCarriedItemPacket p) slot = p.getSlot();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private void onReceive(PacketEvent.Receive event) {
        if (event.isCancelled()) return;
        if (event.packet instanceof ClientboundSetHeldSlotPacket p) slot = p.slot();
    }

    @EventHandler
    private void onJoin(GameJoinedEvent event) {
        slot = -1;
    }

    /** Called by the SwapManager right after it swaps, so we never depend on the packet event arriving in time. */
    void setSlot(int newSlot) {
        slot = newSlot;
    }

    public int getSlot() {
        if (mc.player == null) return -1;
        return slot == -1 ? mc.player.getInventory().getSelectedSlot() : slot;
    }

    public ItemStack getStack() {
        int s = getSlot();
        if (s < 0 || s > 8) return ItemStack.EMPTY;
        return mc.player.getInventory().getItem(s);
    }

    public boolean isHolding(Item item) {
        return getStack().is(item);
    }

    public boolean isHolding(Predicate<ItemStack> predicate) {
        return predicate.test(getStack());
    }

    public boolean isSynced() {
        return mc.player != null && getSlot() == mc.player.getInventory().getSelectedSlot();
    }
}
