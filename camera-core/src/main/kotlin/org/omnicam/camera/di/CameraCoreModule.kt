package org.omnicam.camera.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.omnicam.camera.AndroidCameraController
import org.omnicam.camera.CameraController
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CameraCoreModule {

    @Binds
    @Singleton
    abstract fun bindCameraController(
        impl: AndroidCameraController,
    ): CameraController
}
