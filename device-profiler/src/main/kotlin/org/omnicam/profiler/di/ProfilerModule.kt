package org.omnicam.profiler.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.omnicam.profiler.AndroidDeviceEnvironmentProvider
import org.omnicam.profiler.DeviceEnvironmentProvider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfilerModule {
    @Binds
    @Singleton
    abstract fun bindDeviceEnvironmentProvider(
        impl: AndroidDeviceEnvironmentProvider,
    ): DeviceEnvironmentProvider

    @Binds
    @Singleton
    abstract fun bindDeviceCapabilityProfiler(
        impl: AndroidDeviceCapabilityProfiler,
    ): DeviceCapabilityProfiler
}
