package com.example.pixelmoncinematiccam.network;

import java.util.UUID;

import com.example.pixelmoncinematiccam.camera.ImpactType;
import com.pixelmonmod.pixelmon.Pixelmon;
import com.pixelmonmod.pixelmon.api.events.PixelmonFaintEvent;
import com.pixelmonmod.pixelmon.api.events.battles.AttackEvent;
import com.pixelmonmod.pixelmon.api.pokemon.Pokemon;
import com.pixelmonmod.pixelmon.battles.BattleRegistry;
import com.pixelmonmod.pixelmon.battles.controller.BattleController;
import com.pixelmonmod.pixelmon.battles.controller.participants.BattleParticipant;
import com.pixelmonmod.pixelmon.battles.controller.participants.Spectator;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * SERVER-SIDE. Detects battle impacts and sends {@link CameraImpactPacket} to every player
 * watching that battle, so the client-side cinematic camera can trigger the correct shake/FOV
 * response (Blueprint 3.3 Option C, Considerations M-2).
 *
 * <p><b>Improvement over both the Blueprint and the Considerations doc:</b> both assumed a
 * server-side Mixin was required to observe {@code AttackEvent} (Blueprint 3.3 "Option C: ... Use
 * a server-side Mixin on AttackEvent.Damage"; Considerations M-2 "Create a server-side Mixin on
 * AttackEvent.Damage and AttackEvent.CriticalHit"). Reading {@code Pixelmon.java} directly shows
 * this is unnecessary — {@code Pixelmon.EVENT_BUS} (line 102: {@code public static final IEventBus
 * EVENT_BUS = BusBuilder.builder().build();}) is a plain, public, static NeoForge bus, the exact
 * same kind of object {@code NeoForge.EVENT_BUS} is. {@code AttackEvent} subclasses are published
 * onto it via {@code BattleController.publishEvent()} (an ordinary {@code
 * Pixelmon.EVENT_BUS.post(event)} call) — any mod can register an ordinary listener on it the same
 * way Pixelmon's own internals do, with zero Mixin involvement.
 *
 * <p><b>Corrected during implementation — the pseudocode draft guessed wrong here:</b> it assumed
 * {@code PixelmonFaintEvent.Post} was posted on {@code NeoForge.EVENT_BUS} "per Pixelmon's usual
 * convention for top-level gameplay events", flagged as needing verification. Tracing the actual
 * post call site ({@code PixelmonWrapper.java}, inside its faint-handling method: {@code
 * Pixelmon.EVENT_BUS.post(new PixelmonFaintEvent.Post(this.getPlayerOwner(), this));}) shows it's
 * posted on {@code Pixelmon.EVENT_BUS} too, same as {@code AttackEvent}. Registering {@code
 * onFaint} on {@code NeoForge.EVENT_BUS} as originally planned would have silently never fired —
 * exactly the same failure mode as Considerations C-4's FOV-bus mistake.
 */
public final class BattleImpactListener {

    private BattleImpactListener() {
    }

    /** Registers all listeners on {@code Pixelmon.EVENT_BUS}. Call once from server/common setup. */
    public static void register() {
        Pixelmon.EVENT_BUS.addListener(BattleImpactListener::onDamage);
        Pixelmon.EVENT_BUS.addListener(BattleImpactListener::onCriticalHit);
        Pixelmon.EVENT_BUS.addListener(BattleImpactListener::onTypeEffectiveness);
        Pixelmon.EVENT_BUS.addListener(BattleImpactListener::onFaint);
        // BattleMessageEvent (status-condition wobble, Blueprint 1.3) intentionally NOT wired —
        // see the note above onBattleMessage-equivalent logic below for why.
    }

    /**
     * {@code AttackEvent.Damage} carries {@code willBeFatal()} (computed from {@code
     * target.getHealth()} vs {@code damage}) — this derives {@code willFaint} for the packet
     * without needing a separate {@code PixelmonFaintEvent} round-trip for the common "this hit
     * was fatal" case. {@link #onFaint} still covers faints NOT caused by a direct attack (e.g.
     * chip damage from a status condition between turns).
     *
     * <p>{@code event.target}/{@code event.user} are {@code PixelmonWrapper extends Pokemon}, so
     * {@code getUUID()} resolves through to {@code Pokemon#getUUID()} (confirmed at {@code
     * Pokemon.java} line 689 — the single {@code protected UUID uuid} field, also used for
     * network sync and NBT persistence), which is the same UUID surfaced client-side as {@code
     * PixelmonClientData.pokemonUUID}. The pseudocode had flagged this identity match as needing
     * verification; confirmed here rather than assumed.
     */
    private static void onDamage(AttackEvent.Damage event) {
        UUID targetUuid = event.target.getUUID();
        float pctOfMaxHp = (float) (event.damage / event.target.getMaxHealth());
        sendToParticipants(event.getBattleController(), new CameraImpactPacket(
                targetUuid, ImpactType.NORMAL_HIT, pctOfMaxHp, event.willBeFatal()));
    }

    /**
     * {@code CriticalHit} and {@code Damage} are independently-published events for the same
     * attack — the client can receive both a {@code NORMAL_HIT}/{@code SUPER_EFFECTIVE} packet
     * AND a {@code CRITICAL_HIT} packet for a single crit. {@code DynamicDirector.onImpact()} ->
     * {@code CameraShake.trigger()} already takes the max intensity across triggers ({@code
     * Math.max(maxIntensity, scaled)}), so this is additive-safe by construction, not
     * double-shaking.
     */
    private static void onCriticalHit(AttackEvent.CriticalHit event) {
        if (!event.isCrit()) {
            return;
        }
        sendToParticipants(event.getBattleController(), new CameraImpactPacket(
                event.target.getUUID(), ImpactType.CRITICAL_HIT, -1f, false));
    }

    private static void onTypeEffectiveness(AttackEvent.TypeEffectiveness event) {
        double multiplier = event.getMultiplier();
        if (multiplier >= 4.0) {
            sendToParticipants(event.getBattleController(), new CameraImpactPacket(
                    event.target.getUUID(), ImpactType.DOUBLE_WEAKNESS, -1f, false));
        } else if (multiplier >= 2.0) {
            sendToParticipants(event.getBattleController(), new CameraImpactPacket(
                    event.target.getUUID(), ImpactType.SUPER_EFFECTIVE, -1f, false));
        }
        // multiplier <= 1.0 (not very effective / immune) intentionally produces no extra packet —
        // NORMAL_HIT from onDamage() already covers the baseline shake.
    }

    /**
     * {@code PixelmonFaintEvent} doesn't carry a {@code BattleController} reference the way
     * {@code AttackEvent} does (it's a general-purpose faint event, not battle-specific), so the
     * battle must be resolved indirectly. {@link BattleRegistry#getBattle(net.minecraft.world.entity.Entity)}
     * looks up a battle by a PLAYER's UUID (confirmed against {@code BattleRegistry.java}:
     * {@code registerBattle()} populates its lookup map keyed by each {@code PlayerParticipant}'s
     * player UUID, not the Pokemon's) — {@code event.getPlayer()} (the fainting Pokemon's owner,
     * {@code @Nullable}) is exactly that kind of key. If the owner is {@code null} (e.g. a wild
     * Pokemon with no trainer), there is no battle to resolve and no players to notify — skip.
     */
    private static void onFaint(PixelmonFaintEvent.Post event) {
        ServerPlayer owner = event.getPlayer();
        if (owner == null) {
            return;
        }
        BattleController controller = BattleRegistry.getBattle(owner);
        if (controller == null) {
            return;
        }
        Pokemon pokemon = event.getPokemon();
        sendToParticipants(controller, new CameraImpactPacket(pokemon.getUUID(), ImpactType.FAINT, -1f, true));
    }

    // Blueprint 1.3: "BattleMessageEvent (status condition applied) -> Subtle camera wobble".
    // Deliberately NOT implemented: BattleMessageEvent (api/events/battles/BattleMessageEvent.java)
    // only carries `target` (an Entity) and `component` (the chat Component) — there is no
    // structured "this was a status-application message" flag anywhere on it. The only way to
    // detect "was this a status message" would be pattern-matching component's translation key
    // (e.g. checking for something like "pixelmon.battlemessage.poisoned"), which is brittle
    // across Pixelmon versions/locales and was never actually confirmed against a real key list.
    // Shipping that as if it were verified would be worse than omitting it — STATUS_APPLIED shake
    // (Considerations M-5's camera.shake.status, 0.15 intensity — already the smallest preset) is
    // simply unused for now. Revisit if a more structured status-application event is found
    // elsewhere in api.events.battles.

    /**
     * Resolves every {@link ServerPlayer} watching {@code controller} — both battle participants
     * (filtered to actual players, since {@code BattleParticipant.getEntity()} can also return
     * wild/raid AI entities — mirrors the exact {@code instanceof ServerPlayer} pattern already
     * used internally at {@code BattleController.java} line ~277) and spectators (via {@code
     * Spectator#getPlayer()}, confirmed to return {@code ServerPlayer} directly) — and sends via
     * NeoForge's {@link PacketDistributor}, unrelated to Pixelmon's own internal {@code
     * NetworkHelper}.
     */
    private static void sendToParticipants(BattleController controller, CameraImpactPacket packet) {
        for (BattleParticipant participant : controller.participants) {
            if (participant.getEntity() instanceof ServerPlayer player) {
                PacketDistributor.sendToPlayer(player, packet);
            }
        }
        for (Spectator spectator : controller.getSpectators()) {
            PacketDistributor.sendToPlayer(spectator.getPlayer(), packet);
        }
    }
}
