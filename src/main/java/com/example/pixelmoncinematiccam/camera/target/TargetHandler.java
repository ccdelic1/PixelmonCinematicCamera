package com.example.pixelmoncinematiccam.camera.target;

import java.util.UUID;

import javax.annotation.Nullable;

import com.example.pixelmoncinematiccam.camera.BattlePhase;
import com.pixelmonmod.pixelmon.client.camera.target.CameraTarget;
import com.pixelmonmod.pixelmon.client.camera.target.CameraTargetEntity;
import com.pixelmonmod.pixelmon.client.camera.target.CameraTargetLocation;
import com.pixelmonmod.pixelmon.client.gui.battles.ClientBattleManager;
import com.pixelmonmod.pixelmon.client.gui.battles.PixelmonClientData;
import com.pixelmonmod.pixelmon.entities.pixelmon.PixelmonEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Maintains the four camera anchors (T_p, T_e, T_mid, T_field) as plain {@link Vec3} snapshots
 * wrapped in Pixelmon's own {@link CameraTarget} interface — deliberately NOT spawned
 * {@code Marker} entities, per the Blueprint deviation documented below.
 *
 * <p><b>Deviation from the Blueprint (see Considerations C-2, M-7):</b> Blueprint 2.2 proposes
 * spawning 4 client-side {@code net.minecraft.world.entity.Marker} entities. Reading the actual
 * 1.21.1 {@code Marker} source confirms {@code Marker.getAddEntityPacket()} unconditionally
 * throws {@code IllegalStateException("Markers should never be sent")} (only reached by the
 * server's entity-tracking sync path, so a purely client-local spawn likely never hits it — but
 * {@code Marker.tick()} is also a no-op, meaning it buys nothing over a plain {@code Vec3} while
 * adding an entity-lifecycle leak risk on every battle-end path, including abnormal ones). This
 * class instead uses {@link CameraTargetLocation} (already exists in Pixelmon, immutable x/y/z,
 * {@code isValidTarget()} always {@code true}) for T_mid/T_field, and {@link CameraTargetEntity}
 * wrapping the live {@link PixelmonEntity} for T_p/T_e whenever exactly one entity resolves them
 * (falling back to a {@link CameraTargetLocation} snapshot of the last known position otherwise —
 * Considerations M-8/6.2).
 *
 * <p><b>Multi-battle support (Considerations M-9):</b> in 2v2+, {@code displayedOurPokemon}/
 * {@code displayedAllyPokemon}/{@code displayedEnemyPokemon} can each hold more than one Pokemon.
 * During {@link BattlePhase#ACTION_EXECUTION} with a known acting Pokemon UUID, that specific
 * Pokemon's side becomes a single live {@link CameraTargetEntity}; every other phase (and the
 * non-acting side during ACTION_EXECUTION) uses the average eye-position of all alive on-display
 * Pokemon for that side, wrapped as a {@link CameraTargetLocation} snapshot.
 *
 * <p>A plain POJO ticked by {@code CinematicCameraController} — not a {@code CameraScreen}/
 * {@code CameraEntity} subsystem itself.
 */
public final class TargetHandler {

    @Nullable
    private Vec3 lastKnownPlayerPos;
    @Nullable
    private Vec3 lastKnownEnemyPos;
    @Nullable
    private Entity currentPlayerEntity;
    @Nullable
    private Entity currentEnemyEntity;

    @Nullable
    private Vec3 fieldCenter;
    private boolean fieldCenterInitialized;

    /** Resets per-battle state. Call once when a battle is detected starting. */
    public void onBattleStart() {
        lastKnownPlayerPos = null;
        lastKnownEnemyPos = null;
        currentPlayerEntity = null;
        currentEnemyEntity = null;
        fieldCenter = null;
        fieldCenterInitialized = false;
    }

    /** Clears per-battle state. Call once when a battle is detected ending. */
    public void onBattleEnd() {
        onBattleStart();
    }

