package org.omnicam.storage.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import org.omnicam.storage.AndroidMediaStoreWriter
import org.omnicam.storage.MediaStoreWriter
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class StorageModule {

    @Binds
    @Singleton
    abstract fun bindMediaStoreWriter(
        impl: AndroidMediaStoreWriter,
    ): MediaStoreWriter
}
