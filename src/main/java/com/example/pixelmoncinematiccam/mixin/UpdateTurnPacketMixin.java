package com.example.pixelmoncinematiccam.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.pixelmoncinematiccam.camera.CinematicCameraController;
import com.pixelmonmod.pixelmon.comm.packetHandlers.battles.UpdateTurnPacket;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * NOT REGISTERED — deliberately absent from {@code pixelmoncinematiccam.mixins.json} — see
 * Considerations H-6. {@code DynamicDirector.update()} already detects turn-end by polling
 * {@code ClientBattleManager.battleTurn} for changes once per game tick (the Considerations doc's
 * own listed alternative), which needs no mixin at all and costs at most a 1-tick (50ms)
 * detection latency — imperceptible for a camera cut.
 *
 * <p><b>History — this WAS registered once, and it was a live bug:</b> an earlier build shipped
 * with this mixin in the config despite this javadoc claiming otherwise. Its callback goes
 * through {@code CinematicCameraController.onTurnEndSignal()} -> {@code
 * DynamicDirector.forceTransitionTo()}, which bypasses both the minimum-shot-hold gate and the
 * in-flight transition barrier in {@code DynamicDirector.update()} — so every turn-update packet
 * (which arrives exactly when moves finish resolving, i.e. while sweeps and glides are mid-
 * flight) force-yanked the camera into a fresh IDLE transition from wherever the in-flight move
 * happened to be. Reported by the user as "the camera mid-movement can still be interrupted".
 * The polling path is gated and barrier-checked; this path is not. If anyone re-registers this
 * mixin, the callback MUST be rerouted through the gated phase-resolution flow first.
 *
 * <p>Confirmed target signature ({@code UpdateTurnPacket.java} lines 35-42):
 * <pre>{@code
 * protected void handlePacket(IPayloadContext context) {
 *    ClientProxy.battleManager.battleTurn = this.battleTurn;
 *    for (BagSection value : BagSection.values()) {
 *       NetworkHelper.sendToServer(new RequestBagItemsPacket(value));
 *    }
 * }
 * }</pre>
 * {@code handlePacket} is {@code protected} — Mixin can inject into protected methods without an
 * {@code @Accessor}; this is not an M-1-style visibility problem. See {@code
 * ClientBattleManagerMixin}'s class javadoc for this project's Mixin verification-scope caveat
 * (no compile-time AP validation is active here; this file is unverified beyond static
 * inspection until exercised by an actual game launch).
 */
@Mixin(UpdateTurnPacket.class)
public abstract class UpdateTurnPacketMixin {

    @Inject(method = "handlePacket", at = @At("TAIL"))
    private void pixelmoncinematiccam$onTurnUpdate(IPayloadContext context, CallbackInfo ci) {
        CinematicCameraController.onTurnEndSignal();
    }
}
