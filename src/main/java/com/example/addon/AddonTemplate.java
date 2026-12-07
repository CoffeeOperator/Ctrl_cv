package com.example.addon;

import com.example.addon.commands.CommandExample;
import com.example.addon.managers.HoldingManager;
import com.example.addon.managers.MovementPredictionManager;
import com.example.addon.managers.RotationManager;
import com.example.addon.modules.AntiCheat;
import com.example.addon.commands.CfgCommand;
import com.example.addon.hud.HudExample;
import com.example.addon.hud.SoundCloudHud;
import com.example.addon.modules.*;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.addons.GithubRepo;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.commands.Commands;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudGroup;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;
import com.example.addon.modules.LadderAntiPhase;
import com.example.addon.modules.SpeedMinev1;
import com.example.addon.modules.AutoMine;
public class AddonTemplate extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();

    // Updated: Changes your ClickGUI module tab name directly to your project name
    public static final Category CATEGORY = new Category("Ctrl_cv");
    public static final HudGroup HUD_GROUP = new HudGroup("CTRL Hud");
    @Override
    public void onInitialize() {
        LOG.info("Initializing Ctrl_cv Addon Framework");
        RotationManager.init();
        HoldingManager.init();
        MovementPredictionManager.init();

        Modules.get().add(new HoleSnap());
        Modules.get().add(new FastLatency());
        Modules.get().add(new SydneyAspectRatio());
        Modules.get().add(new TickShift());
        Modules.get().add(new FOVModifier());
        Modules.get().add(new ViewModel());
        Modules.get().add(new NoRotatePlus());
        Modules.get().add(new MioPhase());
        Modules.get().add(new HorseFly());
        Modules.get().add(new AutoTotPlus());
        Modules.get().add(new SpeedMinev1());
        Modules.get().add(new AutoMine());
        Modules.get().add(new FeetPlace());
        Modules.get().add(new SwordGap());
        Modules.get().add(new PistonCrystal());
        Modules.get().add(new HolePush());
        Modules.get().add(new HeadBomber());
        Modules.get().add(new LadderAntiPhase());
        Modules.get().add(new GlobalColor());
        Modules.get().add(new KillSay());
        Modules.get().add(new Blocker());
        Modules.get().add(new AutoCrystal());
        Modules.get().add(new AntiDesync());
        Modules.get().add(new AutoRegear());
        Modules.get().add(new PacketRateLimit());
        Modules.get().add(new AutoElytra());
        Modules.get().add(new AutoWaspPlus());
        Modules.get().add(new BetterAmbience());
        //Modules.get().add(new HeldItemESP());
        Modules.get().add(new Skybox());
        Modules.get().add(new KillEffects());
        Modules.get().add(new SmarterStepPlus());
        Modules.get().add(new AutoPotPlus());
        Modules.get().add(new AuraPlus());
        Modules.get().add(new AutoExpPlus());
        Modules.get().add(new SoundCloudPlayer());
        Modules.get().add(new FastStash());
        Modules.get().add(new BetterChams());
        Modules.get().add(new ChorusPlus());
        Modules.get().add(new FakePlayerPlus());
        Modules.get().add(new NoInteractPlus());
        Modules.get().add(new ChatTranslator());
        Modules.get().add(new HitParticles());
        Modules.get().add(new AutoTrapPlus());
        Modules.get().add(new WorldTweaks());
        Modules.get().add(new Animations());
        Modules.get().add(new BreakIndicators());
        Modules.get().add(new BetterNameTags());
        Modules.get().add(new AutoRespawn());
        Modules.get().add(new AntiTrap());
        Modules.get().add(new TpsSync());
        Modules.get().add(new AntiCheat());
        Modules.get().add(new VelocityModule());
        Modules.get().add(new WebAura());
        Modules.get().add(new Pusher());
        Modules.get().add(new TrapEscape());



        Commands.add(new CfgCommand());
        Commands.add(new CommandExample());


        // HUD
        Hud.get().register(HudExample.INFO);
        Hud.get().register(SoundCloudHud.INFO);
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.example.addon";
    }

    @Override
    public GithubRepo getRepo() {
        // Points natively back to your setup repository tree structures
        return new GithubRepo("MeteorDevelopment", "meteor-addon-template");
    }
}
