package com.example.addon.managers;

import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Does the swapping. Answers "how do I get this item into my hand, do something, and put things back?".
 * It tells the HoldingManager what it did, so the HoldingManager never has to guess.
 *
 * Two ways to use it:
 *  - run(item, mode, action): swap, run the action, restore. Good for one action.
 *  - begin(item, mode) ... many actions ... end(): swap ONCE, do everything, restore ONCE.
 *    Good for modules that place several blocks per tick (fewer slot packets = fewer setbacks).
 *
 * Don't nest run() inside an open begin()/end() session.
 * No init() needed: it doesn't listen to any events.
 */
public class SwapManager {
    private static final SwapManager INSTANCE = new SwapManager();

    public enum Mode {
        /** Swap to the item and stay on it. */
        Normal,
        /** Swap to the item (client + server), act, swap back (same tick). */
        Silent,
        /** Swap on the SERVER only by packet; your client keeps its selected slot. Restored by end(). */
        Packet
    }

    // Pending restore state for an open begin() session
    private boolean active;
    private boolean restoreHotbar;
    private boolean restorePacket;
    private boolean restoreInventory;
    private int previousSlot = -1;
    private int inventorySlot = -1;

    private SwapManager() {}

    public static SwapManager get() {
        return INSTANCE;
    }

    /** True while something is swapped in and waiting to be restored by end(). */
    public boolean isActive() {
        return active;
    }

    /**
     * Gets the item into use. Safe to call repeatedly in one session: it only swaps once.
     * Returns true when the item is usable right now (already in hand, offhand, or swapped in).
     * Returns false when the swap wasn't possible; the caller must not act.
     */
    public boolean begin(FindItemResult item, Mode mode) {
        if (active) return true;
        if (mc.player == null || mc.gameMode == null || item == null || !item.found()) return false;

        // Offhand: nothing to swap
        if (item.isOffhand()) return true;

        int selected = mc.player.getInventory().getSelectedSlot();

        // Already in hand: nothing to swap
        if (item.isHotbar() && item.slot() == selected) return true;

        // Hotbar item
        if (item.isHotbar()) {
            // Packet swap: only the server changes slot, the client's selected slot stays put
            if (mode == Mode.Packet) {
                mc.player.connection.send(new ServerboundSetCarriedItemPacket(item.slot()));
                HoldingManager.get().setSlot(item.slot());

                restorePacket = true;
                previousSlot = selected;
                active = true;
                return true;
            }

            boolean silent = mode == Mode.Silent;

            if (!InvUtils.swap(item.slot(), silent)) return false;
            HoldingManager.get().setSlot(item.slot());

            if (silent) {
                restoreHotbar = true;
                previousSlot = selected;
                active = true;
            }
            return true;
        }

        // Inventory item: swap into the selected hotbar slot, restore in end().
        // The server must agree which slot is selected, or the action would use the wrong item.
        if (!HoldingManager.get().isSynced()) return false;

        InvUtils.quickSwap().fromId(selected).to(item.slot());
        restoreInventory = true;
        previousSlot = selected;
        inventorySlot = item.slot();
        active = true;
        return true;
    }

    /** Restores whatever begin() swapped. Does nothing if nothing is pending. */
    public void end() {
        if (!active) return;

        try {
            if (restoreHotbar) {
                InvUtils.swapBack();
                HoldingManager.get().setSlot(previousSlot);
            }
            if (restorePacket && mc.player != null) {
                mc.player.connection.send(new ServerboundSetCarriedItemPacket(previousSlot));
                HoldingManager.get().setSlot(previousSlot);
            }
            if (restoreInventory && mc.player != null) {
                InvUtils.quickSwap().fromId(previousSlot).to(inventorySlot);
            }
        } finally {
            active = false;
            restoreHotbar = false;
            restorePacket = false;
            restoreInventory = false;
            previousSlot = -1;
            inventorySlot = -1;
        }
    }

    /**
     * Swap, run the action while the item is held, restore.
     *
     * @return true if the action ran, false if the swap was not possible (the action did not run)
     */
    public boolean run(FindItemResult item, Mode mode, Runnable action) {
        if (!begin(item, mode)) return false;

        try {
            action.run();
        } finally {
            end();
        }
        return true;
    }

    /**
     * One-shot packet swap that does NOT use the begin()/end() session, so it is safe to call
     * while another module (e.g. FeetPlace) has a swap open. It swaps the server from whatever
     * it currently holds to `slot`, runs the action, and puts the server back on what it held
     * before (not necessarily the client's selected slot).
     *
     * @return true if the action ran, false if the slot was invalid (the action did not run)
     */
    public boolean runPacket(int slot, Runnable action) {
        if (mc.player == null || slot < 0 || slot > 8) return false;

        int current = HoldingManager.get().getSlot();
        if (current == slot) {
            action.run();
            return true;
        }

        mc.player.connection.send(new ServerboundSetCarriedItemPacket(slot));
        HoldingManager.get().setSlot(slot);

        try {
            action.run();
        } finally {
            if (mc.player != null) mc.player.connection.send(new ServerboundSetCarriedItemPacket(current));
            HoldingManager.get().setSlot(current);
        }
        return true;
    }

    /**
     * Plain client+server swap that stays until you call swapBack().
     * remember = true lets swapBack() return to the slot you were on.
     * Keeps the HoldingManager in sync; no begin()/end() session involved.
     */
    public boolean swap(int slot, boolean remember) {
        if (mc.player == null || !InvUtils.swap(slot, remember)) return false;
        HoldingManager.get().setSlot(slot);
        return true;
    }

    /** Returns to the slot remembered by swap(slot, true). Safe to call when nothing was swapped. */
    public void swapBack() {
        if (mc.player == null) return;
        InvUtils.swapBack();
        HoldingManager.get().setSlot(mc.player.getInventory().getSelectedSlot());
    }

    /** Shortcut: silent swap. */
    public boolean runSilent(FindItemResult item, Runnable action) {
        return run(item, Mode.Silent, action);
    }
}
