/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer

import android.net.Uri
import androidx.lifecycle.viewModelScope
import app.vibra.equalizer.dsp.EqDspParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.equalizer.ApplyEqualizerPresetUseCase
import moe.rukamori.archivetune.equalizer.EqualizerRepositorySnapshot
import moe.rukamori.archivetune.equalizer.EqualizerStore
import moe.rukamori.archivetune.equalizer.ManageEqualizerProfilesUseCase
import moe.rukamori.archivetune.equalizer.ObserveEqualizerUseCase
import moe.rukamori.archivetune.equalizer.UpdateEqualizerUseCase
import moe.rukamori.archivetune.playback.EqCapabilities
import moe.rukamori.archivetune.playback.EqProfile
import moe.rukamori.archivetune.playback.EqSettings
import moe.rukamori.archivetune.viewmodels.EqualizerScreenState
import moe.rukamori.archivetune.viewmodels.EqualizerViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EqualizerViewModelTest {
    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialState_isSuccessWith10Bands_neverEmpty() = runTest(mainDispatcher) {
        val store = FakeEqualizerStore()
        val viewModel = createViewModel(store)
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        try {
            val success =
                withContext(Dispatchers.Default) {
                    withTimeout(2_000) {
                        viewModel.state.first { it is EqualizerScreenState.Success } as EqualizerScreenState.Success
                    }
                }

            assertEquals(10, success.model.bands.size)
            assertEquals(EqDspParams.ISO_10_BAND_FREQUENCIES_HZ, (0 until success.model.bands.size).map { success.model.bands[it].centerFrequencyHz })
            assertFalse(success.model.enabled)
        } finally {
            collector.cancel()
            viewModel.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            advanceUntilIdle()
        }
    }

    @Test
    fun dragBand_callsPreviewLiveWithoutPersisting_andCommitClearsOnlyMatchingDraft() = runTest(mainDispatcher) {
        val store = FakeEqualizerStore()
        val gate = CompletableDeferred<Unit>()
        store.bandWriteGate = gate
        val viewModel = createViewModel(store)
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        try {
            withContext(Dispatchers.Default) {
                withTimeout(2_000) { viewModel.state.first { it is EqualizerScreenState.Success } }
            }

            // First drag
            viewModel.updateBandDraft(0, 600)
            assertEquals(1, store.previewHistory.size)
            assertEquals(600, store.previewHistory.last().bandLevelsMb[0])
            assertEquals(0, store.writeCount)

            // Commit first drag (blocked on gate)
            viewModel.commitBands()
            // Start a second drag BEFORE the first commit completes!
            viewModel.updateBandDraft(0, 900)
            assertEquals(2, store.previewHistory.size)
            assertEquals(900, store.previewHistory.last().bandLevelsMb[0])

            // Release first commit and wait for IO write to finish
            gate.complete(Unit)
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    store.snapshot.first { it.settings.bandLevelsMb[0] == 600 }
                }
            }
            advanceUntilIdle()

            // The second draft (900) must NOT have been wiped by the first commit (600) finishing!
            val afterFirstCommit =
                withContext(Dispatchers.Default) {
                    withTimeout(2_000) {
                        viewModel.state.first {
                            it is EqualizerScreenState.Success && it.model.bands[0].levelMb == 900
                        } as EqualizerScreenState.Success
                    }
                }
            assertEquals(900, afterFirstCommit.model.bands[0].levelMb)

            // Now commit second drag cleanly
            store.bandWriteGate = null
            viewModel.commitBands()
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    store.snapshot.first { it.settings.bandLevelsMb[0] == 900 }
                }
            }
            assertEquals(900, store.snapshot.value.settings.bandLevelsMb[0])
        } finally {
            gate.complete(Unit)
            collector.cancel()
            viewModel.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            advanceUntilIdle()
        }
    }

    @Test
    fun bassBoostAndVirtualizer_dragIsAtomicAndWritesOnceOnCommit() = runTest(mainDispatcher) {
        val store = FakeEqualizerStore()
        val viewModel = createViewModel(store)
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        try {
            withContext(Dispatchers.Default) {
                withTimeout(2_000) { viewModel.state.first { it is EqualizerScreenState.Success } }
            }

            viewModel.updateBassBoostDraft(400)
            viewModel.updateBassBoostDraft(700)
            assertEquals(0, store.writeCount)
            assertTrue(store.previewHistory.last().bassBoostEnabled)
            assertEquals(700, store.previewHistory.last().bassBoostStrength)

            viewModel.commitBassBoost()
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    store.snapshot.first { it.settings.bassBoostEnabled && it.settings.bassBoostStrength == 700 }
                }
            }
            advanceUntilIdle()
            assertEquals(1, store.writeCount)
            assertTrue(store.snapshot.value.settings.bassBoostEnabled)
            assertEquals(700, store.snapshot.value.settings.bassBoostStrength)

            // Dragging virtualizer to 500 then back to 0 disables atomically
            viewModel.updateVirtualizerDraft(500)
            assertTrue(store.previewHistory.last().virtualizerEnabled)
            viewModel.updateVirtualizerDraft(0)
            assertFalse(store.previewHistory.last().virtualizerEnabled)
            viewModel.commitVirtualizer()
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    store.writeCountFlow.first { it == 2 }
                }
            }
            assertEquals(2, store.writeCount)
            assertFalse(store.snapshot.value.settings.virtualizerEnabled)
            assertEquals(0, store.snapshot.value.settings.virtualizerStrength)
        } finally {
            collector.cancel()
            viewModel.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            advanceUntilIdle()
        }
    }

    @Test
    fun selectPreset_whenEqDisabled_autoEnablesEq() = runTest(mainDispatcher) {
        val store = FakeEqualizerStore()
        val viewModel = createViewModel(store)
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        try {
            withContext(Dispatchers.Default) {
                withTimeout(2_000) { viewModel.state.first { it is EqualizerScreenState.Success } }
            }

            viewModel.applyPreset("preset:rock")
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    store.snapshot.first { it.selectedProfileId == "preset:rock" }
                }
            }

            assertTrue(store.previewHistory.last().enabled)
            assertTrue(store.snapshot.value.settings.enabled)
            assertEquals("preset:rock", store.snapshot.value.selectedProfileId)
            assertEquals(
                VibraEqualizerPresets.findById("preset:rock")!!.bandLevelsMb,
                store.snapshot.value.settings.bandLevelsMb,
            )
        } finally {
            collector.cancel()
            viewModel.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            advanceUntilIdle()
        }
    }

    @Test
    fun resetAll_resetsBandsAndEffects_whilePreservingMasterEnabledAndAutoHeadroom() = runTest(mainDispatcher) {
        val store = FakeEqualizerStore(
            initialSettings = EqSettings(
                enabled = true,
                bandLevelsMb = listOf(500, 400, 300, 0, 0, 0, 0, 0, 0, 0),
                outputGainEnabled = true,
                outputGainMb = 300,
                bassBoostEnabled = true,
                bassBoostStrength = 600,
                virtualizerEnabled = true,
                virtualizerStrength = 400,
                autoHeadroomEnabled = true,
            ),
            initialProfileId = "manual",
        )
        val viewModel = createViewModel(store)
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        try {
            withContext(Dispatchers.Default) {
                withTimeout(2_000) { viewModel.state.first { it is EqualizerScreenState.Success } }
            }

            viewModel.resetAll()
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    store.snapshot.first { it.selectedProfileId == VibraEqualizerPresets.FLAT_ID }
                }
            }

            val after = store.snapshot.value
            assertEquals(VibraEqualizerPresets.FLAT_ID, after.selectedProfileId)
            assertEquals(List(10) { 0 }, after.settings.bandLevelsMb)
            assertFalse(after.settings.bassBoostEnabled)
            assertEquals(0, after.settings.bassBoostStrength)
            assertFalse(after.settings.virtualizerEnabled)
            assertEquals(0, after.settings.virtualizerStrength)
            assertFalse(after.settings.outputGainEnabled)
            assertEquals(0, after.settings.outputGainMb)
            // Preserved flags
            assertTrue(after.settings.enabled)
            assertTrue(after.settings.autoHeadroomEnabled)
        } finally {
            collector.cancel()
            viewModel.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            advanceUntilIdle()
        }
    }

    private fun createViewModel(store: FakeEqualizerStore): EqualizerViewModel =
        EqualizerViewModel(
            observeEqualizer = ObserveEqualizerUseCase(store),
            updateEqualizer = UpdateEqualizerUseCase(store),
            applyPreset = ApplyEqualizerPresetUseCase(store),
            manageProfiles = ManageEqualizerProfilesUseCase(store),
        )

    private class FakeEqualizerStore(
        initialSettings: EqSettings =
            EqSettings(
                enabled = false,
                bandLevelsMb = List(EqDspParams.BAND_COUNT) { 0 },
                outputGainEnabled = false,
                outputGainMb = 0,
                bassBoostEnabled = false,
                bassBoostStrength = 0,
                virtualizerEnabled = false,
                virtualizerStrength = 0,
                autoHeadroomEnabled = false,
            ),
        initialProfileId: String = VibraEqualizerPresets.FLAT_ID,
    ) : EqualizerStore {
        val previewHistory = mutableListOf<EqSettings>()
        val writeCountFlow = MutableStateFlow(0)
        val writeCount: Int
            get() = writeCountFlow.value
        var bandWriteGate: CompletableDeferred<Unit>? = null

        val snapshot =
            MutableStateFlow(
                EqualizerRepositorySnapshot(
                    selectedProfileId = initialProfileId,
                    settings = initialSettings,
                    capabilities =
                        EqCapabilities(
                            bandCount = EqDspParams.BAND_COUNT,
                            minBandLevelMb = EqDspParams.MIN_BAND_LEVEL_MB,
                            maxBandLevelMb = EqDspParams.MAX_BAND_LEVEL_MB,
                            centerFreqHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                            systemPresets = emptyList(),
                        ),
                    profiles = emptyList(),
                    isCastActive = false,
                ),
            )

        override fun observe(): Flow<EqualizerRepositorySnapshot> = snapshot

        override fun previewLive(settings: EqSettings) {
            previewHistory.add(settings)
        }

        override suspend fun setEnabled(enabled: Boolean) {
            snapshot.value = snapshot.value.copy(settings = snapshot.value.settings.copy(enabled = enabled))
            writeCountFlow.update { it + 1 }
        }

        override suspend fun updateBandLevels(levelsMb: List<Int>) {
            bandWriteGate?.await()
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "manual",
                    settings = snapshot.value.settings.copy(bandLevelsMb = levelsMb),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun setOutputGainEnabled(enabled: Boolean) {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "manual",
                    settings = snapshot.value.settings.copy(outputGainEnabled = enabled),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun setOutputGainMb(gainMb: Int) {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "manual",
                    settings = snapshot.value.settings.copy(outputGainMb = gainMb),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun setBassBoost(enabled: Boolean, strength: Int) {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "manual",
                    settings = snapshot.value.settings.copy(bassBoostEnabled = enabled, bassBoostStrength = strength),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun setVirtualizer(enabled: Boolean, strength: Int) {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "manual",
                    settings = snapshot.value.settings.copy(virtualizerEnabled = enabled, virtualizerStrength = strength),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun setAutoHeadroomEnabled(enabled: Boolean) {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "manual",
                    settings = snapshot.value.settings.copy(autoHeadroomEnabled = enabled),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun applyBuiltInPreset(presetId: String): Boolean {
            val preset = VibraEqualizerPresets.findById(presetId) ?: return false
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = preset.id,
                    settings = snapshot.value.settings.copy(enabled = true, bandLevelsMb = preset.bandLevelsMb),
                )
            writeCountFlow.update { it + 1 }
            return true
        }

        override suspend fun resetAll() {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = VibraEqualizerPresets.FLAT_ID,
                    settings =
                        snapshot.value.settings.copy(
                            bandLevelsMb = List(EqDspParams.BAND_COUNT) { 0 },
                            bassBoostEnabled = false,
                            bassBoostStrength = 0,
                            virtualizerEnabled = false,
                            virtualizerStrength = 0,
                            outputGainEnabled = false,
                            outputGainMb = 0,
                        ),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun applyProfile(profile: EqProfile) {
            snapshot.value =
                snapshot.value.copy(
                    selectedProfileId = "profile:${profile.id}",
                    settings =
                        snapshot.value.settings.copy(
                            enabled = true,
                            bandLevelsMb =
                                VibraEqualizerPresets.resampleBandLevelsByFrequency(
                                    profile.bandCenterFreqHz,
                                    profile.bandLevelsMb,
                                ),
                        ),
                )
            writeCountFlow.update { it + 1 }
        }

        override suspend fun saveProfile(
            name: String,
            centerFrequenciesHz: List<Int>,
            settings: EqSettings,
        ): EqProfile {
            writeCountFlow.update { it + 1 }
            return EqProfile(id = "saved", name = name, bandCenterFreqHz = centerFrequenciesHz, bandLevelsMb = settings.bandLevelsMb)
        }

        override suspend fun deleteProfile(profileId: String) {
            writeCountFlow.update { it + 1 }
        }

        override suspend fun importProfiles(uri: Uri): Int = 0

        override suspend fun exportProfile(uri: Uri, profile: EqProfile) = Unit
    }
}
