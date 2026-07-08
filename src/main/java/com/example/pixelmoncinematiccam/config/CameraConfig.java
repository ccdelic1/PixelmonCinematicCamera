package com.example.pixelmoncinematiccam.config;

import com.example.pixelmoncinematiccam.camera.EasingFunction;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Client-side configuration for the Cinematic Battle Camera Engine. Uses NeoForge's native
 * {@link ModConfigSpec} (night-config TOML), not Pixelmon's own YAML config system — every value
 * here only affects local rendering/camera feel, so there is no need to couple to Pixelmon's
 * internal config plumbing (which is intended for Pixelmon's own settings).
 *
 * <p>Every field is read live at its point of use rather than cached, so NeoForge's automatic
 * config-value refresh on file change / {@code /reload} works by construction with no extra
 * reload listener needed. Prefer the primitive-returning accessors ({@code getAsDouble()} /
 * {@code getAsInt()} / {@code getAsBoolean()}, from {@link java.util.function.DoubleSupplier} /
 * {@link java.util.function.IntSupplier} / {@link java.util.function.BooleanSupplier}, which
 * {@code DoubleValue}/{@code IntValue}/{@code BooleanValue} each implement) over the boxed
 * {@code .get()} inherited from {@code ConfigValue<T> implements Supplier<T>} — casting a boxed
 * {@code Double} straight to {@code float} is a compile error in Java (verified while writing
 * {@code CameraShake}), so {@code (float) X.get()} does not compile where {@code (float)
 * X.getAsDouble()} does.
 *
 * <p>Registered from the mod constructor via {@link #register(ModContainer)} — confirmed against
 * the actual NeoForge 21.1.172 API that {@link ModContainer#registerConfig(ModConfig.Type,
 * ModConfigSpec, String)} is the current registration point; the older
 * {@code ModLoadingContext.get().registerConfig(...)} static helper referenced by some older
 * NeoForge/Forge examples does not exist on this version's {@code ModLoadingContext}.
 */
public final class CameraConfig {

    public static final String FILE_NAME = "pixelmoncinematiccam-camera-client.toml";

    public static final ModConfigSpec SPEC;

    // --- general ---
    public static final ModConfigSpec.BooleanValue ENABLED;

    // --- camera / look smoothing ---
    public static final ModConfigSpec.DoubleValue SMOOTHING_WEIGHT;
    public static final ModConfigSpec.DoubleValue DEFAULT_FOV;
    public static final ModConfigSpec.EnumValue<EasingFunction> EASING_TYPE;
    /**
     * Minimum ticks the camera holds its current shot before the phase machine may forcibly
     * re-cut it to a different angle. Prevents second-to-second whiplash from phase flapping
     * (brief gaps between battle animations flipping ACTION_EXECUTION/IDLE tick-to-tick, impact
     * packets re-cutting mid-sweep, etc.). {@code BattlePhase.BATTLE_END} is exempt — it must
     * apply immediately because {@code CameraEntityMixin}'s removal-deferral window is measured
     * against being IN that phase.
     */
    public static final ModConfigSpec.IntValue MIN_SHOT_HOLD_TICKS;
    /**
     * Ticks for EVERY single-target camera reframe: the glide into the command/swap shot, the
     * impact close-up, and the glide back out to idle/wide framing afterward. (The TOML key kept
     * its original {@code return_dolly_duration_ticks} name from when it only governed returns,
     * so existing config files retain their stored value.) The per-move fast durations this
     * replaced — 4 ticks for impacts, 8 for command selection, 20 for returns — each meant travel
     * speed scaled with distance and read as an instant sharp snap in play. 60 ticks (3s) with
     * ease-in-out makes the same moves gentle glides.
     */
    public static final ModConfigSpec.IntValue RETURN_DOLLY_DURATION_TICKS;

    // --- idle ---
    public static final ModConfigSpec.DoubleValue IDLE_ORBIT_SPEED;
    public static final ModConfigSpec.DoubleValue IDLE_ORBIT_RADIUS;
    public static final ModConfigSpec.DoubleValue IDLE_ALTITUDE_OFFSET;
    public static final ModConfigSpec.DoubleValue IDLE_CUT_INTERVAL_SEC;

    // --- command selection ---
    // (The old command.transition_duration_ticks key was removed: all single-target reframes —
    // command shot, impact close-up, idle/faint returns — now share RETURN_DOLLY_DURATION_TICKS,
    // since each individually-fast dolly read as a jarring snap in play. NeoForge's spec
    // correction prunes the stale key from existing config files automatically on next load.)
    public static final ModConfigSpec.DoubleValue COMMAND_FOV;

    // --- action execution ---
    public static final ModConfigSpec.IntValue ACTION_STRIKE_DURATION_TICKS;
    public static final ModConfigSpec.DoubleValue ACTION_FOV_MIN;

    // --- impact ---
    public static final ModConfigSpec.DoubleValue IMPACT_FOV_SPIKE;
    public static final ModConfigSpec.IntValue IMPACT_FOV_SPIKE_DURATION_TICKS;
    public static final ModConfigSpec.DoubleValue IMPACT_CLOSE_RADIUS;
    /**
     * Ticks {@code BattlePhase.IMPACT_REACTION} holds as an overlay on top of whatever phase
     * {@code BattleMode} would otherwise map to, before {@code DynamicDirector} lets the
     * BattleMode-driven phase resume. Not itself in the Blueprint's config table (Blueprint 5) —
     * added while implementing {@code DynamicDirector}: Blueprint 2.4 specifies IMPACT_REACTION's
     * own hold as "0.3-0.6s", distinct from {@link #IMPACT_FOV_SPIKE_DURATION_TICKS}'s "0.15s"
     * FOV-spike-only window, so reusing that field for the whole overlay would cut the reaction
     * shot short by roughly a factor of 3.
     */
    public static final ModConfigSpec.IntValue IMPACT_REACTION_HOLD_TICKS;

    // --- shake ---
    public static final ModConfigSpec.BooleanValue SHAKE_ENABLED;
    public static final ModConfigSpec.DoubleValue SHAKE_INTENSITY_SCALE;
    public static final ModConfigSpec.DoubleValue SHAKE_NORMAL_HIT;
    public static final ModConfigSpec.DoubleValue SHAKE_SUPER_EFFECTIVE;
    public static final ModConfigSpec.DoubleValue SHAKE_CRITICAL_HIT;
    public static final ModConfigSpec.DoubleValue SHAKE_DOUBLE_WEAKNESS;
    public static final ModConfigSpec.DoubleValue SHAKE_FAINT;
    public static final ModConfigSpec.DoubleValue SHAKE_STATUS;
    public static final ModConfigSpec.DoubleValue SHAKE_MEGA_EVOLUTION;
    public static final ModConfigSpec.DoubleValue SHAKE_DECAY_RATE;
    public static final ModConfigSpec.DoubleValue SHAKE_OSCILLATION_SPEED;

    // --- framing ---
    /**
     * Height in GUI-scaled units of Pixelmon's bottom battle HUD, used to lift the camera's
     * framing so the subject sits centered in the visible region ABOVE the HUD instead of half
     * hidden behind it. Default of 82 measured directly from the decompiled source:
     * {@code battleScreens/BattleScreen.renderBackground()} draws the full-width HUD background
     * strip at {@code height - 82.1F} with height {@code 83.1F}, and every element inside it
     * (battle log at {@code height - 80}, BAG button at {@code height - 80}, move buttons at
     * {@code height - 76}) confirms that band. The on-screen FRACTION this covers depends on the
     * player's GUI Scale, so the fraction is computed at runtime from
     * {@code Window#getGuiScaledHeight()} — this config only overrides the GUI-unit height (0
     * disables the lift entirely).
     */
    public static final ModConfigSpec.DoubleValue FRAMING_HUD_HEIGHT_GUI_UNITS;

    // --- battle end ---
    public static final ModConfigSpec.DoubleValue BATTLE_END_PULLBACK_RADIUS;
    public static final ModConfigSpec.DoubleValue BATTLE_END_ELEVATION;
    public static final ModConfigSpec.DoubleValue BATTLE_END_FOV;
    /**
     * Ticks to hold {@code BattlePhase.BATTLE_END} framing before allowing the camera entity to
     * be removed. Not itself in the Blueprint's original config table (Blueprint section 5) — added
     * per the CameraEntityMixin design note (Considerations C-3): {@code CameraEntity.tick()}
     * force-removes the entity the instant {@code battleEnded} flips true, so this value is what
     * the mixin's deferred-removal window is actually measured against.
     */
    public static final ModConfigSpec.IntValue BATTLE_END_HOLD_TICKS;

    // --- debug ---
    public static final ModConfigSpec.BooleanValue DEBUG_ANCHORS_VISIBLE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.push("general");
        ENABLED = builder
                .comment("Master toggle. When false, Pixelmon's vanilla PlayerControlledMovement is used untouched.")
                .define("enabled", true);
        builder.pop();

        builder.push("camera");
        SMOOTHING_WEIGHT = builder
                .comment("Look-angle follow speed. Higher = snappier.")
                .defineInRange("smoothing_weight", 0.12, 0.01, 1.0);
        DEFAULT_FOV = builder
                .comment("Default FOV (degrees) when no phase-specific override is active.")
                .defineInRange("default_fov", 70.0, 30.0, 120.0);
        EASING_TYPE = builder
                .comment("Default easing curve for camera transitions.")
                .defineEnum("easing_type", EasingFunction.EASE_IN_OUT_CUBIC);
        MIN_SHOT_HOLD_TICKS = builder
                .comment("Minimum ticks the camera holds a shot before it may be re-cut to a different angle (battle end excepted). 60 ticks = 3 seconds. 0 restores instant cutting.")
                .defineInRange("min_shot_hold_ticks", 60, 0, 200);
        RETURN_DOLLY_DURATION_TICKS = builder
                .comment("Ticks for every camera reframe glide: into the command/swap shot, into the impact close-up, and back out to idle/wide framing (60 = 3 seconds, ease in-out). Longer = gentler.")
                .defineInRange("return_dolly_duration_ticks", 60, 10, 200);
        builder.pop();

        builder.push("idle");
        IDLE_ORBIT_SPEED = builder
                .comment("Degrees per second for the idle orbital pan.")
                .defineInRange("orbit_speed", 5.0, 0.5, 30.0);
        IDLE_ORBIT_RADIUS = builder
                .comment("Blocks radius from T_mid in idle state.")
                .defineInRange("orbit_radius", 6.0, 2.0, 20.0);
        IDLE_ALTITUDE_OFFSET = builder
                .comment("Blocks above T_mid in idle state.")
                .defineInRange("altitude_offset", 3.0, 0.0, 10.0);
        IDLE_CUT_INTERVAL_SEC = builder
                .comment("Seconds between two-shot cuts in idle.")
                .defineInRange("cut_interval_sec", 10.0, 3.0, 30.0);
        builder.pop();

        builder.push("command");
        COMMAND_FOV = builder
                .comment("FOV (degrees) during command selection.")
                .defineInRange("fov", 62.0, 40.0, 80.0);
        builder.pop();

        builder.push("action");
        ACTION_STRIKE_DURATION_TICKS = builder
                .comment("Ticks for the action-execution strike sweep (default: 12 ticks = 0.6s).")
                .defineInRange("strike_duration_ticks", 12, 5, 30);
        ACTION_FOV_MIN = builder
                .comment("FOV (degrees) during the strike.")
                .defineInRange("fov_min", 55.0, 30.0, 70.0);
        builder.pop();

        builder.push("impact");
        IMPACT_FOV_SPIKE = builder
                .comment("FOV (degrees) during impact zoom.")
                .defineInRange("fov_spike", 47.0, 30.0, 60.0);
        IMPACT_FOV_SPIKE_DURATION_TICKS = builder
                .comment("Ticks for the FOV spike to hold before settling back (default: 3 ticks = 0.15s).")
                .defineInRange("fov_spike_duration_ticks", 3, 1, 10);
        IMPACT_CLOSE_RADIUS = builder
                .comment("Blocks from the defender during the impact close-up.")
                .defineInRange("close_radius", 2.0, 1.0, 5.0);
        IMPACT_REACTION_HOLD_TICKS = builder
                .comment("Ticks the impact-reaction overlay holds before the underlying phase resumes (default: 10 ticks = 0.5s).")
                .defineInRange("reaction_hold_ticks", 10, 3, 30);
        builder.pop();

        builder.push("shake");
        SHAKE_ENABLED = builder
                .comment("Enable Perlin-style camera shake.")
                .define("enabled", true);
        SHAKE_INTENSITY_SCALE = builder
                .comment("Global multiplier applied to every shake intensity below.")
                .defineInRange("intensity_scale", 1.0, 0.0, 3.0);
        SHAKE_NORMAL_HIT = builder.defineInRange("normal_hit", 0.3, 0.0, 2.0);
        SHAKE_SUPER_EFFECTIVE = builder.defineInRange("super_effective", 0.6, 0.0, 2.0);
        SHAKE_CRITICAL_HIT = builder.defineInRange("critical_hit", 0.8, 0.0, 2.0);
        SHAKE_DOUBLE_WEAKNESS = builder.defineInRange("double_weakness", 1.0, 0.0, 2.0);
        SHAKE_FAINT = builder.defineInRange("faint", 0.5, 0.0, 2.0);
        SHAKE_STATUS = builder.defineInRange("status", 0.15, 0.0, 1.0);
        SHAKE_MEGA_EVOLUTION = builder.defineInRange("mega_evolution", 0.7, 0.0, 2.0);
        SHAKE_DECAY_RATE = builder
                .comment("Per-tick exponential decay factor for shake intensity.")
                .defineInRange("decay_rate", 0.15, 0.01, 0.5);
        SHAKE_OSCILLATION_SPEED = builder
                .comment("Time increment rate for the shake noise sampling.")
                .defineInRange("oscillation_speed", 0.05, 0.01, 0.2);
        builder.pop();

        builder.push("framing");
        FRAMING_HUD_HEIGHT_GUI_UNITS = builder
                .comment("Height (GUI-scaled units) of Pixelmon's bottom battle HUD; the camera lifts its framing so the subject is centered in the space above it. 0 disables. Default 82 measured from Pixelmon 9.3.16's BattleScreen.renderBackground().")
                .defineInRange("hud_height_gui_units", 82.0, 0.0, 200.0);
        builder.pop();

        builder.push("battle_end");
        BATTLE_END_PULLBACK_RADIUS = builder.defineInRange("pullback_radius", 12.0, 5.0, 30.0);
        BATTLE_END_ELEVATION = builder.defineInRange("elevation", 8.0, 3.0, 20.0);
        BATTLE_END_FOV = builder.defineInRange("fov", 90.0, 60.0, 120.0);
        BATTLE_END_HOLD_TICKS = builder
                .comment("Ticks to hold the battle-end framing before the camera entity is allowed to be removed.")
                .defineInRange("hold_ticks", 60, 1, 200);
        builder.pop();

        builder.push("debug");
        DEBUG_ANCHORS_VISIBLE = builder
                .comment("Draws particles at T_p/T_e/T_mid/T_field each tick.")
                .define("anchors_visible", false);
        builder.pop();

        SPEC = builder.build();
    }

    private CameraConfig() {
    }

    /** Registers this spec with the mod's {@link ModContainer}. Call once from the mod constructor. */
    public static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SPEC, FILE_NAME);
    }
}
