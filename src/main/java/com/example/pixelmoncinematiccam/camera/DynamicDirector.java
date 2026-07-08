package com.example.pixelmoncinematiccam.camera;

import java.util.UUID;

import javax.annotation.Nullable;

import com.example.pixelmoncinematiccam.camera.target.TargetHandler;
import com.example.pixelmoncinematiccam.config.CameraConfig;
import com.pixelmonmod.pixelmon.api.battles.BattleMode;
import com.pixelmonmod.pixelmon.client.camera.target.CameraTarget;
import com.pixelmonmod.pixelmon.client.camera.target.CameraTargetEntity;
import com.pixelmonmod.pixelmon.client.gui.battles.ClientBattleManager;
import com.pixelmonmod.pixelmon.client.gui.battles.PixelmonClientData;
import com.pixelmonmod.pixelmon.client.gui.battles.animation.ClientBattleAnimationFactory;
import com.pixelmonmod.pixelmon.client.gui.battles.animation.type.SwitchAnimation;
import com.pixelmonmod.pixelmon.entities.pixelmon.PixelmonEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * The state machine. Owns the current {@link BattlePhase}, decides when to emit a new
 * {@link CameraTransition}, and exposes the current desired {@link CameraState} to
 * {@code CinematicCameraMovement} every render frame. Does not touch {@code ClientProxy.camera} /
 * {@code CameraEntity} directly — that boundary belongs to {@code CinematicCameraMovement} so
 * this class stays testable as pure state-transition logic (see Blueprint 2.4, 3.2, and
 * Considerations H-1, H-5, H-6, H-7, H-9, M-3).
 *
 * <p>Must be {@link #update(ClientBattleManager)}-ed once per game tick, called AFTER {@code
 * ClientBattleManager}'s own tick has run for the frame (Considerations M-3) so {@code
 * getMode()}/{@code battleTurn} are fresh.
 */
public final class DynamicDirector {

    private final TargetHandler targetHandler;
    private final CameraShake shake = new CameraShake();

    /**
     * The rotating "shots" the idle camera cycles through, like a real battle camera cutting
     * between angles: a wide orbit around the midpoint, then closer orbits focused on each side's
     * Pokemon. Each focus shot offsets the shared orbit angle so consecutive cuts land on a
     * visibly different bearing rather than the same compass direction every time.
     */
    private static final int IDLE_SHOT_ORBIT_MID = 0;
    private static final int IDLE_SHOT_FOCUS_PLAYER = 1;
    private static final int IDLE_SHOT_FOCUS_ENEMY = 2;
    private static final int IDLE_SHOT_COUNT = 3;

    private BattlePhase currentPhase = BattlePhase.IDLE;
    @Nullable
    private CameraTransition activeTransition;
    @Nullable
    private CameraState settledState;
    private double idleOrbitAngleDegrees;
    private int idleShotIndex = IDLE_SHOT_ORBIT_MID;
    private int ticksInCurrentIdleShot;
    private int ticksInCurrentPhase;
    private int lastObservedBattleTurn = -1;
    private int impactHoldTicksRemaining;
    @Nullable
    private UUID currentActingPokemonUuid;
    @Nullable
    private UUID pendingImpactTargetUuid;
    /** The Pokemon the current ACTION_EXECUTION sweep was built for; see the re-sweep rule in {@link #update}. */
    @Nullable
    private UUID sweepActingUuid;

    public DynamicDirector(TargetHandler targetHandler) {
        this.targetHandler = targetHandler;
    }

    // ------------------------------------------------------------------
    // Phase resolution (Blueprint 3.2, corrected per H-1 / H-5 / H-6 / H-7)
    // ------------------------------------------------------------------

