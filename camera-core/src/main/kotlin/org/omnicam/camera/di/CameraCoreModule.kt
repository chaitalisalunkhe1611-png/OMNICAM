package org.omnicam.camera.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.omnicam.camera.AndroidCameraController
import org.omnicam.camera.AndroidMemorySampler
import org.omnicam.camera.AndroidThermalSampler
import org.omnicam.camera.CameraController
import org.omnicam.settings.MemorySampler
import org.omnicam.settings.ThermalGovernor
import org.omnicam.settings.ThermalSampler
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CameraCoreModule {

    @Binds
    @Singleton
    abstract fun bindCameraController(
        impl: AndroidCameraController,
    ): CameraController

    companion object {
        @Provides
        @Singleton
        fun thermalSampler(
            impl: AndroidThermalSampler,
        ): ThermalSampler = impl

        @Provides
        @Singleton
        fun memorySampler(
            impl: AndroidMemorySampler,
        ): MemorySampler = impl

        @Provides
        @Singleton
        fun thermalGovernor(
            sampler: ThermalSampler,
        ): ThermalGovernor = ThermalGovernor(
            sampler = sampler,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
}
