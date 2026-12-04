package me.zerot2.talaria.management

import kotlinx.serialization.json.*
import me.zerot2.talaria.gateway.Inbound

internal fun managementEvents(area: ManagementArea): Set<String> = when (area) {
    ManagementArea.Display -> setOf("display.status", "display.lease")
    ManagementArea.Projects -> setOf("projects.changed")
    ManagementArea.Pairing, ManagementArea.Messaging -> setOf("pairing.changed", "platforms.changed")
    ManagementArea.Pets -> setOf("pet.changed", "pet.generate.progress", "pet.hatch.progress")
    ManagementArea.Plugins -> setOf("skills.changed")
    ManagementArea.Profiles, ManagementArea.Gateway -> setOf("setup.ready", "onboarding.ended")
    else -> emptySet()
}

/** Null ignores another profile. Empty fields still invalidate the selected page. */
internal fun managementUpdate(profile: String?, result: JsonObject?, frame: Inbound.Event): JsonObject? {
    val who = (frame.payload["profile"] as? JsonPrimitive)?.contentOrNull
    if (who != null && who != (profile ?: "default")) return null
    val displayKey = result?.get("profile_key")
    val fields = when (frame.type) {
        "display.status", "display.lease" -> if (displayKey != null && displayKey == frame.payload["profile_key"])
            listOf("running", "geometry", "blocker", "lease", "installed", "missing", "memory_available_mb") else emptyList()
        "pet.generate.progress" -> emptyList()
        "pet.hatch.progress" -> listOf("event", "detail", "state", "done", "total")
        "pet.changed" -> listOf("enabled", "displayName", "scale", "spritesheetRevision")
        "setup.ready" -> listOf("provider_configured", "inference_provider", "retryable", "retry_after", "error", "error_code")
        "onboarding.ended" -> listOf("outcome")
        else -> emptyList()
    }
    return JsonObject(frame.payload.filterKeys { it in fields })
}