    public void update(ClientBattleManager battleManager) {
        BattlePhase mapped;

        if (battleManager.battleEnded) {
            mapped = BattlePhase.BATTLE_END;
        } else {
            boolean turnJustEnded = battleManager.battleTurn != lastObservedBattleTurn;
            lastObservedBattleTurn = battleManager.battleTurn;

            UUID actingUuid = findActingPokemonUuid(battleManager);
            currentActingPokemonUuid = actingUuid;

            if (turnJustEnded && currentPhase == BattlePhase.ACTION_EXECUTION) {
                // H-6: turn-end edge trigger. UpdateTurnPacket bumps battleTurn on the client;
                // diffing the public field each tick is sufficient (no mixin needed for this
                // specific purpose — see mixin/UpdateTurnPacketMixin.java's header for the
                // higher-precision alternative, not used here).
                mapped = BattlePhase.IDLE;
            } else {
                BattleMode mode = battleManager.getMode(); // H-1: must use getMode(), not the private AtomicReference field
                mapped = BattlePhase.fromBattleMode(mode);

                // H-5: ticksSincePicked > 0 is not a valid "still executing" signal past its
                // 50-tick window. Detect the actual action-execution window via animation-in-flight instead.
                if (mode == BattleMode.WAITING && actingUuid != null) {
                    mapped = BattlePhase.ACTION_EXECUTION;
                }
            }

            if (impactHoldTicksRemaining > 0) {
                mapped = BattlePhase.IMPACT_REACTION;
            } else if (battleManager.megaEvolving || battleManager.dynamaxing || battleManager.hasUltraBurst) {
                mapped = BattlePhase.TRANSFORM_SEQUENCE;
            }
        }

        // Minimum shot hold: the phase detector re-evaluates every tick, and several signals it
        // reads legitimately flap on a ~1-second timescale (brief gaps between queued battle
        // animations flip ACTION_EXECUTION/IDLE; a single hit's crit/damage/effectiveness arrive
        // as separate impact packets; the turn boundary lands mid-animation). Without a hold,
        // each flap re-cut the camera to a new angle — second-to-second whiplash. The gate below
        // suppresses forcible re-cuts until the current shot has been held MIN_SHOT_HOLD_TICKS
        // (default 3s). Suppression needs no queue: `mapped` is recomputed from live state every
        // tick, so a still-relevant phase change simply applies on the first tick after the hold
        // expires, and a transient one (animation gap, expired impact) evaporates on its own.
        // Impacts stay felt regardless — onImpact() triggers CameraShake immediately and
        // independently of any phase change, so a suppressed IMPACT_REACTION still shakes.
        //
        // BATTLE_END is exempt: CameraEntityMixin's removal-deferral window (Considerations C-3)
        // is measured against being IN the BATTLE_END phase, so delaying entry would eat into —
        // or entirely consume — the graceful pull-back it exists to protect.
        //
        // In-flight barrier: a camera move that is still animating may never be interrupted by a
        // new one (again, battle end excepted). The hold gate alone doesn't guarantee this — it
        // measures how long the PHASE has been held, not whether the glide has finished, and the
        // two only coincide when min_shot_hold_ticks happens to equal the glide duration. With
        // the barrier, an interrupting action simply waits: `mapped` is recomputed from live
        // state every tick, so the moment the glide settles (and the hold is satisfied) the
        // still-relevant change applies, and a stale one evaporates.
        int minHoldTicks = CameraConfig.MIN_SHOT_HOLD_TICKS.getAsInt();
        boolean transitionInFlight = activeTransition != null;
        if (mapped != currentPhase) {
            if (mapped == BattlePhase.BATTLE_END
                    || (!transitionInFlight && ticksInCurrentPhase >= minHoldTicks)) {
                transitionTo(mapped, battleManager);
            }
        } else if (mapped == BattlePhase.ACTION_EXECUTION
                && !transitionInFlight
                && currentActingPokemonUuid != null
                && !currentActingPokemonUuid.equals(sweepActingUuid)
                && ticksInCurrentPhase >= minHoldTicks) {
            // Re-sweep rule: consecutive moves by DIFFERENT Pokemon in the same turn never leave
            // ACTION_EXECUTION, so without this the second attacker would inherit the first
            // attacker's settled end-of-sweep framing. Once the hold expires, build a fresh sweep
            // for the new attacker — still gated and barrier-checked, so it can't contribute to
            // the whiplash.
            transitionTo(BattlePhase.ACTION_EXECUTION, battleManager);
        }
        if (currentPhase == BattlePhase.IDLE) {
            updateIdleRoam();
        }
        advanceCurrentPhase();
    }

