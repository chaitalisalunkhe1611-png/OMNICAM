package org.omnicam.app

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.omnicam.ui.flavor.FlavorInfo
import javax.inject.Singleton

/**
 * FOSS flavor bindings (DESIGN.md §9 / RESEARCH.md §7): no GMS, no ML Kit, no
 * INTERNET permission. [BuildConfig.ALLOW_GMS] is false for this flavor.
 */
@Module
@InstallIn(SingletonComponent::class)
object FlavorModule {

    @Provides
    @Singleton
    fun provideFlavorInfo(): FlavorInfo = FlavorInfo(
        id = "foss",
        displayName = "FOSS",
        lowLightBoostAvailable = BuildConfig.ALLOW_GMS,
        internetPermissionAllowed = BuildConfig.ALLOW_GMS,
    )
}
