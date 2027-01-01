/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.common.collect.ImmutableList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.LaunchCountKey
import moe.rukamori.archivetune.constants.OnboardingCompletedKey
import moe.rukamori.archivetune.utils.PreferenceStore
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel
    @Inject
    constructor(
        observeOnboardingDataUseCase: ObserveOnboardingDataUseCase,
        private val buildOnboardingUiStateUseCase: BuildOnboardingUiStateUseCase,
        private val completeOnboardingUseCase: CompleteOnboardingUseCase,
    ) : ViewModel() {
        private val currentPage = MutableStateFlow(0)
        private val refreshSignals = MutableStateFlow(0)
        private val mutableEvents = MutableSharedFlow<OnboardingEvent>(extraBufferCapacity = 1)
        private var completionJob: Job? = null

        val events = mutableEvents.asSharedFlow()

        // Vibra: seed returning users synchronously from the warmed PreferenceStore snapshot
        // so MainActivity skips the Loading placeholder frame on cold/warm launch.
        private val initialScreenState: OnboardingScreenState =
            run {
                val alreadyCompleted =
                    PreferenceStore.get(OnboardingCompletedKey) == true ||
                        (PreferenceStore.get(LaunchCountKey) ?: 0) > 0
                if (alreadyCompleted) {
                    val uiState =
                        buildOnboardingUiStateUseCase(
                            data =
                                OnboardingData(
                                    shouldShowOnboarding = false,
                                    permissions = ImmutableList.of(),
                                ),
                            currentPage = 0,
                        )
                    if (uiState.pages.isEmpty()) {
                        OnboardingScreenState.Empty
                    } else {
                        OnboardingScreenState.Success(uiState)
                    }
                } else {
                    OnboardingScreenState.Loading
                }
            }

        val screenState: StateFlow<OnboardingScreenState> =
            observeOnboardingDataUseCase(refreshSignals)
                .combine(currentPage) { data, page ->
                    val uiState = buildOnboardingUiStateUseCase(data, page)
                    if (uiState.pages.isEmpty()) {
                        OnboardingScreenState.Empty
                    } else {
                        OnboardingScreenState.Success(uiState)
                    }
                }.catch { emit(OnboardingScreenState.Error(R.string.onboarding_error_generic)) }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5_000),
                    initialValue = initialScreenState,
                )

        fun onNext() {
            val success = screenState.value as? OnboardingScreenState.Success ?: return
            val lastPage = success.uiState.pages.lastIndex
            if (success.uiState.currentPage < lastPage) {
                currentPage.value = success.uiState.currentPage + 1
            } else {
                complete()
            }
        }

        fun onBack() {
            val success = screenState.value as? OnboardingScreenState.Success ?: return
            currentPage.value = (success.uiState.currentPage - 1).coerceAtLeast(0)
        }

        fun onPermissionAction(action: OnboardingPermissionAction) {
            viewModelScope.launch {
                when (action) {
                    is OnboardingPermissionAction.RequestRuntimePermission -> {
                        mutableEvents.emit(OnboardingEvent.RequestPermission(action.permission))
                    }

                    OnboardingPermissionAction.OpenInstallPackagesSettings -> {
                        mutableEvents.emit(OnboardingEvent.OpenInstallPackagesSettings)
                    }
                }
            }
        }

        fun onCommunityAction(action: OnboardingCommunityActionUiModel) {
            viewModelScope.launch {
                mutableEvents.emit(OnboardingEvent.OpenUri(action.url))
            }
        }

        fun onLogin() {
            viewModelScope.launch {
                mutableEvents.emit(OnboardingEvent.OpenLogin)
            }
        }

        fun onLoginCompleted() {
            val success = screenState.value as? OnboardingScreenState.Success ?: return
            val currentPageIndex = success.uiState.currentPage
            if (success.uiState.pages.getOrNull(currentPageIndex)?.id == OnboardingPageId.LOGIN) {
                // Vibra: login is the final page after the upstream community page was removed.
                // Incrementing past the end is clamped by the UI builder and never completes onboarding.
                if (currentPageIndex == success.uiState.pages.lastIndex) {
                    complete()
                } else {
                    currentPage.value = currentPageIndex + 1
                }
            }
        }

        fun onPermissionResult() {
            refreshSignals.update { it + 1 }
        }

        fun complete() {
            if (completionJob?.isActive == true) return

            completionJob =
                viewModelScope.launch {
                    completeOnboardingUseCase()
                }
        }
    }
