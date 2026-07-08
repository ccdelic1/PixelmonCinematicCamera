package com.example.pixelmoncinematiccam.camera;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Immutable snapshot of "where the camera should be right now": world-space eye position,
 * yaw/pitch in degrees (matching {@code Entity#setYRot}/{@code #setXRot} convention), and target
 * FOV in degrees (as consumed by {@code ViewportEvent.ComputeFov#setFOV}).
 *
 * <p>Common currency passed between {@link PathInterpEngine}, {@link CameraTransition},
 * {@code DynamicDirector} and {@code CinematicCameraMovement} so none of them need to know about
 * each other's internals. Implemented as a record — it's a pure value with no identity, and any
 * mutable working state (e.g. smoothing accumulators) belongs on the class doing the smoothing,
 * not here.
 */
public record CameraState(Vec3 position, float yaw, float pitch, float fov) {

    /**
     * Linear blend between two states, used as the fallback path when {@link PathInterpEngine}'s
     * spline machinery is overkill (e.g. simple dolly moves).
     */
    public static CameraState lerp(CameraState a, CameraState b, float t) {
        Vec3 pos = a.position.lerp(b.position, t);
        float yaw = Mth.rotLerp(t, a.yaw, b.yaw);
        float pitch = Mth.lerp(t, a.pitch, b.pitch);
        float fov = Mth.lerp(t, a.fov, b.fov);
        return new CameraState(pos, yaw, pitch, fov);
    }
}
