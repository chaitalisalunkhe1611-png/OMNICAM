package org.omnicam.app

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.omnicam.ui.flavor.FlavorInfo
import javax.inject.Singleton

/**
 * Play flavor bindings: Google Play services (ML Kit low-light boost in M9) are
 * allowed here only. [BuildConfig.ALLOW_GMS] is true for this flavor.
 */
@Module
@InstallIn(SingletonComponent::class)
object FlavorModule {

    @Provides
    @Singleton
    fun provideFlavorInfo(): FlavorInfo = FlavorInfo(
        id = "play",
        displayName = "Play",
        lowLightBoostAvailable = BuildConfig.ALLOW_GMS,
        internetPermissionAllowed = BuildConfig.ALLOW_GMS,
    )
}