    /**
     * Continuous idle camerawork. Two bugs in the original implementation made the idle camera
     * freeze staring at wherever it spawned (typically hovering over the player at battle start):
     * <ol>
     *   <li>{@link #currentPhase} initializes to {@link BattlePhase#IDLE}, so at battle start
     *       {@code mapped == currentPhase} and {@link #transitionTo} never fired — no camera
     *       state was ever built for the opening idle period at all;</li>
     *   <li>even when a transition into IDLE did fire (e.g. after a turn), it sampled the orbit
     *       at a single instant and then settled — {@link #idleOrbitAngleDegrees} kept
     *       accumulating but nothing ever re-sampled it, so the "orbit" was one static point.</li>
     * </ol>
     * This method fixes both by recomputing the current idle shot every tick while no transition
     * is in flight: the orbit genuinely pans (the angle advances each tick in
     * {@link #advanceCurrentPhase}), moving Pokemon are tracked live, and every
     * {@code IDLE_CUT_INTERVAL_SEC} seconds the camera hard-cuts to the next shot in the cycle
     * (mid-orbit, player focus, enemy focus) — cuts, not dollies, since flying the camera through
     * the arena between shots reads as a mistake where a cut reads as cinematography.
     *
     * <p>Per-tick refresh smooths toward the freshly computed shot with
     * {@code CameraConfig.SMOOTHING_WEIGHT} (exponential follow — the Blueprint 2.3.3 behavior,
     * and the first actual consumer of that config value), except across a cut or when nothing
     * is settled yet, where it snaps. If no shot's anchor is resolvable yet (battle just started,
     * Pokemon entities not spawned — Blueprint 6.3), the camera simply holds its last pose and
     * retries next tick, so idle camerawork kicks in the moment the first anchor resolves.
     */
    private void updateIdleRoam() {
        ticksInCurrentIdleShot++;
        boolean justCut = false;
        // Floor the idle cut interval at both 1s and the global minimum shot hold, so a low
        // cut_interval_sec config value can't reintroduce sub-hold whiplash via idle cuts.
        int cutIntervalTicks = Math.max(Math.max(20, CameraConfig.MIN_SHOT_HOLD_TICKS.getAsInt()),
                (int) (CameraConfig.IDLE_CUT_INTERVAL_SEC.getAsDouble() * 20.0));
        if (ticksInCurrentIdleShot >= cutIntervalTicks) {
            ticksInCurrentIdleShot = 0;
            idleShotIndex = (idleShotIndex + 1) % IDLE_SHOT_COUNT;
            justCut = true;
        }

        if (activeTransition != null) {
            return; // let the entry dolly into IDLE finish; roaming takes over once it settles
        }

        CameraState shot = buildIdleShotState();
        if (shot == null) {
            return; // no anchor resolvable yet — hold pose, retry next tick
        }
        if (justCut || settledState == null) {
            settledState = shot;
        } else {
            settledState = CameraState.lerp(settledState, shot, (float) CameraConfig.SMOOTHING_WEIGHT.getAsDouble());
        }
    }

    /**
     * The current idle shot's camera state, with fallback: if the scheduled shot's anchor isn't
     * resolvable (e.g. enemy entity mid-switch), fall back through the other shots rather than
     * returning nothing — some idle framing always beats a frozen camera.
     */
    @Nullable
    private CameraState buildIdleShotState() {
        CameraState state = buildIdleShot(idleShotIndex);
        for (int fallback = 0; state == null && fallback < IDLE_SHOT_COUNT; fallback++) {
            if (fallback != idleShotIndex) {
                state = buildIdleShot(fallback);
            }
        }
        return state;
    }

