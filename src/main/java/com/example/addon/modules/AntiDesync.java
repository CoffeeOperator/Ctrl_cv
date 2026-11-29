package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;

public class AntiDesync extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> interval = sg.add(new IntSetting.Builder()
        .name("interval").description("Ticks between forced resyncs. 0 disables.")
        .defaultValue(0).min(0).sliderMax(200).build());

    private final Setting<Boolean> fixStuck = sg.add(new BoolSetting.Builder()
        .name("fix-stuck-cursor").description("Fix an item stuck on the cursor with no screen open.")
        .defaultValue(true).build());

    private final Setting<Boolean> returnCursor = sg.add(new BoolSetting.Builder()
        .name("return-cursor").description("Drop the stuck item into an empty slot instead of only resyncing.")
        .defaultValue(true).visible(fixStuck::get).build());

    private final Setting<Integer> stuckTicks = sg.add(new IntSetting.Builder()
        .name("stuck-ticks").defaultValue(3).min(1).sliderMax(20)
        .visible(fixStuck::get).build());

    private final Setting<Integer> cooldown = sg.add(new IntSetting.Builder()
        .name("cooldown").description("Minimum ticks between fixes.")
        .defaultValue(10).min(1).sliderMax(40).build());

    private int timer, stuck, cd;

    public AntiDesync() {
        super(AddonTemplate.CATEGORY, "anti-desync", "Fixes inventory desync and stuck cursor items.");
    }

    @Override
    public void onActivate() {
        timer = stuck = cd = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.getConnection() == null) return;

        AbstractContainerMenu menu = mc.player.containerMenu;
        if (cd > 0) cd--;

        boolean ghost = fixStuck.get() && mc.mouseHandler.isMouseGrabbed() && !menu.getCarried().isEmpty();
        stuck = ghost ? stuck + 1 : 0;
        boolean periodic = interval.get() > 0 && ++timer >= interval.get();
        boolean cursor = stuck >= stuckTicks.get();

        if (cd > 0 || !(periodic || cursor)) return;

        int empty = cursor && returnCursor.get() && menu == mc.player.inventoryMenu ? emptySlot() : -1;
        if (empty != -1) InvUtils.click().slot(empty);
        else resync(menu);

        timer = stuck = 0;
        cd = cooldown.get();
    }

    private int emptySlot() {
        var inv = mc.player.getInventory();
        for (int i = 9; i < 36; i++) if (inv.getItem(i).isEmpty()) return i;
        for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) return i;
        return -1;
    }

    private void resync(AbstractContainerMenu menu) {
        mc.getConnection().send(new ServerboundContainerClickPacket(
            menu.containerId, menu.getStateId() - 1, (short) -1, (byte) 0,
            ContainerInput.PICKUP, new Int2ObjectOpenHashMap<>(), HashedStack.EMPTY));
    }
}
