package com.example.pixelmoncinematiccam.camera;

import com.example.pixelmoncinematiccam.config.CameraConfig;
import com.pixelmonmod.pixelmon.client.camera.CameraEntity;
import com.pixelmonmod.pixelmon.client.camera.movement.CameraMovement;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The {@code CameraMovement} strategy actually installed via {@code
 * ClientProxy.camera.setMovement(new CinematicCameraMovement(...))} once a battle starts (see
 * {@code CinematicCameraController}). Extends Pixelmon's own {@code CameraMovement} abstract base
 * — its only real contract is {@code updatePosition()}/{@code handleKeyboardInput()}/{@code
 * handleMouseMovement()}, all no-ops by default, constructor takes {@code (Level, CameraEntity)}.
 *
 * <p>Input handlers are intentionally left as the inherited no-ops: {@code
 * CinematicCameraController} never forwards player input into this class (there is no {@code
 * CinematicCameraScreen} routing keyboard/mouse events — see {@code
 * CinematicCameraController}'s header comment for why the Blueprint's Screen-subclass approach
 * was replaced).
 *
 * <p><b>Verified against the real render pipeline (Considerations 2.3.4 / the Blueprint's
 * frame-rate-independence goal):</b> {@code net.minecraft.client.Camera#setup()} computes the
 * rendered eye position as {@code Mth.lerp(partialTick, entity.xo, entity.getX())} (and the
 * equivalent for rotation via {@code entity.getViewYRot(partialTick)}/{@code getViewXRot}) —
 * every render frame, entirely outside any {@code CameraMovement} hook. And {@code
 * ClientLevel#tickNonPassenger} calls {@code entity.setOldPosAndRot()} (which refreshes {@code
 * xo}/{@code yo}/{@code zo}/{@code xRotO}/{@code yRotO} to the entity's pre-tick position) for
 * every entity in {@code ClientLevel#tickingEntities} — which includes our {@code CameraEntity},
 * added via {@code level.addEntity(...)} in {@code CameraScreen}'s constructor — automatically,
 * BEFORE {@code entity.tick()} runs each game tick. Net effect: as long as {@link #updatePosition()}
 * is called exactly once per game tick (not per render frame) with a plain absolute {@code
 * setPos()}/{@code setYRot()}/{@code setXRot()}, Minecraft's own camera setup already produces
 * smooth, frame-rate-independent motion between our once-per-tick updates — no extra per-frame
 * hook is needed on our side. This resolves the open question the pseudocode had flagged as a
 * TODO ("verify the exact per-frame call path...").
 */
public final class CinematicCameraMovement extends CameraMovement {

    private final DynamicDirector director;
    private float currentFov;

    /**
     * Note: unlike the Blueprint's original pseudocode signature, this constructor does not take
     * a {@code TargetHandler} — {@link DynamicDirector} already owns and consults its own {@code
     * TargetHandler} reference internally, so carrying a second, unused reference here would just
     * be dead weight.
     */
    public CinematicCameraMovement(Level world, CameraEntity camera, DynamicDirector director) {
        super(world, camera);
        this.director = director;
        this.currentFov = (float) CameraConfig.DEFAULT_FOV.getAsDouble();
    }

    /**
     * Called exactly once per game tick by {@code CinematicCameraController} (see that class's
     * per-tick call order) — never per render frame. See the class javadoc for why that's
     * sufficient for smooth on-screen motion.
     */
    @Override
    public void updatePosition() {
        CameraEntity cam = this.camera;
        if (cam == null || cam.isRemoved()) {
            return;
        }

        // Deliberately does NOT read cam.getCameraTarget() — Considerations H-2: this engine
        // bypasses CameraEntity.setTarget() entirely and drives position/rotation directly, so
        // whatever stale target Pixelmon's own bookkeeping may still hold is simply ignored here.

        // partialTicks is passed as 0.0f because DynamicDirector's transition/shake tick counters
        // have already been advanced for this tick by the time CinematicCameraController calls
        // updatePosition() (director.update() runs first in the per-tick call order) — so 0.0f
        // samples "exactly at this tick's boundary" with no additional fractional offset. Since
        // this method is only ever called once per tick, the partialTicks parameter on
        // CameraTransition/CameraShake is otherwise vestigial under this calling convention; kept
        // for API symmetry with a possible future per-frame calling mode.
        CameraState state = director.getCurrentState(0.0f);
        if (state == null) {
            return; // DynamicDirector has no valid anchor yet (Blueprint 6.2/6.3) — hold last pose
        }

        Vec3 shakeOffset = director.getShake().getShakeOffset(0.0f);
        Vec3 finalPos = state.position().add(shakeOffset);

        cam.setPos(finalPos.x, finalPos.y, finalPos.z);
        cam.setYRot(state.yaw());
        cam.setXRot(state.pitch());
        cam.setYHeadRot(state.yaw()); // mirrors CameraEntity.smoothLookAt()'s own bookkeeping
        this.currentFov = state.fov();
    }

    /** Read by {@code CameraFovListener} to override {@code ViewportEvent.ComputeFov}. */
    public float getCurrentFov() {
        return currentFov;
    }
}
