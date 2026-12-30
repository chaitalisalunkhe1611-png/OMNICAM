package org.omnicam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.android.AndroidEntryPoint
import org.omnicam.ui.camera.CameraViewModel
import org.omnicam.ui.skeleton.OmniCamRoot
import org.omnicam.ui.skeleton.SkeletonViewModel
import org.omnicam.ui.theme.OmniCamTheme
import java.io.File

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The activity's Hilt factory knows @HiltViewModel classes, so this is
        // the same instance across rotation and process recreation handled by AndroidX.
        val skeletonViewModel = ViewModelProvider(this)[SkeletonViewModel::class.java]
        val cameraViewModel = ViewModelProvider(this)[CameraViewModel::class.java]

        setContent {
            val cameraPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                skeletonViewModel.setCameraPermissionGranted(granted)
            }
            val audioPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                cameraViewModel.setAudioPermissionGranted(granted)
            }

            LaunchedEffect(Unit) {
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                skeletonViewModel.setCameraPermissionGranted(granted)
                val audioGranted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                cameraViewModel.setAudioPermissionGranted(audioGranted)
                skeletonViewModel.loadEnvironment()
            }

            OmniCamTheme {
                OmniCamRoot(
                    viewModel = skeletonViewModel,
                    cameraViewModel = cameraViewModel,
                    onRequestCameraPermission = {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onRequestAudioPermission = {
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onExportProfileJson = { json -> shareProfileJson(json) },
                )
            }
        }
    }

    /** Shares the DeviceProfile JSON via the system share sheet (M5 export). */
    private fun shareProfileJson(json: String) {
        runCatching {
            val directory = File(cacheDir, SHARED_DIR_NAME).apply { mkdirs() }
            val file = File(directory, PROFILE_FILE_NAME)
            file.writeText(json)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(sendIntent, "Share OmniCam hardware report"))
        }.onFailure {
            Log.w(TAG, "Failed to share DeviceProfile JSON.", it)
        }
    }

    private companion object {
        const val TAG = "OmniCamMain"
        const val SHARED_DIR_NAME = "shared"
        const val PROFILE_FILE_NAME = "omnicam_device_profile.json"
    }
}
