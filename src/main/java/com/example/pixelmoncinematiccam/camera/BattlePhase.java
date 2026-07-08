package com.example.pixelmoncinematiccam.camera;

import com.pixelmonmod.pixelmon.api.battles.BattleMode;

// PSEUDOCODE FILE (except fromBattleMode(), now real) — see /Blueprint/1_Blueprint.md section 2.4 and
// /Blueprint/1_Considerations_Blueprint.md issue H-7.
//
// Enumerates every camera "objective" the DynamicDirector can select. This is a superset of
// the Blueprint's original 6 states: H-7 pointed out that com.pixelmonmod.pixelmon.api.battles.BattleMode
// has 19 values and the state machine needs an explicit mapping for ALL of them, not just the
// four command-selection ones the Blueprint called out. Unmapped BattleMode values must fall back
// to TRANSITIONAL (hold camera, no snapping) rather than silently defaulting to IDLE mid-battle.

public enum BattlePhase {

    // No battle running yet, or battleManager.battleEnded == true and the pull-back has finished.
    // Also the fallback phase before any Pokemon are visible (see Blueprint 6.3).
    IDLE,

    // BattleMode == CHOOSE_ATTACK | CHOOSE_POKEMON | CHOOSE_BAG | CHOOSE_TARGETS | USE_BAG | APPLY_TO_POKEMON
    // Over-the-shoulder framing behind the acting Pokemon, looking at the opponent.
    COMMAND_SELECTION,

    // Move has been submitted server-side; BattleMode == WAITING and we have positive evidence
    // (see H-5) that an attack animation is in flight. NOT driven by ticksSincePicked > 0 alone.
    ACTION_EXECUTION,

    // Triggered by CameraImpactPacket (network/CameraImpactPacket.java) received from the
    // server-side AttackEvent mixin (see mixin/BattleControllerMixin.java, M-2 Option C).
    IMPACT_REACTION,

    // BattleMode == ENFORCED_SWITCH, or fresh CHOOSE_POKEMON triggered specifically by a faint
    // (see H-3: distinguished from a voluntary switch by checking the fainted-flag on the packet).
    FAINT_SWITCH,

    // BattleMode == ENFORCED_REVIVE. Distinct from FAINT_SWITCH because a revival is a positive
    // beat (H-7); camera should push in on the reviving Pokemon rather than pull back wide.
    REVIVE,

    // BattleMode == MEGA_EVOLUTION, or ClientBattleManager.megaEvolving / dynamaxing / hasUltraBurst
    // flags flip true. Dramatic push-in + orbit, shake per camera.shake.mega_evolution (M-5).
    TRANSFORM_SEQUENCE,

    // Catch-all "hold current framing, do not re-target" phase for modal popups that interrupt
    // the flow without being a combat beat: LEVEL_UP, YES_NO_FORFEIT, YES_NO_REPLACE_MOVE,
    // CHOOSE_ETHER, CHOOSE_RELEARN_MOVE, CHOOSE_TUTOR, REPLACE_ATTACK(_EXTERNAL). See H-7.
    // DynamicDirector must NOT recompute a new CameraTransition when entering/staying TRANSITIONAL;
    // it just freezes the last CameraState and keeps ticking shake/FOV decay.
    TRANSITIONAL,

    // battleManager.battleEnded == true, transition just fired. Wide pull-back to T_field,
    // then hand control back to CameraEntity's natural removal (see mixin/CameraEntityMixin.java, C-3).
    BATTLE_END;

    /**
     * Central mapping table used by {@code DynamicDirector.update()}. Every constant of
     * {@link BattleMode} appears in exactly one branch below, and this switch deliberately has
     * no {@code default} — confirmed by compiling against the real (decompiled) 19-constant
     * {@code BattleMode} enum, so if a future Pixelmon update adds a new constant, this fails to
     * <i>compile</i> instead of silently mapping the new mode to {@link #IDLE}.
     *
     * <p>{@link #WAITING}/{@link #MAIN_MENU} map to {@link #IDLE} here, but {@code
     * DynamicDirector} refines that further using animation-in-flight detection (Considerations
     * H-5) before treating it as the final phase for the tick — {@code ticksSincePicked > 0}
     * alone is not a reliable signal for "still executing" past its 50-tick window.
     */
    static BattlePhase fromBattleMode(BattleMode mode) {
        return switch (mode) {
            case WAITING, MAIN_MENU -> IDLE;
            case CHOOSE_ATTACK, CHOOSE_POKEMON, CHOOSE_BAG, CHOOSE_TARGETS,
                 USE_BAG, APPLY_TO_POKEMON -> COMMAND_SELECTION;
            case ENFORCED_SWITCH -> FAINT_SWITCH;
            case ENFORCED_REVIVE -> REVIVE;
            case MEGA_EVOLUTION -> TRANSFORM_SEQUENCE;
            case LEVEL_UP, YES_NO_FORFEIT, YES_NO_REPLACE_MOVE, CHOOSE_ETHER,
                 CHOOSE_RELEARN_MOVE, CHOOSE_TUTOR,
                 REPLACE_ATTACK, REPLACE_ATTACK_EXTERNAL -> TRANSITIONAL;
        };
    }
}
