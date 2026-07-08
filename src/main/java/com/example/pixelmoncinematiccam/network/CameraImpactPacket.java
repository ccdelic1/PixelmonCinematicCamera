package com.example.pixelmoncinematiccam.network;

import java.util.UUID;

import com.example.pixelmoncinematiccam.PixelmonCinematicCamMod;
import com.example.pixelmoncinematiccam.camera.CinematicCameraController;
import com.example.pixelmoncinematiccam.camera.ImpactType;
import com.example.pixelmoncinematiccam.config.CameraConfig;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.codec.NeoForgeStreamCodecs;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Server -> client custom packet carrying impact metadata, so the client-side cinematic camera
 * can trigger the correct {@link com.example.pixelmoncinematiccam.camera.CameraShake} intensity/FOV
 * spike without guessing from animation-queue contents alone (Blueprint 3.3 Option C,
 * Considerations M-2).
 *
 * <p>This side-mod is a separate mod from Pixelmon, so it cannot extend {@code
 * com.pixelmonmod.pixelmon.comm.data.AbstractPixelmonPacket} (Pixelmon's own internal
 * packet-registration plumbing, tied to Pixelmon's own payload registrar) the way {@code
 * UpdateTurnPacket} does — this is a plain NeoForge 1.21.1 {@link CustomPacketPayload} registered
 * through this mod's own {@link PayloadRegistrar}, independent of Pixelmon's network stack
 * entirely; the two mods' packets never need to interoperate.
 *
 * <p><b>Correction versus the original pseudocode:</b> {@link RegisterPayloadHandlersEvent#registrar}
 * takes a network VERSION string, not a mod id — {@code event.registrar(MOD_ID).versioned("1")}
 * (the pseudocode's guess) doesn't match the real {@code PayloadRegistrar(String version)}
 * signature at all; the mod id is carried by the {@link Type}'s {@link ResourceLocation}
 * namespace instead. Confirmed against the real NeoForge 21.1.172 sources
 * ({@code net/neoforged/neoforge/network/event/RegisterPayloadHandlersEvent.java} and {@code
 * .../registration/PayloadRegistrar.java}) before writing this.
 */
public record CameraImpactPacket(UUID targetPokemonUuid, ImpactType impactType, float damagePercentOfMaxHp, boolean willFaint)
        implements CustomPacketPayload {

    public static final Type<CameraImpactPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(PixelmonCinematicCamMod.MOD_ID, "camera_impact"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CameraImpactPacket> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, CameraImpactPacket::targetPokemonUuid,
            NeoForgeStreamCodecs.enumCodec(ImpactType.class), CameraImpactPacket::impactType,
            ByteBufCodecs.FLOAT, CameraImpactPacket::damagePercentOfMaxHp,
            ByteBufCodecs.BOOL, CameraImpactPacket::willFaint,
            CameraImpactPacket::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Registers this payload. Call once from {@code NetworkSetup}'s {@code RegisterPayloadHandlersEvent} listener. */
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(TYPE, STREAM_CODEC, CameraImpactPacket::handleOnClient);
    }

    /**
     * Runs on the network thread per NeoForge convention ({@link PayloadRegistrar}'s default
     * {@code HandlerThread.MAIN} wraps this for us, but {@link IPayloadContext#enqueueWork} is
     * still the documented way to guarantee main-thread execution regardless of that default).
     */
    private static void handleOnClient(CameraImpactPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!CameraConfig.ENABLED.getAsBoolean() || !CameraConfig.SHAKE_ENABLED.getAsBoolean()) {
                return;
            }
            CinematicCameraController.onImpact(packet.impactType(), packet.targetPokemonUuid());
            // damagePercentOfMaxHp/willFaint have no consumer yet — see DynamicDirector.onImpact()'s
            // javadoc for why the damage-percent-scaled-shake idea (Blueprint 2.4's "damage > 30%"
            // note) is deferred rather than half-wired now.
        });
    }
}
