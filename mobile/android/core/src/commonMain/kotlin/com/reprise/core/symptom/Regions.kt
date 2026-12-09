package com.reprise.core.symptom

/** The 29 body regions, in the PWA's order. */
val BODY_REGIONS: List<String> =
    listOf(
        "HEAD",
        "NECK",
        "SHOULDER_LEFT",
        "SHOULDER_RIGHT",
        "UPPER_ARM_LEFT",
        "UPPER_ARM_RIGHT",
        "ELBOW_LEFT",
        "ELBOW_RIGHT",
        "FOREARM_LEFT",
        "FOREARM_RIGHT",
        "WRIST_HAND_LEFT",
        "WRIST_HAND_RIGHT",
        "CHEST",
        "ABDOMEN",
        "UPPER_BACK",
        "LOWER_BACK",
        "HIP_LEFT",
        "HIP_RIGHT",
        "GLUTE_LEFT",
        "GLUTE_RIGHT",
        "THIGH_LEFT",
        "THIGH_RIGHT",
        "KNEE_LEFT",
        "KNEE_RIGHT",
        "CALF_LEFT",
        "CALF_RIGHT",
        "ANKLE_FOOT_LEFT",
        "ANKLE_FOOT_RIGHT",
        "OTHER",
    )

/** `KNEE_LEFT` → "Left knee". A value the app does not know is shown as sent. */
fun regionLabel(value: String): String {
    if (value !in BODY_REGIONS) return value
    if (value == "OTHER") return "Other"
    val side =
        when {
            value.endsWith("_LEFT") -> "Left "
            value.endsWith("_RIGHT") -> "Right "
            else -> ""
        }
    val part =
        value
            .removeSuffix("_LEFT")
            .removeSuffix("_RIGHT")
            .lowercase()
            .replace('_', ' ')
    return (side + part).replaceFirstChar { it.uppercase() }
}