    @Nullable
    private CameraState buildIdleShot(int shotIndex) {
        return switch (shotIndex) {
            case IDLE_SHOT_FOCUS_PLAYER -> buildOrbitShot(targetHandler.getPlayerTarget(), 0.6, 0.5, 120.0);
            case IDLE_SHOT_FOCUS_ENEMY -> buildOrbitShot(targetHandler.getEnemyTarget(), 0.6, 0.5, 240.0);
            default -> buildOrbitShot(targetHandler.getMidTarget(), 1.0, 1.0, 0.0);
        };
    }

    @Nullable
    private CameraState buildOrbitShot(@Nullable CameraTarget target, double radiusScale, double altitudeScale, double angleOffsetDegrees) {
        if (target == null || !target.isValidTarget()) {
            return null;
        }
        Vec3 focus = target.get();
        Vec3 pos = PathInterpEngine.orbitPosition(focus,
                CameraConfig.IDLE_ORBIT_RADIUS.getAsDouble() * radiusScale,
                CameraConfig.IDLE_ALTITUDE_OFFSET.getAsDouble() * altitudeScale,
                idleOrbitAngleDegrees + angleOffsetDegrees);
        return lookingAt(pos, focus, (float) CameraConfig.DEFAULT_FOV.getAsDouble());
    }

    /**
     * Scans every currently-displayed Pokemon on both sides for one with an active client-side
     * animation, per {@link ClientBattleAnimationFactory#hasActiveAnimation(UUID)}. Returns the
     * first match, or {@code null} if nothing is animating.
     */
    @Nullable
    private static UUID findActingPokemonUuid(ClientBattleManager battleManager) {
        UUID found = findActingPokemonUuid(battleManager.displayedOurPokemon);
        if (found != null) {
            return found;
        }
        found = findActingPokemonUuid(battleManager.displayedAllyPokemon);
        if (found != null) {
            return found;
        }
        return findActingPokemonUuid(battleManager.displayedEnemyPokemon);
    }

    @Nullable
    private static UUID findActingPokemonUuid(@Nullable PixelmonClientData[] group) {
        if (group == null) {
            return null;
        }
        for (PixelmonClientData data : group) {
            // A queued SwitchAnimation (Pokemon being swapped in/out) is excluded: it satisfies
            // hasActiveAnimation() just like an attack does, which used to whip the camera into a
            // full 0.6s strike sweep for a mere Pokemon swap. A switch isn't an attack — with it
            // excluded, the phase stays IDLE/COMMAND and the idle roam's exponential smoothing
            // tracks the incoming Pokemon gently instead.
            if (data != null && data.pokemonUUID != null
                    && ClientBattleAnimationFactory.hasActiveAnimation(data.pokemonUUID)
                    && !ClientBattleAnimationFactory.hasActiveAnimationOfType(data.pokemonUUID, SwitchAnimation.class)) {
                return data.pokemonUUID;
            }
        }
        return null;
    }

    /**
     * Injects an impact beat (from the server-confirmed {@code CameraImpactPacket}) without
     * waiting for the next {@link #update} poll. {@code targetUuid} is the Pokemon that was
     * actually hit — carried by the packet so {@link #resolveImpactDefender} can frame the true
     * defender instead of guessing "the enemy" (which is wrong whenever the player's own side
     * takes the hit). The phase flip to {@link BattlePhase#IMPACT_REACTION} itself happens on the
     * next {@link #update} call, so all phase-state mutation stays confined to that single
     * per-tick entry point.
     */
    public void onImpact(ImpactType type, UUID targetUuid) {
        shake.trigger(type);
        pendingImpactTargetUuid = targetUuid;
        impactHoldTicksRemaining = CameraConfig.IMPACT_REACTION_HOLD_TICKS.getAsInt();
    }

    // ------------------------------------------------------------------
    // Per-phase CameraState construction (Blueprint 2.4 per-state configs)
    // ------------------------------------------------------------------

