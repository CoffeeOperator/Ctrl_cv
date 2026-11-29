// modules/CtrlCfgManager.java
package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.nbt.CompoundTag;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.stream.Stream;

public class CtrlCfgManager extends Module {
    public enum Action { Save, Load, Delete }

    private static final Path DIR = MeteorClient.FOLDER.toPath().resolve("ctrl configs");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final SettingGroup sg = settings.getDefaultGroup();
    private final Setting<Action> action = sg.add(new EnumSetting.Builder<Action>()
        .name("action").description("Action to run when enabled.").defaultValue(Action.Save).build());
    private final Setting<String> name = sg.add(new StringSetting.Builder()
        .name("config-name").description("Config file name.").defaultValue("default").build());

    public CtrlCfgManager() {
        super(AddonTemplate.CATEGORY, "ctrl-cfg-manager", "Save and load JSON configs. Also use .cfg in chat.");
    }

    @Override
    public void onActivate() {
        String n = clean(name.get());
        try {
            switch (action.get()) {
                case Save -> { save(n); info("Saved %s.", n); }
                case Load -> { if (load(n)) info("Loaded %s.", n); else error("No config named %s.", n); }
                case Delete -> { if (delete(n)) info("Deleted %s.", n); else error("No config named %s.", n); }
            }
        } catch (Exception e) {
            error("Failed: %s", e.getMessage());
        }
        toggle();
    }

    public static String clean(String s) { return s.replaceAll("[^a-zA-Z0-9_-]", ""); }

    public static Path file(String n) { return DIR.resolve(clean(n) + ".json"); }

    public static void save(String n) throws IOException {
        JsonObject root = new JsonObject();
        for (Module m : Modules.get().getAll()) {
            if (m instanceof CtrlCfgManager) continue;
            root.add(m.name, CompoundTag.CODEC.encodeStart(JsonOps.INSTANCE, m.toTag()).getOrThrow());
        }
        Files.createDirectories(DIR);
        Files.writeString(file(n), GSON.toJson(root));
    }

    public static boolean load(String n) throws IOException {
        Path f = file(n);
        if (!Files.exists(f)) return false;
        JsonObject root = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
        for (Module m : Modules.get().getAll()) {
            if (m instanceof CtrlCfgManager) continue;
            JsonElement e = root.get(m.name);
            if (e != null) m.fromTag(CompoundTag.CODEC.parse(JsonOps.INSTANCE, e).getOrThrow());
        }
        return true;
    }

    public static boolean delete(String n) throws IOException { return Files.deleteIfExists(file(n)); }

    public static List<String> names() {
        try (Stream<Path> s = Files.list(DIR)) {
            return s.map(p -> p.getFileName().toString()).filter(x -> x.endsWith(".json"))
                .map(x -> x.substring(0, x.length() - 5)).sorted().toList();
        } catch (IOException e) { return List.of(); }
    }
}
