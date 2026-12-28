package com.downloadmaster.feature.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.common.CONNECTION_CHOICES
import com.downloadmaster.core.common.ThemeMode

@Composable
fun SettingsScreen(modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val language = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore('-')

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        SectionTitle(stringResource(R.string.settings_theme))
        ChipRow {
            ThemeMode.entries.forEach { mode ->
                val label = when (mode) {
                    ThemeMode.SYSTEM -> R.string.settings_system
                    ThemeMode.LIGHT -> R.string.settings_light
                    ThemeMode.DARK -> R.string.settings_dark
                }
                FilterChip(
                    selected = settings.themeMode == mode,
                    onClick = { viewModel.setTheme(mode) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
        SectionTitle(stringResource(R.string.settings_language))
        ChipRow {
            listOf("" to R.string.settings_system, "ar" to R.string.settings_arabic, "en" to R.string.settings_english)
                .forEach { (tag, label) ->
                    FilterChip(
                        selected = language == tag,
                        onClick = {
                            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                        },
                        label = { Text(stringResource(label)) },
                    )
                }
        }
        SectionTitle(stringResource(R.string.settings_downloads))
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_wifi_only)) },
            trailingContent = { Switch(settings.wifiOnly, onCheckedChange = viewModel::setWifiOnly) },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_concurrent)) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = { viewModel.setMaxConcurrent(settings.maxConcurrent - 1) },
                        enabled = settings.maxConcurrent > 1,
                    ) { Text("−") }
                    Text(settings.maxConcurrent.toString())
                    OutlinedButton(
                        onClick = { viewModel.setMaxConcurrent(settings.maxConcurrent + 1) },
                        enabled = settings.maxConcurrent < 8,
                    ) { Text("+") }
                }
            },
        )
        SectionTitle(stringResource(R.string.settings_connections))
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CONNECTION_CHOICES.forEach { count ->
                FilterChip(
                    selected = settings.defaultConnections == count,
                    onClick = { viewModel.setDefaultConnections(count) },
                    label = { Text(count.toString()) },
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