    /**
     * Builds the target {@link CameraState} for a phase using {@link #targetHandler}'s anchors.
     * Returns {@code null} if the required anchor isn't resolvable yet (Blueprint 6.3) — the
     * caller must skip the transition and retry next tick rather than transition to garbage.
     * {@link BattlePhase#ACTION_EXECUTION} is intentionally not handled here — it needs a
     * multi-waypoint {@link CameraTransition}, not a single state; see
     * {@link #buildActionExecutionTransition}.
     */
    @Nullable
    private CameraState buildTargetStateFor(BattlePhase phase, ClientBattleManager battleManager) {
        return switch (phase) {
            case IDLE -> buildIdleShotState(); // same shot the per-tick roam (updateIdleRoam) will
                                                // continue from, so the entry dolly and the roam agree
            case COMMAND_SELECTION -> {
                CameraTarget p = targetHandler.getPlayerTarget();
                CameraTarget e = targetHandler.getEnemyTarget();
                if (p == null || e == null || !p.isValidTarget()) {
                    yield null;
                }
                Vec3 forward = e.get().subtract(p.get()).normalize();
                Vec3 pos = p.get().subtract(forward.scale(3.0)).add(new Vec3(0, 2.0, 0));
                yield lookingAt(pos, e.get(), (float) CameraConfig.COMMAND_FOV.getAsDouble());
            }
            case IMPACT_REACTION -> {
                CameraTarget defender = resolveImpactDefender(battleManager);
                if (defender == null || !defender.isValidTarget()) {
                    yield null;
                }
                Vec3 pos = defender.get().add(new Vec3(0, 0, CameraConfig.IMPACT_CLOSE_RADIUS.getAsDouble()));
                yield lookingAt(pos, defender.get(), (float) CameraConfig.IMPACT_FOV_SPIKE.getAsDouble());
            }
            case FAINT_SWITCH -> {
                CameraTarget mid = targetHandler.getMidTarget();
                if (mid == null) {
                    yield null;
                }
                Vec3 pos = mid.get().add(new Vec3(0, 4.0, 8.0));
                yield lookingAt(pos, mid.get(), (float) CameraConfig.DEFAULT_FOV.getAsDouble());
            }
            case REVIVE -> buildTargetStateFor(BattlePhase.IMPACT_REACTION, battleManager); // reuse close framing; different shake preset per M-5
            case TRANSFORM_SEQUENCE -> buildTargetStateFor(BattlePhase.COMMAND_SELECTION, battleManager); // dramatic OTS push-in, per Blueprint note
            case TRANSITIONAL -> settledState; // freeze — do not recompute (BattlePhase.java doc comment)
            case BATTLE_END -> {
                CameraTarget field = targetHandler.getFieldTarget();
                if (field == null) {
                    yield null; // Blueprint 6.3 fallback: caller frames the player instead
                }
                Vec3 pos = field.get().add(new Vec3(0, CameraConfig.BATTLE_END_ELEVATION.getAsDouble(), CameraConfig.BATTLE_END_PULLBACK_RADIUS.getAsDouble()));
                yield lookingAt(pos, field.get(), (float) CameraConfig.BATTLE_END_FOV.getAsDouble());
            }
            case ACTION_EXECUTION -> null; // handled by buildActionExecutionTransition() instead
        };
    }

    /**
     * The impact-reaction close-up should frame whichever Pokemon was actually hit, not always
     * the enemy — if the player's own Pokemon is the one taking damage, the enemy target would be
     * the wrong anchor entirely. Resolves directly to the live entity behind {@link
     * #pendingImpactTargetUuid} (set by {@link #onImpact}) rather than going through {@link
     * TargetHandler}'s player/enemy split, since impact framing cares about "this specific
     * Pokemon", not "which side". Falls back to {@link TargetHandler#getEnemyTarget()} if no
     * impact UUID is pending or it fails to resolve (e.g. {@code onImpact} hasn't been wired to a
     * real network packet yet).
     */
    private CameraTarget resolveImpactDefender(ClientBattleManager battleManager) {
        if (pendingImpactTargetUuid != null) {
            PixelmonEntity entity = battleManager.getEntity(pendingImpactTargetUuid);
            if (entity != null && entity.isAlive()) {
                return new CameraTargetEntity(entity);
            }
        }
        CameraTarget enemy = targetHandler.getEnemyTarget();
        return enemy != null ? enemy : targetHandler.getPlayerTarget();
    }