    /**
     * Recomputes all four anchors from current battle state. Must be called after
     * {@code ClientBattleManager}'s own tick has run for the frame, so the data read here is
     * fresh (see Considerations M-3 on tick ordering).
     *
     * @param currentPhase       the phase the director resolved for this tick
     * @param actingPokemonUuid  the specific Pokemon whose move is animating, or {@code null} if
     *                           not in {@link BattlePhase#ACTION_EXECUTION} or not yet known
     */
    public void update(ClientBattleManager battleManager, BattlePhase currentPhase, @Nullable UUID actingPokemonUuid) {
        PixelmonClientData actingData = actingPokemonUuid == null ? null : battleManager.getPokemon(actingPokemonUuid);
        boolean actingIsEnemy = actingData != null && battleManager.isEnemyPokemon(actingData);

        currentPlayerEntity = null;
        currentEnemyEntity = null;
        Vec3 playerPos;
        Vec3 enemyPos;

        if (currentPhase == BattlePhase.ACTION_EXECUTION && actingData != null && !actingIsEnemy) {
            Entity actingEntity = resolveAliveEntity(battleManager, actingPokemonUuid);
            if (actingEntity != null) {
                currentPlayerEntity = actingEntity;
                playerPos = eyePosition(actingEntity);
            } else {
                playerPos = averageEyePosition(battleManager, battleManager.displayedOurPokemon, battleManager.displayedAllyPokemon);
            }
            enemyPos = averageEyePosition(battleManager, battleManager.displayedEnemyPokemon);
        } else if (currentPhase == BattlePhase.ACTION_EXECUTION && actingIsEnemy) {
            Entity actingEntity = resolveAliveEntity(battleManager, actingPokemonUuid);
            if (actingEntity != null) {
                currentEnemyEntity = actingEntity;
                enemyPos = eyePosition(actingEntity);
            } else {
                enemyPos = averageEyePosition(battleManager, battleManager.displayedEnemyPokemon);
            }
            playerPos = averageEyePosition(battleManager, battleManager.displayedOurPokemon, battleManager.displayedAllyPokemon);
        } else {
            playerPos = averageEyePosition(battleManager, battleManager.displayedOurPokemon, battleManager.displayedAllyPokemon);
            enemyPos = averageEyePosition(battleManager, battleManager.displayedEnemyPokemon);
        }

        // M-8/6.2: fall back to the last known snapshot rather than leaving an anchor with
        // nothing to look at when a Pokemon is mid-switch or briefly unresolvable.
        if (playerPos == null) {
            playerPos = lastKnownPlayerPos;
        }
        if (enemyPos == null) {
            enemyPos = lastKnownEnemyPos;
        }
        if (playerPos == null && enemyPos == null) {
            // Blueprint 6.3: no Pokemon visible yet at battle start. Callers must treat T_mid/
            // T_field as unresolved and hold on something else (e.g. the player) instead.
            return;
        }
        if (playerPos != null) {
            lastKnownPlayerPos = playerPos;
        }
        if (enemyPos != null) {
            lastKnownEnemyPos = enemyPos;
        }

        if (!fieldCenterInitialized && playerPos != null && enemyPos != null) {
            // Approximation: ground level is taken as the lower of the two eye positions' Y
            // rather than an actual raycast to the floor. Adequate for a static wide shot; revisit
            // with a real ground raycast if BATTLE_END framing looks off on sloped terrain.
            double groundY = Math.min(playerPos.y, enemyPos.y);
            fieldCenter = new Vec3((playerPos.x + enemyPos.x) / 2.0, groundY, (playerPos.z + enemyPos.z) / 2.0);
            fieldCenterInitialized = true;
        }
    }

    @Nullable
    public CameraTarget getPlayerTarget() {
        return resolveSideTarget(currentPlayerEntity, lastKnownPlayerPos);
    }

    @Nullable
    public CameraTarget getEnemyTarget() {
        return resolveSideTarget(currentEnemyEntity, lastKnownEnemyPos);
    }

    @Nullable
    public CameraTarget getMidTarget() {
        if (lastKnownPlayerPos == null || lastKnownEnemyPos == null) {
            return null;
        }
        return new CameraTargetLocation(
                (lastKnownPlayerPos.x + lastKnownEnemyPos.x) / 2.0,
                (lastKnownPlayerPos.y + lastKnownEnemyPos.y) / 2.0,
                (lastKnownPlayerPos.z + lastKnownEnemyPos.z) / 2.0);
    }

    @Nullable
    public CameraTarget getFieldTarget() {
        if (fieldCenter == null) {
            return null;
        }
        return new CameraTargetLocation(fieldCenter.x, fieldCenter.y, fieldCenter.z);
    }

    private static CameraTarget resolveSideTarget(@Nullable Entity liveEntity, @Nullable Vec3 fallbackPos) {
        if (liveEntity != null && liveEntity.isAlive()) {
            return new CameraTargetEntity(liveEntity);
        }
        if (fallbackPos == null) {
            return null;
        }
        return new CameraTargetLocation(fallbackPos.x, fallbackPos.y, fallbackPos.z);
    }

    @Nullable
    private static Entity resolveAliveEntity(ClientBattleManager battleManager, UUID uuid) {
        PixelmonEntity entity = battleManager.getEntity(uuid);
        return entity != null && entity.isAlive() ? entity : null;
    }

    /**
     * Averages the eye position of every alive, resolvable Pokemon across one or more
     * {@code PixelmonClientData} arrays (e.g. {@code displayedOurPokemon} + {@code
     * displayedAllyPokemon} together for "our side"). Returns {@code null} if none resolve.
     */
    @Nullable
    private static Vec3 averageEyePosition(ClientBattleManager battleManager, PixelmonClientData[]... groups) {
        double sumX = 0;
        double sumY = 0;
        double sumZ = 0;
        int count = 0;
        for (PixelmonClientData[] group : groups) {
            if (group == null) {
                continue;
            }
            for (PixelmonClientData data : group) {
                if (data == null || data.pokemonUUID == null) {
                    continue;
                }
                Entity entity = resolveAliveEntity(battleManager, data.pokemonUUID);
                if (entity == null) {
                    continue;
                }
                Vec3 eye = eyePosition(entity);
                sumX += eye.x;
                sumY += eye.y;
                sumZ += eye.z;
                count++;
            }
        }
        return count == 0 ? null : new Vec3(sumX / count, sumY / count, sumZ / count);
    }

    private static Vec3 eyePosition(Entity entity) {
        return new Vec3(entity.getX(), entity.getEyeY(), entity.getZ());
    }
}
