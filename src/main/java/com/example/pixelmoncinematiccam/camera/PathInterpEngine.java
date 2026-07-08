package com.example.pixelmoncinematiccam.camera;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Pure-math helpers for camera path interpolation. No Pixelmon or entity state lives here — only
 * {@link Vec3}/float math — so this class is trivially unit-testable and has zero coupling to
 * battle state, tick ordering, or anything else in the mod.
 *
 * <p>Deliberately uses {@link Mth} only for the game-facing angle helper ({@link #smoothAngle}),
 * where {@code rotLerp}'s +/-180 wraparound handling is genuinely gameplay logic worth reusing.
 * The Catmull-Rom sampling below also reuses {@link Mth#catmullrom}, since vanilla Minecraft
 * already ships a correct per-axis implementation of the exact formula this class would otherwise
 * have needed to hand-roll.
 */
public final class PathInterpEngine {

    private PathInterpEngine() {
    }

    /**
     * Catmull-Rom spline through four control points, evaluated at {@code t} in {@code [0,1]}
     * traveling from {@code p1} to {@code p2}; {@code p0}/{@code p3} only shape the tangents at
     * the segment's endpoints.
     */
    public static Vec3 catmullRom(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double t) {
        float ft = (float) t;
        double x = Mth.catmullrom(ft, (float) p0.x, (float) p1.x, (float) p2.x, (float) p3.x);
        double y = Mth.catmullrom(ft, (float) p0.y, (float) p1.y, (float) p2.y, (float) p3.y);
        double z = Mth.catmullrom(ft, (float) p0.z, (float) p1.z, (float) p2.z, (float) p3.z);
        return new Vec3(x, y, z);
    }

    /**
     * Pre-computed coefficient form of {@link #catmullRom}, for transitions that sample the same
     * four control points every render frame for the duration of the transition. Computing the
     * coefficients once avoids re-deriving them (and re-reading all four control points) on every
     * {@code sample} call.
     */
    public record SplineCoefficients(Vec3 a, Vec3 b, Vec3 c, Vec3 d) {

        public static SplineCoefficients of(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3) {
            Vec3 a = p1;
            Vec3 b = p2.subtract(p0).scale(0.5);
            Vec3 c = p0.scale(1.0).add(p1.scale(-2.5)).add(p2.scale(2.0)).add(p3.scale(-0.5));
            Vec3 d = p0.scale(-0.5).add(p1.scale(1.5)).add(p2.scale(-1.5)).add(p3.scale(0.5));
            return new SplineCoefficients(a, b, c, d);
        }

        public Vec3 sample(double t) {
            double t2 = t * t;
            double t3 = t2 * t;
            return a.add(b.scale(t)).add(c.scale(t2)).add(d.scale(t3));
        }
    }

    /**
     * Exponential-decay follow for a rotation angle in degrees, handling the +/-180 wraparound via
     * {@link Mth#rotLerp}. Intended to be called every tick with the same {@code weight} so the
     * camera's look direction "catches up" to a moving target smoothly instead of snapping.
     */
    public static float smoothAngle(float current, float target, float weight) {
        return Mth.rotLerp(weight, current, target);
    }

    /**
     * Exponential smoothing for a plain scalar (FOV, shake intensity, etc.) — equivalent to
     * {@link Mth#lerp} but named for call-site clarity at usage points that are conceptually
     * "smooth this value towards a target" rather than "blend between two fixed endpoints".
     */
    public static double smoothTowards(double current, double target, double weight) {
        return Mth.lerp(weight, current, target);
    }

    /**
     * A position orbiting {@code center} at the given {@code radius}, offset vertically by
     * {@code altitudeOffset}, at {@code angleDegrees} measured around the Y axis.
     */
    public static Vec3 orbitPosition(Vec3 center, double radius, double altitudeOffset, double angleDegrees) {
        double rad = Math.toRadians(angleDegrees);
        double x = center.x + radius * Math.cos(rad);
        double z = center.z + radius * Math.sin(rad);
        double y = center.y + altitudeOffset;
        return new Vec3(x, y, z);
    }
}