    /**
     * Builds the action-execution sweep: behind the attacker to behind the defender. Uses a
     * Catmull-Rom path via {@link CameraTransition#sweepBehindTargets} rather than a single
     * target state.
     */
    @Nullable
    private CameraTransition buildActionExecutionTransition(ClientBattleManager battleManager) {
        UUID actingUuid = currentActingPokemonUuid;
        boolean actingIsEnemy = actingUuid != null
                && battleManager.getPokemon(actingUuid) != null
                && battleManager.isEnemyPokemon(battleManager.getPokemon(actingUuid));

        CameraTarget attacker = actingIsEnemy ? targetHandler.getEnemyTarget() : targetHandler.getPlayerTarget();
        CameraTarget defender = actingIsEnemy ? targetHandler.getPlayerTarget() : targetHandler.getEnemyTarget();
        if (attacker == null || defender == null || !attacker.isValidTarget() || !defender.isValidTarget()) {
            return null;
        }

        Vec3 attackerPos = attacker.get();
        Vec3 defenderPos = defender.get();
        Vec3 forward = defenderPos.subtract(attackerPos);
        if (forward.lengthSqr() < 1.0e-6) {
            return null; // attacker and defender coincide; nothing sane to sweep between
        }
        forward = forward.normalize();

        Vec3 attackerAnchor = attackerPos.subtract(forward.scale(3.0)).add(new Vec3(0, 2.0, 0));
        Vec3 defenderAnchor = defenderPos.add(forward.scale(3.0)).add(new Vec3(0, 2.0, 0));

        float startFov = (float) CameraConfig.DEFAULT_FOV.getAsDouble();
        float endFov = (float) CameraConfig.ACTION_FOV_MIN.getAsDouble();
        CameraState startState = lookingAt(attackerAnchor, defenderPos, startFov);
        CameraState endState = lookingAt(defenderAnchor, defenderPos, endFov);

        int durationTicks = CameraConfig.ACTION_STRIKE_DURATION_TICKS.getAsInt();
        return CameraTransition.sweepBehindTargets(attackerAnchor, defenderAnchor,
                startState.yaw(), startState.pitch(), endState.yaw(), endState.pitch(),
                startFov, endFov, durationTicks, CameraConfig.EASING_TYPE.get());
    }

    /**
     * Ticks-long dolly duration for phases whose {@link CameraState} is a single fixed target.
     *
     * <p>Every single-target reframe now shares {@code RETURN_DOLLY_DURATION_TICKS} (default 60 =
     * 3s, ease-in-out via the configured easing). The per-phase fast values this started with —
     * 4 ticks for the impact close-up, 8 for command selection, 20 for idle/faint returns — each
     * individually read as "an instant sharp snap" in play (impact on every hit taken, command on
     * every menu open including Pokemon swaps, returns after sweeps), and fixing them one at a
     * time just moved the complaint to the next-fastest one. The only intentionally fast move
     * left is the ACTION_EXECUTION strike sweep, which is a tracking move, not a reframe.
     */
    private static int transitionDurationFor(BattlePhase phase) {
        return switch (phase) {
            case COMMAND_SELECTION, TRANSFORM_SEQUENCE, IMPACT_REACTION, REVIVE,
                 IDLE, FAINT_SWITCH -> CameraConfig.RETURN_DOLLY_DURATION_TICKS.getAsInt();
            case BATTLE_END -> 40; // Blueprint 2.4: "slow pull-back"
            case TRANSITIONAL, ACTION_EXECUTION -> 1; // unused: TRANSITIONAL freezes, ACTION_EXECUTION uses its own duration
        };
    }

