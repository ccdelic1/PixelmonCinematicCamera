package com.example.pixelmoncinematiccam.camera;

import com.example.pixelmoncinematiccam.config.CameraConfig;
import com.pixelmonmod.pixelmon.client.ClientProxy;
import com.pixelmonmod.pixelmon.client.camera.CameraEntity;
import com.pixelmonmod.pixelmon.client.gui.battles.ClientBattleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Overrides {@link ViewportEvent.ComputeFov} while the cinematic camera is the active render
 * view, so {@link BattlePhase}-driven FOV changes (command-selection zoom, impact spikes, the
 * battle-end widen) actually reach the screen (Blueprint 2.5).
 *
 * <p><b>Considerations C-4:</b> {@code ViewportEvent.ComputeFov} is fired on {@code
 * NeoForge.EVENT_BUS} — the GAME bus — not the mod bus. Registering on the mod's {@code
 * IEventBus} (as one might by habit, since {@code @Mod}'s constructor hands you a mod-bus {@code
 * IEventBus} for lifecycle events) would mean this listener silently never fires: no exception,
 * no log, FOV just never changes. Verified {@code ViewportEvent} and its {@code ComputeFov}
 * subclass directly against the NeoForge 21.1.172 sources before writing this — {@code
 * getFOV()}/{@code setFOV(double)} take/return {@code double}, not {@code float}.
 */
public final class CameraFovListener {

    private CameraFovListener() {
    }

    /** Registers this listener. Call once from the mod constructor. */
    public static void register() {
        NeoForge.EVENT_BUS.addListener(CameraFovListener::onComputeFov);
    }

    /**
     * Considerations M-10: only ever override FOV when our camera is actually the active render
     * view AND cinematic mode is enabled AND a battle is running. Every other case returns
     * without touching {@code event.setFOV()}, so vanilla and other mods' FOV modifiers (Sodium,
     * OptiFine, Iris, other camera mods) are left alone.
     *
     * <p>Deliberately does not reuse {@link CinematicCameraController#isActive()} here: that
     * method answers "is our engine installed on {@code ClientProxy.camera} at all", but this
     * listener needs the stricter "is {@code ClientProxy.camera} actually the entity Minecraft is
     * rendering through right now" — those differ whenever {@code BattlePerspectiveMode} is
     * {@code PLAYER}/{@code POKEMON} instead of {@code CAMERA}: our engine can still be fully
     * installed on {@code ClientProxy.camera} while the player is currently viewing through a
     * different entity entirely.
     */
    private static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!CameraConfig.ENABLED.getAsBoolean()) {
            return;
        }
        ClientBattleManager battleManager = ClientProxy.battleManager;
        if (battleManager == null || battleManager.battleEnded) {
            return;
        }

        Entity viewEntity = Minecraft.getInstance().getCameraEntity();
        if (!(viewEntity instanceof CameraEntity cam) || cam != ClientProxy.camera) {
            return;
        }
        // H-12: cam.getMovement() could still be PlayerControlledMovement/StareDownFaceCameraMovement
        // if CinematicCameraController hasn't installed our movement yet this tick, or the master
        // toggle just flipped off mid-battle.
        if (!(cam.getMovement() instanceof CinematicCameraMovement mov)) {
            return;
        }

        event.setFOV(mov.getCurrentFov());
    }
}
