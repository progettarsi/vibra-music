/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.di

import app.vibra.modules.core.AudioFxSlot
import app.vibra.modules.core.BlockedAudioFxSlot
import app.vibra.modules.core.UiExtensionSlot
import app.vibra.modules.core.VibraPlayerSkinRegistry
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ModulesHiltModule {

    @Binds
    @Singleton
    abstract fun bindUiExtensionSlot(impl: VibraPlayerSkinRegistry): UiExtensionSlot

    @Binds
    @Singleton
    abstract fun bindAudioFxSlot(impl: BlockedAudioFxSlot): AudioFxSlot

    companion object {
        @Provides
        @Singleton
        fun provideBaseModuleOkHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
    }
}
