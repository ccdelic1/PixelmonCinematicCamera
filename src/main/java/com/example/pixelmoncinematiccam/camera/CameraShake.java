package com.example.pixelmoncinematiccam.camera;

import com.example.pixelmoncinematiccam.config.CameraConfig;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Procedural camera shake driven by a cheap non-repeating noise function (sin/cos products at
 * irrational frequency ratios — not true Perlin noise, but visually indistinguishable at camera
 * shake timescales and far cheaper). One instance lives on {@code CinematicCameraMovement}; it is
 * {@link #tick() ticked} once per game tick and {@link #getShakeOffset(float) sampled} once per
 * render frame, with the result added to the camera position after all other positioning math.
 */
public final class CameraShake {

    private float intensity = 0f;
    private float maxIntensity = 0f;
    private double timeOffset = 0f;

    /**
     * Triggers (or re-triggers) shake at the intensity preset for {@code type}, scaled by
     * {@link CameraConfig#SHAKE_INTENSITY_SCALE}. No-ops entirely if shake is disabled via
     * {@link CameraConfig#SHAKE_ENABLED}, so callers don't each need to remember to check the
     * toggle themselves.
     */
    public void trigger(ImpactType type) {
        if (!CameraConfig.SHAKE_ENABLED.getAsBoolean()) {
            return;
        }
        float scaled = baseIntensityFor(type) * (float) CameraConfig.SHAKE_INTENSITY_SCALE.getAsDouble();
        this.maxIntensity = Math.max(this.maxIntensity, scaled);
        this.intensity = this.maxIntensity;
    }

    /** Advances the noise clock and decays intensity. Called once per game tick, not per render frame. */
    public void tick() {
        timeOffset += CameraConfig.SHAKE_OSCILLATION_SPEED.getAsDouble();
        intensity = Mth.lerp((float) CameraConfig.SHAKE_DECAY_RATE.getAsDouble(), intensity, 0f);
        if (intensity < 0.001f) {
            intensity = 0f;
            maxIntensity = 0f;
        }
    }

    /**
     * Sampled once per render frame with sub-tick {@code partialTicks} for frame-rate-independent
     * smoothness. Returns {@link Vec3#ZERO} cheaply when idle so the common case (no active
     * shake) costs a single float comparison.
     */
    public Vec3 getShakeOffset(float partialTicks) {
        if (intensity < 0.001f) {
            return Vec3.ZERO;
        }
        double t = timeOffset + partialTicks * CameraConfig.SHAKE_OSCILLATION_SPEED.getAsDouble();
        double x = Math.sin(t * 13.7 + 1.2) * Math.cos(t * 9.3 + 0.7);
        double y = Math.cos(t * 11.1 + 2.5) * Math.cos(t * 8.7 + 3.1);
        double z = Math.sin(t * 10.3 + 0.9) * Math.cos(t * 12.1 + 2.3);
        float scale = intensity * 0.15f;
        return new Vec3(x * scale, y * scale * 0.5, z * scale);
    }

    public float getIntensity() {
        return intensity;
    }

    private static float baseIntensityFor(ImpactType type) {
        return switch (type) {
            case NORMAL_HIT -> (float) CameraConfig.SHAKE_NORMAL_HIT.getAsDouble();
            case SUPER_EFFECTIVE -> (float) CameraConfig.SHAKE_SUPER_EFFECTIVE.getAsDouble();
            case CRITICAL_HIT -> (float) CameraConfig.SHAKE_CRITICAL_HIT.getAsDouble();
            case DOUBLE_WEAKNESS -> (float) CameraConfig.SHAKE_DOUBLE_WEAKNESS.getAsDouble();
            case FAINT -> (float) CameraConfig.SHAKE_FAINT.getAsDouble();
            case STATUS_APPLIED -> (float) CameraConfig.SHAKE_STATUS.getAsDouble();
            case TRANSFORM -> (float) CameraConfig.SHAKE_MEGA_EVOLUTION.getAsDouble();
        };
    }
}
