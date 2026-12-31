package org.omnicam.profiler.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.omnicam.profiler.AndroidDeviceCapabilityProfiler
import org.omnicam.profiler.AndroidDeviceEnvironmentProvider
import org.omnicam.profiler.AndroidStorageBenchmark
import org.omnicam.profiler.AssetsQuirksLoader
import org.omnicam.profiler.DefaultDeviceProfilerRepository
import org.omnicam.profiler.DeviceCapabilityProfiler
import org.omnicam.profiler.DeviceEnvironmentProvider
import org.omnicam.profiler.DeviceProfileCache
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.FileDeviceProfileCache
import org.omnicam.profiler.QuirksLoader
import org.omnicam.profiler.StorageBenchmark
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

    @Binds
    @Singleton
    abstract fun bindStorageBenchmark(
        impl: AndroidStorageBenchmark,
    ): StorageBenchmark

    @Binds
    @Singleton
    abstract fun bindDeviceProfileCache(
        impl: FileDeviceProfileCache,
    ): DeviceProfileCache

    @Binds
    @Singleton
    abstract fun bindDeviceProfilerRepository(
        impl: DefaultDeviceProfilerRepository,
    ): DeviceProfilerRepository

    @Binds
    @Singleton
    abstract fun bindQuirksLoader(
        impl: AssetsQuirksLoader,
    ): QuirksLoader
}
