package com.example.pixelmoncinematiccam.camera;

/**
 * The kind of battle impact a {@code CameraShake} trigger (or an incoming
 * {@code CameraImpactPacket}) is reacting to. Lives in the {@code camera} package rather than
 * {@code network} — it's a camera-domain concept (which shake/FOV preset applies) that the
 * network packet happens to also need as its wire payload, not the other way around.
 */
public enum ImpactType {
    NORMAL_HIT,
    SUPER_EFFECTIVE,
    CRITICAL_HIT,
    /** Effectiveness &gt;= 4.0 (double weakness). */
    DOUBLE_WEAKNESS,
    FAINT,
    STATUS_APPLIED,
    /** Mega evolution / dynamax / ultra burst. */
    TRANSFORM
}
