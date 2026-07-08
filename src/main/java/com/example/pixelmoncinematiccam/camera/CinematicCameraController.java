package com.example.pixelmoncinematiccam.camera;

import java.util.UUID;

import javax.annotation.Nullable;

import com.example.pixelmoncinematiccam.camera.target.TargetHandler;
import com.example.pixelmoncinematiccam.config.CameraConfig;
import com.pixelmonmod.pixelmon.client.ClientProxy;
import com.pixelmonmod.pixelmon.client.camera.CameraEntity;
import com.pixelmonmod.pixelmon.client.camera.target.CameraTargetLocation;
import com.pixelmonmod.pixelmon.client.gui.battles.ClientBattleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Top-level orchestrator. Replaces the Blueprint's {@code CinematicCameraScreen} (Blueprint 3.1)
 * entirely — see Considerations M-6, H-2, H-3, H-4, C-3, L-5, M-3 for why.
 *
 * <p><b>Why not a {@code CameraScreen} subclass (the Blueprint's original plan):</b> Pixelmon's
 * actual battle screen is {@code BattleScreen extends ChattableCameraScreen extends CameraScreen},
 * instantiated with a hardcoded {@code new BattleScreen()} inside {@code
 * ClientBattleManager.tick()} whenever {@code minecraft.screen} isn't already a {@code
 * BattleScreen} — there is no extension point to swap in our own {@code Screen} subclass without
 * a Mixin redirecting that call site, and {@code BattleScreen} carries all the actual battle UI a
 * side-mod has no reason to reimplement. Crucially, ALL camera-positioning logic the Blueprint
 * wanted to intercept ({@code setCameraToPixelmon()}, {@code setCameraToPlayer()}, the {@code
 * CameraEntity} target swap) lives on {@code ClientBattleManager} as static-accessible instance
 * methods, not on {@code CameraScreen}/{@code BattleScreen} at all — so subclassing it would have
 * bought zero camera hooks while inheriting M-6's constructor-order and input-routing pitfalls.
 *
 * <p><b>Resolution:</b> a plain singleton, not a {@code Screen}. Registered as a {@code
 * NeoForge.EVENT_BUS} listener for {@code ClientTickEvent.Post} at {@code EventPriority.LOWEST}
 * (Considerations M-3), so it always runs AFTER {@code ClientBattleManager.onTick(Post)} has
 * refreshed battle state for the frame. {@code BattleScreen} keeps rendering the UI undisturbed;
 * this class only ever touches {@code ClientProxy.camera} and reads {@code
 * ClientProxy.battleManager} (aside from the Mixin cancellations in {@code
 * ClientBattleManagerMixin} that stop Pixelmon from fighting this engine over {@code
 * camera.target}).
 */
public final class CinematicCameraController {

    private static final CinematicCameraController INSTANCE = new CinematicCameraController();

    @Nullable
    private TargetHandler targetHandler;
    @Nullable
    private DynamicDirector director;
    @Nullable
    private CinematicCameraMovement movement;
    private boolean wasBattleActive;

    private CinematicCameraController() {
    }

