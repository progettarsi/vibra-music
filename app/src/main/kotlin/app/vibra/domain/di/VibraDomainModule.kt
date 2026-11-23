/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.domain.di

import app.vibra.domain.library.LibraryFacade
import app.vibra.domain.library.RoomLibraryFacade
import app.vibra.domain.settings.DataStoreSettingsRepository
import app.vibra.domain.settings.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VibraDomainModule {
    @Binds
    @Singleton
    abstract fun bindLibraryFacade(impl: RoomLibraryFacade): LibraryFacade

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: DataStoreSettingsRepository): SettingsRepository
}
