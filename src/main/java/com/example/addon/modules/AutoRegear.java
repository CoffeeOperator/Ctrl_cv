package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public class AutoRegear extends Module {
    private enum State { FIND_CHEST, PLACE_CHEST, WAIT_PLACE, WAIT_CHEST, TAKE, PLACE, OPEN, WAIT_SHULKER }

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Integer> range = sg.add(new IntSetting.Builder()
        .name("range").defaultValue(4).range(1, 6).sliderMax(6).build());
    private final Setting<Integer> delay = sg.add(new IntSetting.Builder()
        .name("delay").description("Ticks between steps.").defaultValue(3).range(1, 20).sliderMax(10).build());
    private final Setting<Integer> timeout = sg.add(new IntSetting.Builder()
        .name("timeout").description("Max ticks before aborting.").defaultValue(200).range(40, 600).sliderMax(400).build());
    private final Setting<Integer> chestSlot = sg.add(new IntSetting.Builder()
        .name("chest-slot").description("Hotbar slot 1-9 for the ender chest, 0 keeps selected.")
        .defaultValue(0).range(0, 9).sliderMax(9).build());
    private final Setting<List<Item>> colors = sg.add(new ItemListSetting.Builder()
        .name("kit-colors").description("Shulker colors to grab.")
        .filter(i -> i instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock).build());
    private final Setting<List<String>> names = sg.add(new StringListSetting.Builder()
        .name("kit-names").description("Whitelisted kit name fragments.").build());
    private final Setting<String> loadModule = sg.add(new StringSetting.Builder()
        .name("load-module").description("Module that grabs items from the opened kit.").defaultValue("kit-loader").build());

    private State state;
    private int timer, age;
    private BlockPos chest, shulker;

    public AutoRegear() {
        super(AddonTemplate.CATEGORY, "auto-regear", "Grabs a kit from an ender chest, places it and opens it.");
    }

    @Override
    public void onActivate() {
        state = State.FIND_CHEST;
        timer = age = 0;
        chest = shulker = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (++age > timeout.get()) { error("Timed out."); toggle(); return; }
        if (timer-- > 0) return;
        timer = delay.get();

        switch (state) {
            case FIND_CHEST -> {
                chest = findChest();
                if (chest == null) { state = State.PLACE_CHEST; return; }
                interact(chest);
                state = State.WAIT_CHEST;
            }
            case PLACE_CHEST -> {
                FindItemResult ec = InvUtils.find(s -> s.is(Items.ENDER_CHEST), 0, 35);
                if (!ec.found()) { error("No ender chest in range or inventory."); toggle(); return; }
                if (!ec.isHotbar()) {
                    int target = chestSlot.get() == 0 ? mc.player.getInventory().getSelectedSlot() : chestSlot.get() - 1;
                    InvUtils.move().from(ec.slot()).toHotbar(target);
                    return;
                }
                BlockPos spot = findSpot();
                if (spot == null) { error("No place spot."); toggle(); return; }
                if (BlockUtils.place(spot, ec, 50)) {
                    chest = spot;
                    state = State.WAIT_PLACE;
                }
            }
            case WAIT_PLACE -> {
                if (!mc.level.getBlockState(chest).is(Blocks.ENDER_CHEST)) return;
                interact(chest);
                state = State.WAIT_CHEST;
            }
            case WAIT_CHEST -> {
                if (mc.player.containerMenu instanceof ChestMenu m && m.getRowCount() >= 3) state = State.TAKE;
            }
            case TAKE -> {
                if (!(mc.player.containerMenu instanceof ChestMenu m)) { state = State.FIND_CHEST; return; }
                for (int i = 0; i < m.getRowCount() * 9; i++) {
                    if (matches(m.getSlot(i).getItem())) {
                        InvUtils.shiftClick().slotId(i);
                        state = State.PLACE;
                        return;
                    }
                }
                mc.player.closeContainer();
                error("No matching kit in ender chest.");
                toggle();
            }
            case PLACE -> {
                if (mc.player.containerMenu != mc.player.inventoryMenu) { mc.player.closeContainer(); return; }
                FindItemResult kit = InvUtils.find(this::matches, 0, 35);
                if (!kit.found()) return;
                if (!kit.isHotbar()) {
                    InvUtils.move().from(kit.slot()).toHotbar(mc.player.getInventory().getSelectedSlot());
                    return;
                }
                BlockPos spot = findSpot();
                if (spot == null) { error("No place spot."); toggle(); return; }
                if (BlockUtils.place(spot, kit, 50)) {
                    shulker = spot;
                    state = State.OPEN;
                }
            }
            case OPEN -> {
                if (!(mc.level.getBlockState(shulker).getBlock() instanceof ShulkerBoxBlock)) return;
                interact(shulker);
                state = State.WAIT_SHULKER;
            }
            case WAIT_SHULKER -> {
                if (!(mc.player.containerMenu instanceof ShulkerBoxMenu)) return;
                Module load = Modules.get().get(loadModule.get());
                if (load == null) error("Load module '%s' not found.", loadModule.get());
                else if (!load.isActive()) load.toggle();
                toggle();
            }
        }
    }

    private boolean matches(ItemStack s) {
        if (!(s.getItem() instanceof BlockItem b) || !(b.getBlock() instanceof ShulkerBoxBlock)) return false;
        if (colors.get().isEmpty() && names.get().isEmpty()) return true;
        if (colors.get().contains(s.getItem())) return true;
        Component n = s.get(DataComponents.CUSTOM_NAME);
        if (n == null) return false;
        String t = n.getString().toLowerCase();
        return names.get().stream().anyMatch(x -> t.contains(x.toLowerCase()));
    }

    private BlockPos findChest() {
        BlockPos base = mc.player.blockPosition(), best = null;
        int r = range.get();
        double d = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-r, -r, -r), base.offset(r, r, r))) {
            if (!mc.level.getBlockState(p).is(Blocks.ENDER_CHEST)) continue;
            double s = mc.player.distanceToSqr(Vec3.atCenterOf(p));
            if (s < d && s <= r * r) { d = s; best = p.immutable(); }
        }
        return best;
    }

    private BlockPos findSpot() {
        BlockPos base = mc.player.blockPosition();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos p = base.offset(dx, 0, dz);
                if (p.equals(chest)) continue;
                if (BlockUtils.canPlace(p, true) && mc.level.getBlockState(p.above()).isAir()) return p;
            }
        }
        return null;
    }

    private void interact(BlockPos p) {
        Rotations.rotate(Rotations.getYaw(p), Rotations.getPitch(p), () -> {
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, false));
            mc.player.swing(InteractionHand.MAIN_HAND);
        });
    }
}
