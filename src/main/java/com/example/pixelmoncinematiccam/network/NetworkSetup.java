package com.example.pixelmoncinematiccam.network;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Thin registration glue, kept separate from {@link CameraImpactPacket} so the packet class
 * itself stays focused on wire format + handling. Mirrors the standard NeoForge 1.21.1
 * "one listener class per mod for {@code RegisterPayloadHandlersEvent}" convention.
 *
 * <p>Registered via {@code modEventBus.addListener(NetworkSetup::onRegisterPayloadHandlers)} in
 * {@code PixelmonCinematicCamMod}'s constructor — a direct method-reference registration, not
 * classpath-scanning {@code @SubscribeEvent}/{@code @EventBusSubscriber} discovery, so no
 * annotation is needed on the method itself (the pseudocode draft had one; dropped here since it
 * would have had no effect under this registration style).
 *
 * <p>{@code RegisterPayloadHandlersEvent} is a MOD-bus event ({@code implements IModBusEvent},
 * confirmed from the real source) — unlike {@code ViewportEvent.ComputeFov} (see Considerations
 * C-4 / {@code CameraFovListener}'s javadoc), payload registration genuinely is a mod-lifecycle
 * concern, so {@code modEventBus} (not {@code NeoForge.EVENT_BUS}) is the correct bus here.
 */
public final class NetworkSetup {

    private NetworkSetup() {
    }

    public static void onRegisterPayloadHandlers(RegisterPayloadHandlersEvent event) {
        CameraImpactPacket.register(event);
    }
}