    /**
     * Swaps {@link #currentPhase}, builds and queues the appropriate {@link CameraTransition},
     * and resets {@link #ticksInCurrentPhase}. This is the only place {@link #currentPhase} is mutated.
     */
    private void transitionTo(BattlePhase next, ClientBattleManager battleManager) {
        if (next == BattlePhase.TRANSITIONAL) {
            // Freeze on whatever is currently settled — do not build a new transition.
            activeTransition = null;
            currentPhase = next;
            ticksInCurrentPhase = 0;
            return;
        }

        if (next == BattlePhase.ACTION_EXECUTION) {
            CameraTransition sweep = buildActionExecutionTransition(battleManager);
            if (sweep == null) {
                return; // anchors not resolvable yet; retry next tick, don't corrupt state
            }
            activeTransition = sweep;
            sweepActingUuid = currentActingPokemonUuid; // for update()'s re-sweep rule
        } else {
            CameraState target = buildTargetStateFor(next, battleManager);
            if (target == null) {
                return; // anchor not resolvable yet (Blueprint 6.3); retry next tick
            }
            CameraState from = settledState != null ? settledState : target;
            activeTransition = CameraTransition.dollyTo(from, target, transitionDurationFor(next), CameraConfig.EASING_TYPE.get());
        }
        currentPhase = next;
        ticksInCurrentPhase = 0;
        if (next == BattlePhase.IDLE) {
            ticksInCurrentIdleShot = 0; // fresh shot clock on (re-)entering idle, so the first
                                         // cut doesn't fire early because of a stale counter
        }
    }

    /**
     * Advances shake decay, the idle orbit angle, per-phase tick counters, and the impact-overlay
     * countdown. Called once per game tick regardless of whether a phase transition happened this tick.
     */
    private void advanceCurrentPhase() {
        shake.tick();
        ticksInCurrentPhase++;
        if (activeTransition != null) {
            activeTransition.tick();
            // Settle completed transitions HERE, tick-driven, not only in getCurrentState():
            // that method is invoked from the movement's updatePosition(), which early-returns
            // whenever the camera entity is briefly invalid — if completion were detected only
            // there, a stuck activeTransition would hold the in-flight barrier (see update())
            // closed forever.
            if (activeTransition.isComplete()) {
                settledState = activeTransition.interpolate(0.0F);
                activeTransition = null;
            }
        }
        if (impactHoldTicksRemaining > 0) {
            impactHoldTicksRemaining--;
        }
        if (currentPhase == BattlePhase.IDLE) {
            idleOrbitAngleDegrees += CameraConfig.IDLE_ORBIT_SPEED.getAsDouble() / 20.0; // degrees per tick at 20 TPS
        }
    }

    /**
     * Sampled by {@code CinematicCameraMovement.updatePosition()}. Called exactly once per game
     * tick in this engine's actual calling convention (not per render frame — see that class's
     * javadoc), so {@code partialTicks} here is a fixed sub-tick offset rather than a live
     * per-frame value.
     */
    public CameraState getCurrentState(float partialTicks) {
        if (activeTransition != null) {
            CameraState state = activeTransition.interpolate(partialTicks);
            if (activeTransition.isComplete()) {
                settledState = state;
                activeTransition = null;
            }
            return state;
        }
        return settledState;
    }

    public CameraShake getShake() {
        return shake;
    }

    public BattlePhase getCurrentPhase() {
        return currentPhase;
    }

    /**
     * The Pokemon whose move was resolved as animating on the most recent {@link #update} call,
     * or {@code null} if none was. Read by {@code CinematicCameraController} to drive {@code
     * TargetHandler.update()} — note this is necessarily one tick behind {@link #currentPhase} in
     * the controller's per-tick call order (target handler is updated using last tick's resolved
     * acting UUID, then the director resolves this tick's), which is an accepted minor lag given
     * camera smoothing already averages across ticks.
     */
    @Nullable
    public UUID getCurrentActingPokemonUuid() {
        return currentActingPokemonUuid;
    }

    public int getTicksInCurrentPhase() {
        return ticksInCurrentPhase;
    }

    /**
     * Escape hatch for {@code UpdateTurnPacketMixin}'s higher-precision turn-end signal
     * (Considerations H-6, optional path — not used by default since {@link #update} already
     * polls {@code battleTurn} itself).
     */
    public void forceTransitionTo(BattlePhase phase, ClientBattleManager battleManager) {
        transitionTo(phase, battleManager);
    }

