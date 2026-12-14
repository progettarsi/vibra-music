/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.onboarding

import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.R
import javax.inject.Inject

class ObserveOnboardingDataUseCase
    @Inject
    constructor(
        private val repository: OnboardingRepository,
    ) {
        operator fun invoke(refreshSignals: Flow<Int>): Flow<OnboardingData> =
            repository
                .observeShouldShowOnboarding()
                .combine(refreshSignals) { shouldShowOnboarding, _ ->
                    OnboardingData(
                        shouldShowOnboarding = shouldShowOnboarding,
                        permissions = repository.currentPermissions(),
                    )
                }.flowOn(Dispatchers.IO)
    }

class BuildOnboardingUiStateUseCase
    @Inject
    constructor() {
        operator fun invoke(
            data: OnboardingData,
            currentPage: Int,
        ): OnboardingUiState =
            OnboardingUiState(
                shouldShowOnboarding = data.shouldShowOnboarding,
                currentPage = currentPage.coerceIn(0, pages.lastIndex),
                variantLabelResId = variantLabelResId(),
                versionName = BuildConfig.VERSION_NAME,
                pages = pages,
                permissions = ImmutableList.copyOf(data.permissions.map { it.toUiModel() }),
                loginBenefits = loginBenefits,
                communityActions = communityActions,
            )

        private fun variantLabelResId(): Int =
            if (BuildConfig.DISTRIBUTION == DISTRIBUTION_GMS) {
                R.string.onboarding_gms_variant
            } else {
                R.string.onboarding_foss_variant
            }

        private fun OnboardingPermissionData.toUiModel(): OnboardingPermissionUiModel =
            OnboardingPermissionUiModel(
                id = id,
                titleResId = id.titleResId(),
                descriptionResId = id.descriptionResId(),
                iconResId = id.iconResId(),
                status = status,
                action = action,
            )

        private fun OnboardingPermissionId.titleResId(): Int =
            when (this) {
                OnboardingPermissionId.NOTIFICATIONS -> {
                    R.string.onboarding_permission_notifications_title
                }

                OnboardingPermissionId.LOCAL_AUDIO -> {
                    R.string.permission_storage_title
                }

                OnboardingPermissionId.MICROPHONE -> {
                    R.string.music_recognition_permission_title
                }

                OnboardingPermissionId.DEVICE_AUDIO_CAPTURE -> {
                    R.string.onboarding_permission_device_audio_capture_title
                }

                OnboardingPermissionId.BLUETOOTH_CONNECT -> {
                    R.string.onboarding_permission_bluetooth_connect_title
                }

                OnboardingPermissionId.NETWORK -> {
                    R.string.onboarding_permission_network_title
                }

                OnboardingPermissionId.PLAYBACK_SERVICE -> {
                    R.string.onboarding_permission_playback_service_title
                }

                OnboardingPermissionId.AUDIO_SETTINGS -> {
                    R.string.onboarding_permission_audio_settings_title
                }

                OnboardingPermissionId.APP_INSTALLATION -> {
                    R.string.onboarding_permission_app_installation_title
                }

                OnboardingPermissionId.BLUETOOTH_SCAN -> {
                    R.string.onboarding_permission_bluetooth_scan_title
                }
            }

        private fun OnboardingPermissionId.descriptionResId(): Int =
            when (this) {
                OnboardingPermissionId.NOTIFICATIONS -> {
                    R.string.onboarding_permission_notifications_desc
                }

                OnboardingPermissionId.LOCAL_AUDIO -> {
                    R.string.permission_storage_desc
                }

                OnboardingPermissionId.MICROPHONE -> {
                    R.string.music_recognition_permission_desc
                }

                OnboardingPermissionId.DEVICE_AUDIO_CAPTURE -> {
                    R.string.onboarding_permission_device_audio_capture_desc
                }

                OnboardingPermissionId.BLUETOOTH_CONNECT -> {
                    R.string.onboarding_permission_bluetooth_connect_desc
                }

                OnboardingPermissionId.NETWORK -> {
                    R.string.onboarding_permission_network_desc
                }

                OnboardingPermissionId.PLAYBACK_SERVICE -> {
                    R.string.onboarding_permission_playback_service_desc
                }

                OnboardingPermissionId.AUDIO_SETTINGS -> {
                    R.string.onboarding_permission_audio_settings_desc
                }

                OnboardingPermissionId.APP_INSTALLATION -> {
                    R.string.onboarding_permission_app_installation_desc
                }

                OnboardingPermissionId.BLUETOOTH_SCAN -> {
                    R.string.onboarding_permission_bluetooth_scan_desc
                }
            }

        private fun OnboardingPermissionId.iconResId(): Int =
            when (this) {
                OnboardingPermissionId.NOTIFICATIONS -> R.drawable.ic_solar_music_note
                OnboardingPermissionId.LOCAL_AUDIO -> R.drawable.ic_solar_sd_card
                OnboardingPermissionId.MICROPHONE -> R.drawable.ic_solar_microphone
                OnboardingPermissionId.DEVICE_AUDIO_CAPTURE -> R.drawable.ic_solar_camera
                OnboardingPermissionId.BLUETOOTH_CONNECT -> R.drawable.ic_solar_bluetooth
                OnboardingPermissionId.NETWORK -> R.drawable.ic_solar_wi_fi_router
                OnboardingPermissionId.PLAYBACK_SERVICE -> R.drawable.ic_solar_music_library
                OnboardingPermissionId.AUDIO_SETTINGS -> R.drawable.ic_solar_settings_bold
                OnboardingPermissionId.APP_INSTALLATION -> R.drawable.ic_solar_download
                OnboardingPermissionId.BLUETOOTH_SCAN -> R.drawable.ic_solar_bluetooth
            }

        private companion object {
            const val DISTRIBUTION_GMS = "gms"

            val pages =
                ImmutableList.of(
                    OnboardingPageUiModel(
                        id = OnboardingPageId.WELCOME,
                        titleResId = R.string.onboarding_welcome_title,
                        subtitleResId = R.string.onboarding_welcome_subtitle,
                        iconResId = R.drawable.app_icon_small,
                    ),
                    OnboardingPageUiModel(
                        id = OnboardingPageId.PERMISSIONS,
                        titleResId = R.string.onboarding_permissions_title,
                        subtitleResId = R.string.onboarding_permissions_subtitle,
                        iconResId = R.drawable.ic_solar_shield,
                    ),
                    OnboardingPageUiModel(
                        id = OnboardingPageId.LOGIN,
                        titleResId = R.string.onboarding_login_title,
                        subtitleResId = R.string.onboarding_login_subtitle,
                        iconResId = R.drawable.ic_solar_login,
                    ),
                    // Vibra: ArchiveTune's community page (its GitHub/Discord/Telegram and
                    // donation links) is not shown; this independent fork has no affiliation.
                )

            val loginBenefits =
                ImmutableList.of(
                    OnboardingLoginBenefitUiModel(
                        id = "library",
                        titleResId = R.string.onboarding_login_library_title,
                        descriptionResId = R.string.onboarding_login_library_desc,
                        iconResId = R.drawable.ic_solar_music_library,
                    ),
                    OnboardingLoginBenefitUiModel(
                        id = "history",
                        titleResId = R.string.onboarding_login_history_title,
                        descriptionResId = R.string.onboarding_login_history_desc,
                        iconResId = R.drawable.ic_solar_history,
                    ),
                    OnboardingLoginBenefitUiModel(
                        id = "playback",
                        titleResId = R.string.onboarding_login_playback_title,
                        descriptionResId = R.string.onboarding_login_playback_desc,
                        iconResId = R.drawable.ic_solar_bolt,
                    ),
                )

            val communityActions = ImmutableList.of<OnboardingCommunityActionUiModel>()
        }
    }

class CompleteOnboardingUseCase
    @Inject
    constructor(
        private val repository: OnboardingRepository,
    ) {
        suspend operator fun invoke() {
            repository.markCompleted()
        }
    }
