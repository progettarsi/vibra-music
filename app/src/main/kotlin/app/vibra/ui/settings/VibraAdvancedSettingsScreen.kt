/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.navigation.NavController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.DnsOverHttpsProviderKey
import moe.rukamori.archivetune.constants.EnableDnsOverHttpsKey
import moe.rukamori.archivetune.constants.EnableMochyPlayerModsKey
import moe.rukamori.archivetune.constants.ProxyEnabledKey
import moe.rukamori.archivetune.constants.ProxyHostKey
import moe.rukamori.archivetune.constants.ProxyPasswordKey
import moe.rukamori.archivetune.constants.ProxyPortKey
import moe.rukamori.archivetune.constants.ProxyTypeKey
import moe.rukamori.archivetune.constants.ProxyUsernameKey
import moe.rukamori.archivetune.constants.StreamBypassProxyKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.utils.ProxyUtils
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import okhttp3.OkHttpClient
import okhttp3.Request

@Composable
fun VibraAdvancedSettingsScreen(navController: NavController) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    val (dnsOverHttpsEnabled, onDnsOverHttpsEnabledChange) =
        rememberPreference(key = EnableDnsOverHttpsKey, defaultValue = false)
    val (dnsProvider, onDnsProviderChange) =
        rememberPreference(key = DnsOverHttpsProviderKey, defaultValue = "Cloudflare")
    val (customDnsUrl, onCustomDnsUrlChange) =
        rememberPreference(key = stringPreferencesKey("customDnsUrl"), defaultValue = "https://")
    val (proxyEnabled, onProxyEnabledChange) = rememberPreference(key = ProxyEnabledKey, defaultValue = false)
    val (proxyType, onProxyTypeChange) = rememberEnumPreference(key = ProxyTypeKey, defaultValue = Proxy.Type.HTTP)
    val (proxyHost, onProxyHostChange) = rememberPreference(key = ProxyHostKey, defaultValue = "")
    val (proxyPort, onProxyPortChange) = rememberPreference(key = ProxyPortKey, defaultValue = 8080)
    val (proxyUsername, onProxyUsernameChange) = rememberPreference(key = ProxyUsernameKey, defaultValue = "")
    val (proxyPassword, onProxyPasswordChange) = rememberPreference(key = ProxyPasswordKey, defaultValue = "")
    val (streamBypassProxy, onStreamBypassProxyChange) =
        rememberPreference(key = StreamBypassProxyKey, defaultValue = false)
    val (mochyPlayerModsEnabled, onMochyPlayerModsEnabledChange) =
        rememberPreference(key = EnableMochyPlayerModsKey, defaultValue = false)

    var showDnsProviderDialog by rememberSaveable { mutableStateOf(false) }
    var showCustomDnsDialog by rememberSaveable { mutableStateOf(false) }
    var showProxyTypeDialog by rememberSaveable { mutableStateOf(false) }
    var showProxyHostDialog by rememberSaveable { mutableStateOf(false) }
    var showProxyPortDialog by rememberSaveable { mutableStateOf(false) }
    var showProxyUserDialog by rememberSaveable { mutableStateOf(false) }
    var showProxyPassDialog by rememberSaveable { mutableStateOf(false) }

    var testingProxy by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    val dnsProviders = remember { listOf("Cloudflare", "Google", "AdGuard", "Quad9", "Custom") }
    val proxyTypes = remember { listOf(Proxy.Type.HTTP, Proxy.Type.SOCKS) }

    if (showDnsProviderDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.dns_provider),
            options = dnsProviders.map { VibraSettingsOption(it, it) },
            selected = dnsProvider,
            onSelect = onDnsProviderChange,
            onDismiss = { showDnsProviderDialog = false },
        )
    }

    if (showCustomDnsDialog) {
        VibraSettingsTextFieldDialog(
            id = "advanced_custom_dns",
            title = stringResource(R.string.dns_custom_url),
            initialValue = customDnsUrl,
            placeholder = "https://dns.example.com/dns-query",
            onConfirm = onCustomDnsUrlChange,
            onDismiss = { showCustomDnsDialog = false },
        )
    }

    if (showProxyTypeDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.proxy_type),
            options = proxyTypes.map { VibraSettingsOption(it, it.name) },
            selected = proxyType,
            onSelect = { next ->
                onProxyTypeChange(next)
                ProxyUtils.applyYouTubeProxy(proxyEnabled, next, proxyHost, proxyPort, proxyUsername, proxyPassword)
            },
            onDismiss = { showProxyTypeDialog = false },
        )
    }

    if (showProxyHostDialog) {
        VibraSettingsTextFieldDialog(
            id = "advanced_proxy_host",
            title = stringResource(R.string.proxy_host),
            initialValue = proxyHost,
            onConfirm = { host ->
                onProxyHostChange(host)
                ProxyUtils.applyYouTubeProxy(proxyEnabled, proxyType, host, proxyPort, proxyUsername, proxyPassword)
            },
            onDismiss = { showProxyHostDialog = false },
        )
    }

    if (showProxyPortDialog) {
        VibraSettingsTextFieldDialog(
            id = "advanced_proxy_port",
            title = stringResource(R.string.proxy_port),
            initialValue = proxyPort.toString(),
            keyboardType = KeyboardType.Number,
            validator = { it.toIntOrNull() in 1..65535 },
            onConfirm = { raw ->
                raw.toIntOrNull()?.takeIf { it in 1..65535 }?.let { port ->
                    onProxyPortChange(port)
                    ProxyUtils.applyYouTubeProxy(proxyEnabled, proxyType, proxyHost, port, proxyUsername, proxyPassword)
                }
            },
            onDismiss = { showProxyPortDialog = false },
        )
    }

    if (showProxyUserDialog) {
        VibraSettingsTextFieldDialog(
            id = "advanced_proxy_user",
            title = stringResource(R.string.proxy_username),
            initialValue = proxyUsername,
            onConfirm = { user ->
                onProxyUsernameChange(user)
                ProxyUtils.applyYouTubeProxy(proxyEnabled, proxyType, proxyHost, proxyPort, user, proxyPassword)
            },
            onDismiss = { showProxyUserDialog = false },
        )
    }

    if (showProxyPassDialog) {
        VibraSettingsTextFieldDialog(
            id = "advanced_proxy_pass",
            title = stringResource(R.string.proxy_password),
            initialValue = proxyPassword,
            isPassword = true,
            onConfirm = { pass ->
                onProxyPasswordChange(pass)
                ProxyUtils.applyYouTubeProxy(proxyEnabled, proxyType, proxyHost, proxyPort, proxyUsername, pass)
            },
            onDismiss = { showProxyPassDialog = false },
        )
    }

    if (testingProxy) {
        VibraSettingsModalSheet(
            id = "advanced_proxy_testing",
            title = stringResource(R.string.testing_proxy_connection),
            onDismiss = {},
            scrollable = false,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                VibraLoadingIndicator(
                    modifier = Modifier.size(40.dp),
                    color = VibraTheme.colors.accent,
                )
            }
        }
    }

    testResult?.let { resultMessage ->
        VibraSettingsModalSheet(
            id = "advanced_proxy_result",
            title = stringResource(R.string.test_proxy_connection),
            onDismiss = { testResult = null },
            scrollable = false,
            footer = {
                VibraDialogButton(
                    onClick = { testResult = null },
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Text(
                text = resultMessage,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = VibraTheme.colors.accent.copy(alpha = 0.85f),
            )
        }
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.settings_advanced),
        onBack = navController::navigateUp,
    ) {
        item(key = "advanced_nav_group", contentType = "section") {
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.advanced_login),
                        onClick = { navController.navigate("settings/advanced/account") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.settings_playback_audio),
                        onClick = { navController.navigate("settings/advanced/playback") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.settings_advanced_content),
                        onClick = { navController.navigate("settings/advanced/content") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.debug_logs),
                        onClick = { navController.navigate("settings/logcat") },
                    )
                }
            }
        }

        item(key = "experimental_group", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_experimental))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_mochy_player_mods_title),
                        subtitle = stringResource(R.string.vibra_settings_mochy_player_mods_desc),
                        iconRes = VibraIcons.PaletteOutline,
                        checked = mochyPlayerModsEnabled,
                        onCheckedChange = onMochyPlayerModsEnabledChange,
                    )
                }
            }
        }

        item(key = "dns_group", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.dns_over_https))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.dns_over_https),
                        subtitle = stringResource(R.string.dns_over_https_desc),
                        iconRes = VibraIcons.ShieldOutline,
                        checked = dnsOverHttpsEnabled,
                        onCheckedChange = onDnsOverHttpsEnabledChange,
                    )
                }
                row(visible = dnsOverHttpsEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.dns_provider),
                        value = dnsProvider,
                        iconRes = VibraIcons.Radio,
                        onClick = { showDnsProviderDialog = true },
                    )
                }
                row(visible = dnsOverHttpsEnabled && dnsProvider == "Custom") {
                    VibraSettingsRow(
                        title = stringResource(R.string.dns_custom_url),
                        subtitle = customDnsUrl.ifBlank { null },
                        iconRes = VibraIcons.Tuning,
                        onClick = { showCustomDnsDialog = true },
                    )
                }
            }
        }

        item(key = "proxy_group", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.proxy))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.enable_proxy),
                        checked = proxyEnabled,
                        onCheckedChange = { enabled ->
                            onProxyEnabledChange(enabled)
                            ProxyUtils.applyYouTubeProxy(enabled, proxyType, proxyHost, proxyPort, proxyUsername, proxyPassword)
                        },
                    )
                }
                row(visible = proxyEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.proxy_type),
                        value = proxyType.name,
                        onClick = { showProxyTypeDialog = true },
                    )
                }
                row(visible = proxyEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.proxy_host),
                        value = proxyHost.ifBlank { stringResource(R.string.vibra_settings_not_set) },
                        onClick = { showProxyHostDialog = true },
                    )
                }
                row(visible = proxyEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.proxy_port),
                        value = proxyPort.toString(),
                        onClick = { showProxyPortDialog = true },
                    )
                }
            }
        }

        if (proxyEnabled) {
            item(key = "proxy_auth_group", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.proxy_auth))
                VibraSettingsCard {
                    row {
                        VibraSettingsRow(
                            title = stringResource(R.string.proxy_username),
                            value = proxyUsername.ifBlank { stringResource(R.string.vibra_settings_not_set) },
                            onClick = { showProxyUserDialog = true },
                        )
                    }
                    row {
                        VibraSettingsRow(
                            title = stringResource(R.string.proxy_password),
                            value = if (proxyPassword.isNotBlank()) "••••" else stringResource(R.string.vibra_settings_not_set),
                            onClick = { showProxyPassDialog = true },
                        )
                    }
                    row {
                        VibraSettingsSwitchRow(
                            title = stringResource(R.string.stream_bypass_proxy),
                            subtitle = stringResource(R.string.stream_bypass_proxy_desc),
                            checked = streamBypassProxy,
                            onCheckedChange = { bypass ->
                                onStreamBypassProxyChange(bypass)
                                YouTube.streamBypassProxy = bypass
                            },
                        )
                    }
                    row {
                        VibraSettingsRow(
                            title = stringResource(R.string.test_proxy_connection),
                            showChevron = false,
                            enabled = !testingProxy,
                            onClick = {
                                if (testingProxy) return@VibraSettingsRow
                                scope.launch {
                                    testingProxy = true
                                    try {
                                        testResult =
                                            withContext(Dispatchers.IO) {
                                                testProxyConnection(
                                                    proxyType = proxyType,
                                                    proxyHost = proxyHost,
                                                    proxyPort = proxyPort,
                                                    proxyUsername = proxyUsername,
                                                    proxyPassword = proxyPassword,
                                                    successMessage = resources.getString(R.string.proxy_connection_success),
                                                    invalidConfigMessage =
                                                        resources.getString(
                                                            R.string.proxy_connection_failed,
                                                            resources.getString(R.string.proxy_connection_invalid_configuration),
                                                        ),
                                                    unknownErrorMessage = resources.getString(R.string.error_unknown),
                                                    formatFailure = { reason ->
                                                        resources.getString(R.string.proxy_connection_failed, reason)
                                                    },
                                                )
                                            }
                                    } finally {
                                        testingProxy = false
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun testProxyConnection(
    proxyType: Proxy.Type,
    proxyHost: String,
    proxyPort: Int,
    proxyUsername: String,
    proxyPassword: String,
    successMessage: String,
    invalidConfigMessage: String,
    unknownErrorMessage: String,
    formatFailure: (String) -> String,
): String {
    val proxy = ProxyUtils.createProxyOrNull(proxyType, proxyHost, proxyPort) ?: return invalidConfigMessage
    val clientBuilder =
        OkHttpClient
            .Builder()
            .proxy(proxy)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)

    if (proxyUsername.isNotBlank() && proxyPassword.isNotBlank()) {
        clientBuilder.proxyAuthenticator { _, response ->
            val credential = okhttp3.Credentials.basic(proxyUsername, proxyPassword)
            response.request
                .newBuilder()
                .header("Proxy-Authorization", credential)
                .build()
        }
    }

    val client = clientBuilder.build()
    return try {
        val request =
            Request
                .Builder()
                .url("https://music.youtube.com/generate_204")
                .build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful || response.code == 204) {
                successMessage
            } else {
                formatFailure("HTTP ${response.code}")
            }
        }
    } catch (e: Exception) {
        formatFailure(e.message ?: unknownErrorMessage)
    } finally {
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }
}