    /**
     * Builds a {@link CameraState} by computing yaw/pitch for an eye position looking at a
     * target point, mirroring the math in {@code CameraEntity.smoothLookAt()} (reused
     * conceptually, not by calling the entity method, since only the angle VALUES are wanted
     * here — {@code CinematicCameraMovement} is the only place that actually mutates the camera entity).
     *
     * <p>The raw aim is then pitched down by {@link #hudFramingPitchOffsetDegrees} so the subject
     * lands centered in the visible region ABOVE Pixelmon's bottom battle HUD instead of dead
     * screen-center (where the HUD's bottom-82-GUI-unit strip obscures it). Applied here, at the
     * single choke point every phase's framing goes through, so the lift is uniform across idle
     * orbits, command selection, sweeps, impacts, and the battle-end pull-back — the HUD is
     * on-screen for all of them.
     */
    private static CameraState lookingAt(Vec3 eyePos, Vec3 lookTarget, float fov) {
        double dx = lookTarget.x - eyePos.x;
        double dy = lookTarget.y - eyePos.y;
        double dz = lookTarget.z - eyePos.z;
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);
        float pitch = Mth.wrapDegrees((float) (-(Mth.atan2(dy, horizontalDist) * 180.0 / Math.PI)));
        float yaw = Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * 180.0 / Math.PI) - 90.0F);
        pitch = Mth.clamp(pitch + hudFramingPitchOffsetDegrees(fov), -90.0F, 90.0F);
        return new CameraState(eyePos, yaw, pitch, fov);
    }

    /**
     * How many degrees to pitch the camera DOWN so the aimed-at subject appears centered in the
     * screen region above the battle HUD.
     *
     * <p>Geometry, derived from Pixelmon's own HUD drawing code ({@code
     * battleScreens/BattleScreen.renderBackground()}: full-width background strip at {@code
     * height - 82.1F}, height {@code 83.1F} — i.e. the bottom {@code ~82} GUI-scaled units, which
     * is what {@code CameraConfig.FRAMING_HUD_HEIGHT_GUI_UNITS} defaults to):
     * <ul>
     *   <li>Let {@code f} = HUD height as a fraction of the GUI-scaled screen height (computed
     *       live from {@code Window#getGuiScaledHeight()}, since GUI Scale changes the fraction —
     *       82/360 ≈ 23% at 1080p scale 3, 82/540 ≈ 15% at scale 2).</li>
     *   <li>The visible strip above the HUD spans the top {@code 1-f} of the screen; its center
     *       sits {@code f/2} of the screen height ABOVE true screen center — which is {@code f}
     *       as a fraction of the screen's HALF-height.</li>
     *   <li>Under perspective projection, a point at vertical angle {@code θ} off the view axis
     *       projects to {@code tan(θ)/tan(vfov/2)} of half-height from center, so the required
     *       aim-down angle is {@code θ = atan(f · tan(vfov/2))}.</li>
     *   <li>Minecraft pitch (+XRot) is downward; aiming below the subject by {@code θ} raises the
     *       subject on screen by exactly the desired amount.</li>
     * </ul>
     */
    private static float hudFramingPitchOffsetDegrees(float fov) {
        double hudGuiUnits = CameraConfig.FRAMING_HUD_HEIGHT_GUI_UNITS.getAsDouble();
        if (hudGuiUnits <= 0) {
            return 0.0F;
        }
        int guiScaledHeight = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        if (guiScaledHeight <= 0) {
            return 0.0F;
        }
        // Clamp the fraction: at absurdly small windows / huge GUI scales the HUD can near-fill
        // the screen, and lifting the aim by most of the FOV would point the camera at the sky.
        double hudFraction = Math.min(hudGuiUnits / guiScaledHeight, 0.45);
        double offsetRadians = Math.atan(hudFraction * Math.tan(Math.toRadians(fov / 2.0)));
        return (float) Math.toDegrees(offsetRadians);
    }
}
