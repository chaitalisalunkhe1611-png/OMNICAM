package org.omnicam.storage

/**
 * Metadata recorded for a saved photo (M5 writes the file, then this record).
 * Validation rejects impossible values at construction so corrupt records
 * never reach the gallery index.
 */
data class SavedPhoto(
    val uri: String,
    val widthPx: Int,
    val heightPx: Int,
    val capturedAtEpochMs: Long,
) {
    init {
        require(uri.isNotBlank()) { "uri must not be blank" }
        require(widthPx > 0) { "widthPx must be positive, was $widthPx" }
        require(heightPx > 0) { "heightPx must be positive, was $heightPx" }
        require(capturedAtEpochMs >= 0) {
            "capturedAtEpochMs must not be negative, was $capturedAtEpochMs"
        }
    }

    val megapixels: Double
        get() = widthPx.toDouble() * heightPx.toDouble() / 1_000_000.0
}
