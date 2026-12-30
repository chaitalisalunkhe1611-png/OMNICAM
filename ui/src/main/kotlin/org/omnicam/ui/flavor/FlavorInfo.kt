package org.omnicam.ui.flavor

/** Provided by the app's foss / play flavor Hilt modules. */
data class FlavorInfo(
    val id: String,
    val displayName: String,
    val lowLightBoostAvailable: Boolean,
    val internetPermissionAllowed: Boolean,
)
