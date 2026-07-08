package com.example.pixelmoncinematiccam.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.pixelmoncinematiccam.camera.CinematicCameraController;
import com.pixelmonmod.pixelmon.client.gui.battles.ClientBattleManager;

/**
 * Cancels {@code ClientBattleManager}'s own camera-repositioning calls whenever the cinematic
 * engine is active, so it stops fighting {@code CinematicCameraMovement} for control of {@code
 * ClientProxy.camera} (Considerations H-2, H-3, H-4).
 *
 * <p><b>Verification scope — read before trusting a "successful build":</b> this project's
 * {@code build.gradle} does not wire up the Mixin annotation processor (confirmed empirically: a
 * throwaway {@code @Inject} targeting a deliberately nonexistent method name compiled with zero
 * errors via plain {@code ./gradlew compileJava}, and no mixin-related Gradle task exists at all
 * — checked via {@code ./gradlew tasks --all}). That means {@code javac} only checks that this
 * file is syntactically valid Java and that the Mixin annotation classes are on the classpath —
 * it does NOT check that {@code "setCameraToPixelmon"}/{@code "setCameraToPlayer"} actually exist
 * on {@link ClientBattleManager} with matching signatures, or that the injection point is
 * otherwise valid. That verification only happens when Mixin's runtime transformer actually
 * applies this class during a real game launch ({@code ./gradlew runClient}). Every method name
 * and signature below was checked by hand against the full decompiled source of {@code
 * ClientBattleManager.java} (not guessed), but "checked by hand" is a materially weaker
 * guarantee than a passing compile — flagged explicitly so a future developer doesn't mistake
 * "the project builds" for "this mixin is verified".
 *
 * <p>Confirmed call sites this addresses, from the decompiled source:
 * <ul>
 *   <li>{@code ClientBattleManager.tick()} (private method) lines ~476-479: calls {@code
 *       setCameraToPlayer()} the instant the current target's Pokemon is null/dead/0hp (H-3).</li>
 *   <li>{@code ClientBattleManager.tick()} lines ~485-492: calls {@code setCameraToPixelmon()}
 *       every tick once {@code ticksSincePicked <= 0} and a user Pokemon exists (H-2).</li>
 *   <li>{@code ClientBattleManager.startPicking()} line ~574: unconditionally calls {@code
 *       setCameraToPlayer()} at the start of every command-selection phase (H-4).</li>
 *   <li>{@code BattleScreen.java} line ~302-303 also calls {@code this.bm.setCameraToPlayer()}
 *       from its own UI logic — cancelling {@code setCameraToPlayer()}'s body (rather than each
 *       call site individually) transparently covers this too.</li>
 * </ul>
 * Both target methods are confirmed {@code public}, no-argument, {@code void}, and — checked
 * across the full file — not overloaded, so targeting by plain method name (no JVM descriptor
 * suffix) is unambiguous.
 */
// NOTE: the original pseudocode also planned a second @Mixin(ClientBattleManager.class)
// @Accessor interface exposing the package-private `parallelTasks`/`battleTasks` fields, for
// DynamicDirector's action-execution detection (Considerations H-5/M-1). That's no longer needed
// — the real DynamicDirector.findActingPokemonUuid() uses the public
// ClientBattleAnimationFactory.hasActiveAnimation(UUID) instead, which requires no Mixin access
// at all. Dropped here rather than left as unused dead scaffolding.
@Mixin(ClientBattleManager.class)
public abstract class ClientBattleManagerMixin {

    @Inject(method = "setCameraToPixelmon", at = @At("HEAD"), cancellable = true)
    private void pixelmoncinematiccam$cancelSetCameraToPixelmon(CallbackInfo ci) {
        if (CinematicCameraController.isActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "setCameraToPlayer", at = @At("HEAD"), cancellable = true)
    private void pixelmoncinematiccam$cancelSetCameraToPlayer(CallbackInfo ci) {
        if (CinematicCameraController.isActive()) {
            ci.cancel();
        }
    }
}
