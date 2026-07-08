package com.example.pixelmoncinematiccam.camera;

/**
 * Unit-interval easing curves used to shape {@link CameraTransition} progress before it's fed
 * into position/rotation interpolation.
 *
 * <p>Uses {@code java.lang.Math} directly rather than {@code net.minecraft.util.Mth} — {@code Mth}
 * is for gameplay-facing math (angle wraparound, block-grid snapping); these curves are pure
 * unit-interval functions with no game semantics.
 *
 * <p>Also serves as the {@code ModConfigSpec} enum value for {@code camera.transition.easing_type}
 * (see {@code CameraConfig}), so constant names double as the config's on-disk enum values.
 */
public enum EasingFunction {

    LINEAR {
        @Override
        double apply(double t) {
            return t;
        }
    },

    EASE_IN_OUT_CUBIC {
        @Override
        double apply(double t) {
            return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
        }
    },

    EASE_OUT_EXPO {
        @Override
        double apply(double t) {
            return t >= 1.0 ? 1.0 : 1 - Math.pow(2, -10 * t);
        }
    },

    EASE_IN_QUAD {
        @Override
        double apply(double t) {
            return t * t;
        }
    };

    abstract double apply(double t);

    /**
     * Clamps both input and output to {@code [0,1]}, so a caller that over/under-shoots its
     * progress value (e.g. a lag spike skipping ticks) can't drive the eased result outside the
     * intended range and produce a camera position beyond the transition's endpoints.
     */
    public double applyClamped(double t) {
        double clampedInput = Math.max(0.0, Math.min(1.0, t));
        return Math.max(0.0, Math.min(1.0, apply(clampedInput)));
    }
}
