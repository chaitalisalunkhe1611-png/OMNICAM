package org.omnicam.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.android.AndroidEntryPoint
import org.omnicam.ui.skeleton.SkeletonRoute
import org.omnicam.ui.skeleton.SkeletonViewModel
import org.omnicam.ui.theme.OmniCamTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The activity's Hilt factory knows @HiltViewModel classes, so this is
        // the same instance across rotation and process recreation handled by AndroidX.
        val skeletonViewModel = ViewModelProvider(this)[SkeletonViewModel::class.java]

        setContent {
            val cameraPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                skeletonViewModel.setCameraPermissionGranted(granted)
            }

            LaunchedEffect(Unit) {
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                skeletonViewModel.setCameraPermissionGranted(granted)
                skeletonViewModel.loadEnvironment()
                skeletonViewModel.loadDeviceProfile()
            }

            OmniCamTheme {
                SkeletonRoute(
                    viewModel = skeletonViewModel,
                    onRequestCameraPermission = {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                )
            }
        }
    }
}
