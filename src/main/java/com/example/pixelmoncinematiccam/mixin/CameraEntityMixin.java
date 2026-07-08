package com.example.pixelmoncinematiccam.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.pixelmoncinematiccam.camera.CinematicCameraController;
import com.pixelmonmod.pixelmon.client.camera.CameraEntity;
import com.pixelmonmod.pixelmon.client.camera.CameraMode;

/**
 * Defers {@code CameraEntity}'s auto-removal so {@link com.example.pixelmoncinematiccam.camera.BattlePhase#BATTLE_END}
 * can hold its framing for a few seconds instead of the camera vanishing the instant {@code
 * battleEnded} flips true (Considerations C-3, CRITICAL).
 *
 * <p>Root cause, confirmed against the decompiled source ({@code CameraEntity.java} lines 53-61):
 * <pre>{@code
 * public void tick() {
 *    super.tick();
 *    if (this.isAlive()) {
 *       if (this.mode == CameraMode.Battle && ClientProxy.battleManager.battleEnded
 *          || this.mode == CameraMode.Evolution && !(Minecraft.getInstance().screen instanceof EvolveScreen)) {
 *          this.removeAfterChangingDimensions();
 *       }
 *    }
 * }
 * }</pre>
 *
 * <p><b>Correction versus the original pseudocode draft:</b> that draft proposed {@code
 * @Inject(method = "tick", at = @At("HEAD"), cancellable = true)} and cancelling the whole
 * method — which the pseudocode's own comment already flagged as wrong, since cancelling at
 * {@code HEAD} skips {@code super.tick()} (i.e. {@code LivingEntity.tick()}), which does real
 * position/physics bookkeeping the camera entity still needs even while removal is deferred.
 * This version instead injects immediately before the specific {@code
 * removeAfterChangingDimensions()} call and cancels only that call, via {@code
 * @At(value = "INVOKE", ...)} — the standard Mixin technique for skipping one call inside a
 * method rather than the whole method.
 *
 * <p>{@code removeAfterChangingDimensions()} is not declared on {@code CameraEntity} itself —
 * confirmed by searching the full decompiled {@code CameraEntity.java} (no such declaration) and
 * finding it instead as {@code protected void removeAfterChangingDimensions()} on {@code
 * net.minecraft.world.entity.Entity} (1.21.1 Source Code/client_src/net/minecraft/world/entity/Entity.java,
 * line 2495).
 *
 * <p><b>Runtime-confirmed correction (this was wrong on the first pass):</b> the {@code @At}
 * target's owner must be {@code CameraEntity}, not {@code Entity}, even though the method is
 * declared on {@code Entity} and never overridden. A real game launch failed with {@code
 * "Critical injection failure: ... failed injection check, (0/1) succeeded. Scanned 0
 * target(s)."} — Mixin found zero {@code INVOKEVIRTUAL} instructions in {@code tick()} matching
 * an {@code Entity}-owned descriptor. Reason: when javac compiles {@code this.method()} inside
 * {@code CameraEntity.tick()}, it emits the invoke instruction with the owner set to the class
 * being compiled ({@code CameraEntity}, the static type of {@code this} at that call site), not
 * the class that happens to declare the method — this holds for any inherited, unoverridden
 * method called via a bare {@code this.foo()} (as opposed to an explicit {@code super.foo()}).
 * This is a well-known Mixin gotcha and exactly the kind of mistake this file's own header
 * warned would "fail silently to match at runtime rather than erroring at compile time" (see
 * {@code ClientBattleManagerMixin}'s package-level verification-scope note) — it did, and this is
 * the fix, confirmed against the actual crash log.
 *
 * <p>Only the {@code CameraMode.Battle} removal branch is touched — {@code CameraMode.Evolution}
 * removal is left completely alone, since the Blueprint only targets {@code CameraMode.Battle}
 * (Blueprint 1.1: "we only care about Battle").
 */
@Mixin(CameraEntity.class)
public abstract class CameraEntityMixin {

    @Shadow
    public CameraMode mode;

    @Inject(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/pixelmonmod/pixelmon/client/camera/CameraEntity;removeAfterChangingDimensions()V"
            ),
            cancellable = true
    )
    private void pixelmoncinematiccam$deferBattleEndRemoval(CallbackInfo ci) {
        if (this.mode == CameraMode.Battle && CinematicCameraController.shouldDeferRemoval()) {
            ci.cancel();
        }
    }
}
