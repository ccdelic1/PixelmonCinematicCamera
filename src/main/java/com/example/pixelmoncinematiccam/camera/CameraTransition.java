package com.example.pixelmoncinematiccam.camera;

import java.util.List;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * A single animated move from one {@link CameraState} to another over {@code durationTicks},
 * shaped by an {@link EasingFunction}. {@code DynamicDirector} creates a new transition every
 * time it decides the target state should change (phase switch, or a re-aim within the same
 * phase); {@code CinematicCameraMovement} samples the current transition every render frame via
 * {@link #interpolate(float)}.
 *
 * <p>Two interpolation modes are supported:
 * <ul>
 *   <li>straight lerp (position lerp + rotLerp) for short/simple moves (dolly, snap-to) — used
 *       whenever {@code waypoints} is {@code null};</li>
 *   <li>a chained Catmull-Rom spline through {@code waypoints} for sweeping moves (e.g. the
 *       action-execution sweep from behind the attacker to behind the defender), used whenever
 *       four or more waypoints are supplied.</li>
 * </ul>
 * Spline coefficients are pre-computed once in the constructor rather than re-derived on every
 * {@link #interpolate(float)} call, since a single transition is sampled once per render frame
 * for its entire duration.
 */
public final class CameraTransition {

    private final Vec3 startPos;
    private final Vec3 endPos;
    private final float startYaw;
    private final float endYaw;
    private final float startPitch;
    private final float endPitch;
    private final float startFov;
    private final float endFov;
    private final int durationTicks;
    private final EasingFunction easing;

    /** {@code null} unless this transition sweeps through waypoints via a Catmull-Rom spline. */
    private final List<Vec3> waypoints;
    /** One entry per spline segment; {@code null} when {@link #waypoints} is {@code null}. */
    private final PathInterpEngine.SplineCoefficients[] segments;

    private int elapsedTicks;

    private CameraTransition(Vec3 startPos, Vec3 endPos, float startYaw, float endYaw, float startPitch, float endPitch,
                              float startFov, float endFov, int durationTicks, EasingFunction easing, List<Vec3> waypoints) {
        if (durationTicks <= 0) {
            throw new IllegalArgumentException("durationTicks must be positive, was " + durationTicks);
        }
        this.startPos = startPos;
        this.endPos = endPos;
        this.startYaw = startYaw;
        this.endYaw = endYaw;
        this.startPitch = startPitch;
        this.endPitch = endPitch;
        this.startFov = startFov;
        this.endFov = endFov;
        this.durationTicks = durationTicks;
        this.easing = easing;
        this.waypoints = waypoints;
        this.segments = waypoints == null ? null : precomputeSegments(waypoints);
    }

    private static PathInterpEngine.SplineCoefficients[] precomputeSegments(List<Vec3> waypoints) {
        if (waypoints.size() < 4) {
            throw new IllegalArgumentException("Catmull-Rom sweep needs at least 4 waypoints, got " + waypoints.size());
        }
        int segmentCount = waypoints.size() - 3;
        PathInterpEngine.SplineCoefficients[] result = new PathInterpEngine.SplineCoefficients[segmentCount];
        for (int i = 0; i < segmentCount; i++) {
            result[i] = PathInterpEngine.SplineCoefficients.of(
                    waypoints.get(i), waypoints.get(i + 1), waypoints.get(i + 2), waypoints.get(i + 3));
        }
        return result;
    }

    /** Advances elapsed time by one game tick (20/sec). Called once per tick, not per render frame. */
    public void tick() {
        this.elapsedTicks++;
    }

    public boolean isComplete() {
        return elapsedTicks >= durationTicks;
    }

    /**
     * Samples this transition at the current elapsed tick plus a sub-tick {@code partialTicks}
     * offset in {@code [0,1]}, for frame-rate-independent smoothness.
     */
    public CameraState interpolate(float partialTicks) {
        double raw = (elapsedTicks + partialTicks) / (double) durationTicks;
        double t = easing.applyClamped(raw);

        Vec3 pos = segments == null ? startPos.lerp(endPos, t) : sampleSpline(t);

        float yaw = Mth.rotLerp((float) t, startYaw, endYaw);
        float pitch = Mth.lerp((float) t, startPitch, endPitch);
        float fov = Mth.lerp((float) t, startFov, endFov);
        return new CameraState(pos, yaw, pitch, fov);
    }

    private Vec3 sampleSpline(double t) {
        double scaled = t * segments.length;
        int segmentIndex = Mth.clamp((int) Math.floor(scaled), 0, segments.length - 1);
        double localT = Mth.clamp(scaled - segmentIndex, 0.0, 1.0);
        return segments[segmentIndex].sample(localT);
    }

    /**
     * The common case: dolly from one fixed {@link CameraState} to another. Used by every phase
     * transition except the action-execution sweep.
     */
    public static CameraTransition dollyTo(CameraState from, CameraState to, int durationTicks, EasingFunction easing) {
        return new CameraTransition(from.position(), to.position(), from.yaw(), to.yaw(), from.pitch(), to.pitch(),
                from.fov(), to.fov(), durationTicks, easing, null);
    }

    /**
     * The action-execution sweep: behind the attacker to behind the defender, along a Catmull-Rom
     * path so the camera doesn't visibly snap in a straight line through the battlefield.
     *
     * <p>Tangent anchors {@code P0}/{@code P3} are placed by extending the attacker-to-defender
     * line beyond each endpoint by the endpoint distance itself, giving the spline a symmetric,
     * gentle entry/exit curve rather than an abrupt directional change at the sweep's boundaries.
     *
     * <p>Note: the Blueprint's pseudocode signature for this factory omitted start/end FOV
     * parameters, but every {@code CameraTransition} needs them to interpolate FOV alongside
     * position/rotation — added here rather than defaulting silently to 0, which would zero out
     * the camera's field of view for the whole sweep.
     */
    public static CameraTransition sweepBehindTargets(Vec3 attackerAnchor, Vec3 defenderAnchor,
                                                        float startYaw, float startPitch, float endYaw, float endPitch,
                                                        float startFov, float endFov,
                                                        int durationTicks, EasingFunction easing) {
        Vec3 direction = defenderAnchor.subtract(attackerAnchor);
        double length = direction.length();
        Vec3 unit = length > 1.0e-6 ? direction.scale(1.0 / length) : new Vec3(0, 0, 1);

        Vec3 p1 = attackerAnchor;
        Vec3 p2 = defenderAnchor;
        Vec3 p0 = p1.subtract(unit.scale(length));
        Vec3 p3 = p2.add(unit.scale(length));

        return new CameraTransition(p1, p2, startYaw, endYaw, startPitch, endPitch,
                startFov, endFov, durationTicks, easing, List.of(p0, p1, p2, p3));
    }
}
