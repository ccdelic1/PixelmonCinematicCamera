package com.example.pixelmoncinematiccam;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

import com.example.pixelmoncinematiccam.camera.CameraFovListener;
import com.example.pixelmoncinematiccam.camera.CinematicCameraController;
import com.example.pixelmoncinematiccam.config.CameraConfig;
import com.example.pixelmoncinematiccam.network.BattleImpactListener;
import com.example.pixelmoncinematiccam.network.NetworkSetup;

/**
 * Entry point for Pixelmon: Cinematic Camera — replaces Pixelmon's player-controlled battle
 * camera with an automated cinematic battle camera engine (see /Blueprint for the full design).
 *
 * <p>The {@code @Mod} id must match {@link #MOD_ID}, {@code mod_id} in {@code gradle.properties},
 * and the {@code modId} in {@code src/main/resources/META-INF/neoforge.mods.toml}.
 */
@Mod("pixelmoncinematiccam")
public class PixelmonCinematicCamMod {

    /** Must match the {@code @Mod} value above and {@code modId} in {@code neoforge.mods.toml}. */
    public static final String MOD_ID = "pixelmoncinematiccam";

    private static final Logger LOGGER = LogManager.getLogger();

    public PixelmonCinematicCamMod(IEventBus modEventBus, ModContainer container) {
        LOGGER.info("[Pixelmon: Cinematic Camera] Mod constructor called");
        modEventBus.addListener(this::commonSetup);

        // Wiring for Feature #5 (Cinematic Battle Camera Engine). See /Blueprint and the
        // referenced classes for the Considerations-doc issue IDs each addresses.
        //
        // 1. Client config (Considerations M-4) — must be registered before anything reads it.
        //    Verified against the real NeoForge 21.1.172 classpath: registration is
        //    ModContainer#registerConfig(ModConfig.Type, ModConfigSpec, String), NOT the
        //    ModLoadingContext.get().registerConfig(...) static helper some older
        //    NeoForge/Forge examples use — that method does not exist on this version's
        //    ModLoadingContext (confirmed by a failed compile against it before writing this).
        CameraConfig.register(container);

        // 2. Main per-tick orchestrator (Considerations M-3: GAME bus, LOWEST priority — its
        //    register() method internally uses NeoForge.EVENT_BUS, not modEventBus; verified
        //    against the real NeoForge 21.1.172 bus API before writing CinematicCameraController).
        //    Genuinely wired, not pseudocode — CinematicCameraController and everything it
        //    depends on (TargetHandler, DynamicDirector, CinematicCameraMovement, CameraConfig,
        //    BattlePhase, ImpactType) are all real.
        CinematicCameraController.register();

        // 3. FOV override (Considerations C-4: MUST be the GAME bus, not modEventBus — see
        //    CameraFovListener.java for why; its register() method internally uses NeoForge.EVENT_BUS).
        //    Genuinely wired — CameraFovListener depends only on CameraConfig,
        //    CinematicCameraMovement, and CinematicCameraController, all real.
        CameraFovListener.register();

        // 4. Networking (Blueprint 3.3 Option C / Considerations M-2) — payload registration is a
        //    MOD-bus concern, register on modEventBus like any other RegisterPayloadHandlersEvent
        //    listener. Genuinely wired — verified the real PayloadRegistrar/RegisterPayloadHandlersEvent
        //    API before writing CameraImpactPacket (see that class's javadoc for a real mistake the
        //    original pseudocode made here: registrar() takes a version string, not a mod id).
        modEventBus.addListener(NetworkSetup::onRegisterPayloadHandlers);

        // 5. Server-side impact detection (Considerations M-2, registered directly on
        //    Pixelmon.EVENT_BUS — no mixin required, see network/BattleImpactListener.java).
        //    Only meaningful on a logical server / integrated server; safe to call unconditionally
        //    since Pixelmon.EVENT_BUS.addListener() is itself side-agnostic. Genuinely wired.
        BattleImpactListener.register();

        // NOTE: Mixins (mixin/ClientBattleManagerMixin.java, mixin/CameraEntityMixin.java,
        // mixin/UpdateTurnPacketMixin.java) need NO explicit registration call here — they are
        // wired declaratively via pixelmoncinematiccam.mixins.json, referenced from
        // src/main/resources/META-INF/neoforge.mods.toml's [[mixins]] block.
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        LOGGER.info("[Pixelmon: Cinematic Camera] Common setup complete");
    }
}
