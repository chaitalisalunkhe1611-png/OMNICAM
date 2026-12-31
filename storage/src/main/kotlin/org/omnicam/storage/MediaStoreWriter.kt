package org.omnicam.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** A captured JPEG ready to persist (bytes already upright from CameraX). */
class JpegToSave(
    val bytes: ByteArray,
    val capturedAtEpochMs: Long,
    val isFrontCamera: Boolean,
    /** Ultra HDR (JPEG_R) bytes must be written verbatim: EXIF rewrites can drop the gainmap. */
    val isUltraHdr: Boolean = false,
    /** MIME type for the gallery row (`image/jpeg`, `image/dng` for Pro RAW). */
    val mimeType: String = "image/jpeg",
    /** File extension matching [mimeType] (`jpg`, `dng`). */
    val fileExtension: String = "jpg",
    /** 1-based index within a burst; null for single captures. */
    val burstIndex: Int? = null,
)

/** Thrown when the device has too little free space to save a photo safely. */
class InsufficientStorageException(message: String) : Exception(message)

/** Thrown when writing/indexing the photo into MediaStore fails. */
class StorageWriteException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Scoped-storage photo writer (DESIGN.md section 2): saves JPEGs into
 * `Pictures/OmniCam` in the system gallery with EXIF metadata, behind a
 * free-space guard. Never leaves a half-written gallery entry behind
 * (pending-insert cleanup on failure).
 */
interface MediaStoreWriter {
    /**
     * Persists [jpeg] and returns its gallery record.
     * @throws InsufficientStorageException when free space is below the guard threshold
     * @throws StorageWriteException when the write or indexing fails
     */
    suspend fun saveJpeg(jpeg: JpegToSave): SavedPhoto
}

@Singleton
class AndroidMediaStoreWriter @Inject constructor(
    @ApplicationContext private val context: Context,
) : MediaStoreWriter {

    override suspend fun saveJpeg(jpeg: JpegToSave): SavedPhoto =
        withContext(Dispatchers.IO) {
            checkFreeSpace()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveModern(jpeg)
            } else {
                saveLegacy(jpeg)
            }
        }

    /** API 29+ scoped storage: pending MediaStore row, bytes, EXIF, publish. */
    private fun saveModern(jpeg: JpegToSave): SavedPhoto {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayNameFor(jpeg.capturedAtEpochMs, jpeg.burstIndex, jpeg.fileExtension))
            put(MediaStore.Images.Media.MIME_TYPE, jpeg.mimeType)
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/OmniCam",
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw StorageWriteException("MediaStore insert returned null")

        try {
            val pfd = resolver.openFileDescriptor(uri, "w")
                ?: throw StorageWriteException("openFileDescriptor returned null")
            pfd.use { descriptor ->
                FileOutputStream(descriptor.fileDescriptor).use { output ->
                    output.write(jpeg.bytes)
                    output.flush()
                }
                applyExifToFd(descriptor.fileDescriptor, jpeg)
            }
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw if (t is StorageWriteException) {
                t
            } else {
                StorageWriteException("Failed writing photo into MediaStore", t)
            }
        }

        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        Log.d(TAG, "Saved photo to gallery: $uri")
        return savedPhoto(uri, jpeg)
    }

    /** Pre-API-29 devices: app-specific external pictures dir + MediaStore DATA row. */
    private fun saveLegacy(jpeg: JpegToSave): SavedPhoto {
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: throw StorageWriteException("No external pictures directory available")
        directory.mkdirs()
        val file = File(directory, displayNameFor(jpeg.capturedAtEpochMs, jpeg.burstIndex, jpeg.fileExtension))
        file.writeBytes(jpeg.bytes)
        applyExifToFile(file, jpeg)

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DATA, file.absolutePath)
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, jpeg.mimeType)
        }
        val uri = context.contentResolver
            .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: Uri.fromFile(file)
        Log.d(TAG, "Saved photo to gallery: $uri")
        return savedPhoto(uri, jpeg)
    }

    private fun checkFreeSpace() {
        val availableBytes = runCatching {
            StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
        if (availableBytes < MIN_FREE_BYTES) {
            throw InsufficientStorageException(
                "Only ${availableBytes / (1024 * 1024)} MB free; need at least " +
                    "${MIN_FREE_BYTES / (1024 * 1024)} MB to save a photo."
            )
        }
    }

    private fun applyExifToFd(fileDescriptor: java.io.FileDescriptor, jpeg: JpegToSave) {
        if (jpeg.isUltraHdr || jpeg.mimeType != "image/jpeg") {
            Log.d(TAG, "Ultra HDR capture: writing bytes verbatim (gainmap preserved).")
            return
        }
        runCatching {
            val exif = ExifInterface(fileDescriptor)
            applyExifTags(exif, jpeg)
            exif.saveAttributes()
        }.onFailure {
            Log.w(TAG, "Failed to write EXIF into photo; saving without embedded tags.", it)
        }
    }

    private fun applyExifToFile(file: File, jpeg: JpegToSave) {
        if (jpeg.isUltraHdr || jpeg.mimeType != "image/jpeg") {
            Log.d(TAG, "Ultra HDR capture: writing bytes verbatim (gainmap preserved).")
            return
        }
        runCatching {
            val exif = ExifInterface(file)
            applyExifTags(exif, jpeg)
            exif.saveAttributes()
        }.onFailure {
            Log.w(TAG, "Failed to write EXIF into photo; saving without embedded tags.", it)
        }
    }

    private fun applyExifTags(exif: ExifInterface, jpeg: JpegToSave) {
        // Respect orientation CameraX already embedded in the JPEG bytes; only
        // fill it when absent (CameraX stream captures are upright pixels).
        val existingOrientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_UNDEFINED,
        )
        if (existingOrientation == ExifInterface.ORIENTATION_UNDEFINED) {
            exif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                orientationTagForDegrees(0).toString(),
            )
        }
        exif.setAttribute(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            formatExifDateTime(jpeg.capturedAtEpochMs),
        )
        exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER.orEmpty())
        exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL.orEmpty())
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "OmniCam")
    }

    private fun savedPhoto(uri: Uri, jpeg: JpegToSave): SavedPhoto {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg.bytes, 0, jpeg.bytes.size, bounds)
        return SavedPhoto(
            uri = uri.toString(),
            widthPx = bounds.outWidth.coerceAtLeast(1),
            heightPx = bounds.outHeight.coerceAtLeast(1),
            capturedAtEpochMs = jpeg.capturedAtEpochMs,
        )
    }

    private companion object {
        const val TAG = "OmniCamStorage"
        const val MIN_FREE_BYTES = 100L * 1024 * 1024
    }
}

/** Maps a rotation in degrees to an EXIF orientation tag (normalized to 0/90/180/270). */
internal fun orientationTagForDegrees(degrees: Int): Int {
    val normalized = ((degrees % 360) + 360) % 360
    return when (normalized) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }
}

internal fun displayNameFor(
    epochMs: Long,
    burstIndex: Int? = null,
    extension: String = "jpg",
): String {
    // Millisecond-resolution stamp prevents filename collisions for rapid
    // single captures that land in the same second (burst captures already
    // disambiguate via [burstIndex]).
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(epochMs))
    val burstSuffix = burstIndex?.let { "_burst" + it.toString().padStart(2, '0') } ?: ""
    return "omnicam_IMG_$stamp$burstSuffix.$extension"
}

internal fun formatExifDateTime(epochMs: Long): String =
    SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(epochMs))
