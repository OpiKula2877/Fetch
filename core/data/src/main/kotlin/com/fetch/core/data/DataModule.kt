package com.fetch.core.data

import com.fetch.core.database.DatabaseKeyProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    abstract fun databaseKeys(vault: KeyVault): DatabaseKeyProvider
}