    /** Registers this controller's tick listener. Call once from the mod constructor. */
    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, INSTANCE::onClientTick);
    }

    private void onClientTick(ClientTickEvent.Post event) {
        if (!CameraConfig.ENABLED.getAsBoolean()) {
            return; // master toggle (Blueprint 5) — falls back to vanilla PlayerControlledMovement
                     // by simply never installing our movement below.
        }
        ClientBattleManager battleManager = ClientProxy.battleManager;
        if (battleManager == null) {
            return;
        }

        boolean battleActive = !battleManager.battleEnded;
        if (battleActive && !wasBattleActive) {
            onBattleStart();
        } else if (!battleActive && wasBattleActive) {
            onBattleEnd();
        }
        wasBattleActive = battleActive;

        if (!battleActive || director == null || targetHandler == null) {
            return;
        }

        CameraEntity camera = ClientProxy.camera;
        if (camera == null) {
            // CameraScreen/BattleScreen may not have created the CameraEntity yet on the first
            // tick(s) of a battle — retry next tick rather than assuming it already exists.
            return;
        }

        if (movement == null) {
            movement = new CinematicCameraMovement(Minecraft.getInstance().level, camera, director);
            camera.setMovement(movement);
            seedSafeDefaultTarget(camera);
        } else if (camera.getMovement() != movement) {
            // Considerations H-12: something else (PositionedMovement, StareDownFaceCameraMovement,
            // mod compat, a future Pixelmon update) reassigned the CameraEntity's movement
            // mid-battle. Cheap identity check; only re-asserts on the rare tick it actually drifted.
            camera.setMovement(movement);
        }

        targetHandler.update(battleManager, director.getCurrentPhase(), director.getCurrentActingPokemonUuid());
        director.update(battleManager);
        movement.updatePosition();
    }

    /**
     * Fires once when {@code battleEnded} is observed transitioning true -> false (a new battle
     * started; it starts {@code true} and flips false in {@code
     * ClientBattleManager.startBattle()}). Only creates {@link #targetHandler}/{@link #director}
     * — movement installation is handled separately in {@link #onClientTick} every tick until it
     * succeeds, since the {@code CameraEntity} may not exist yet on this exact tick (see C-1).
     */
    private void onBattleStart() {
        targetHandler = new TargetHandler();
        targetHandler.onBattleStart();
        director = new DynamicDirector(targetHandler);
        movement = null;
    }

    /**
     * Fires once when {@code battleActive} transitions true -> false. Note: {@code
     * CameraEntity.tick()} force-removes the entity the instant {@code battleEnded} is observed
     * true (Considerations C-3), checked on every entity tick — independently of and likely
     * before this controller's {@code EventPriority.LOWEST} listener runs in the same frame. That
     * means {@link BattlePhase#BATTLE_END}'s graceful hold-then-fade can only work with {@code
     * CameraEntityMixin} also deferring that removal (see that class); this method only cleans up
     * this engine's own bookkeeping, it does not extend the entity's lifetime.
     */
    private void onBattleEnd() {
        if (targetHandler != null) {
            targetHandler.onBattleEnd();
        }
        targetHandler = null;
        director = null;
        movement = null;
    }

    /**
     * Considerations C-1: seed a safe default target so there is never a null-target window —
     * some Pixelmon-internal code paths (e.g. {@code BattleScreen}'s own logic) still read {@code
     * camera.getCameraTarget()} and would crash on a null target, regardless of whether this
     * engine's own positioning (which never reads {@code getCameraTarget()}, per H-2) cares about it.
     */
    private static void seedSafeDefaultTarget(CameraEntity camera) {
        if (camera.getCameraTarget() != null) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            camera.setTarget(new CameraTargetLocation(player.getX(), player.getEyeY(), player.getZ()));
        }
    }

    // ------------------------------------------------------------------
    // Static hooks called from the mixin/network layer (ClientBattleManagerMixin,
    // CameraEntityMixin, UpdateTurnPacketMixin, CameraImpactPacket). Kept here rather than
    // scattered across those files so there is exactly one place that answers "is cinematic mode
    // active right now" — every gate elsewhere defers to this class instead of re-deriving it.
    // ------------------------------------------------------------------

    /** Single source of truth for "should Pixelmon's own camera logic get out of the way". */
    public static boolean isActive() {
        return CameraConfig.ENABLED.getAsBoolean()
                && ClientProxy.camera != null
                && ClientProxy.camera.getMovement() instanceof CinematicCameraMovement;
    }

    /**
     * Used by {@code CameraEntityMixin} to decide whether to skip this tick's auto-removal
     * (Considerations C-3). True only while mid-{@link BattlePhase#BATTLE_END} and still within
     * its hold window.
     */
    public static boolean shouldDeferRemoval() {
        return isActive() && INSTANCE.director != null
                && INSTANCE.director.getCurrentPhase() == BattlePhase.BATTLE_END
                && INSTANCE.director.getTicksInCurrentPhase() < CameraConfig.BATTLE_END_HOLD_TICKS.getAsInt();
    }

    /** Forwards a server-confirmed impact into the active battle's {@link DynamicDirector}. */
    public static void onImpact(ImpactType type, UUID targetUuid) {
        if (!isActive() || INSTANCE.director == null) {
            return;
        }
        INSTANCE.director.onImpact(type, targetUuid);
    }

    /**
     * High-precision turn-end signal from {@code UpdateTurnPacketMixin} (Considerations H-6).
     * <b>Dead path</b>: that mixin is deliberately NOT registered in {@code
     * pixelmoncinematiccam.mixins.json} — when it briefly was, this force-transition bypassed {@code
     * DynamicDirector}'s minimum-shot-hold gate and in-flight barrier, yanking the camera out of
     * mid-flight glides on every turn boundary. {@link DynamicDirector#update} already polls
     * {@code battleTurn} through the gated flow. Do not re-wire anything to this method without
     * routing it through that gate instead of {@code forceTransitionTo}.
     */
    public static void onTurnEndSignal() {
        if (!isActive() || INSTANCE.director == null) {
            return;
        }
        ClientBattleManager battleManager = ClientProxy.battleManager;
        if (battleManager == null) {
            return;
        }
        INSTANCE.director.forceTransitionTo(BattlePhase.IDLE, battleManager);
    }
}
