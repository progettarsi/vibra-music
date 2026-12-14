/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HomeSeparatePodcastsKey
import moe.rukamori.archivetune.constants.HomeShowSectionTitlesKey
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.ui.component.EnginePageTopBar
import moe.rukamori.archivetune.ui.component.EnumListPreference
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomepageSettings(navController: NavController) {
    val (homeStyle, onHomeStyleChange) =
        rememberEnumPreference(
            HomeStyleKey,
            defaultValue = HomeStyle.VIBRA,
        )
    val (showSectionTitles, onShowSectionTitlesChange) =
        rememberPreference(
            HomeShowSectionTitlesKey,
            defaultValue = false,
        )
    val (separatePodcasts, onSeparatePodcastsChange) =
        rememberPreference(
            HomeSeparatePodcastsKey,
            defaultValue = false,
        )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            EnginePageTopBar(
                title = stringResource(R.string.vibra_settings_homepage),
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                        Icon(painterResource(R.drawable.ic_solar_alt_arrow_left), stringResource(R.string.back_button_desc))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(
                    LocalPlayerAwareWindowInsets.current.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ).verticalScroll(rememberScrollState())
                .padding(bottom = SettingsDimensions.ScreenBottomPadding),
        ) {
            PreferenceGroup(title = stringResource(R.string.vibra_settings_homepage)) {
                item {
                    EnumListPreference(
                        title = { Text(stringResource(R.string.vibra_home_style_title)) },
                        description =
                            when (homeStyle) {
                                HomeStyle.VIBRA -> stringResource(R.string.vibra_home_style_vibra_desc)
                                HomeStyle.CLASSIC -> stringResource(R.string.vibra_home_style_classic_desc)
                            },
                        icon = { Icon(painterResource(R.drawable.ic_solar_home_bold), null) },
                        selectedValue = homeStyle,
                        onValueSelected = onHomeStyleChange,
                        valueText = {
                            when (it) {
                                HomeStyle.VIBRA -> stringResource(R.string.vibra_home_style_vibra)
                                HomeStyle.CLASSIC -> stringResource(R.string.vibra_home_style_classic)
                            }
                        },
                    )
                }
            }

            if (homeStyle == HomeStyle.VIBRA) {
                PreferenceGroup(title = stringResource(R.string.vibra_settings_homepage_feed_group)) {
                    item {
                        SwitchPreference(
                            title = { Text(stringResource(R.string.vibra_home_show_section_titles_title)) },
                            description = stringResource(R.string.vibra_home_show_section_titles_desc),
                            icon = { Icon(painterResource(R.drawable.ic_solar_text_bold), null) },
                            checked = showSectionTitles,
                            onCheckedChange = onShowSectionTitlesChange,
                        )
                    }
                    item {
                        SwitchPreference(
                            title = { Text(stringResource(R.string.vibra_home_separate_podcasts_title)) },
                            description = stringResource(R.string.vibra_home_separate_podcasts_desc),
                            icon = { Icon(painterResource(R.drawable.ic_solar_microphone), null) },
                            checked = separatePodcasts,
                            onCheckedChange = onSeparatePodcastsChange,
                        )
                    }
                }
            }
        }
    }
}
