package com.downloadmaster.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.downloadmaster.feature.browser.BrowserScreen
import com.downloadmaster.feature.cloud.CloudScreen
import com.downloadmaster.feature.downloads.DownloadsScreen
import com.downloadmaster.feature.filemanager.FilesScreen
import com.downloadmaster.feature.mediaplayer.FileOpener
import com.downloadmaster.feature.settings.SettingsScreen

private enum class Tab(val route: String, @StringRes val label: Int, val icon: ImageVector) {
    HOME("home", R.string.nav_home, Icons.Outlined.Home),
    DOWNLOADS("downloads", R.string.nav_downloads, Icons.Outlined.Download),
    BROWSER("browser", R.string.nav_browser, Icons.Outlined.Language),
    FILES("files", R.string.nav_files, Icons.Outlined.Folder),
    SETTINGS("settings", R.string.nav_settings, Icons.Outlined.Settings),
}

private const val CLOUD_ROUTE = "cloud"

@Composable
fun MainScreen() {
    val navigation = rememberNavController()
    val entry by navigation.currentBackStackEntryAsState()
    val context = LocalContext.current
    var requestedFile by rememberSaveable { mutableStateOf<String?>(null) }

    fun open(tab: Tab) {
        navigation.navigate(tab.route) {
            popUpTo(navigation.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = entry?.destination?.route == tab.route,
                        onClick = { open(tab) },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.label), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navigation,
            startDestination = Tab.HOME.route,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        ) {
            composable(Tab.HOME.route) {
                HomeScreen(
                    onDownloads = { open(Tab.DOWNLOADS) },
                    onBrowser = { open(Tab.BROWSER) },
                    onContinue = { FileOpener.open(context, it) },
                )
            }
            composable(Tab.DOWNLOADS.route) {
                DownloadsScreen(
                    onOpen = { location ->
                        // Apps and archives are inspected in the file manager before anything else.
                        val name = location.substringAfterLast('/').substringAfterLast("%2F").lowercase()
                        if (name.substringAfterLast('.') in setOf("apk", "apks", "xapk", "apkm", "zip", "rar")) {
                            requestedFile = location
                            open(Tab.FILES)
                            true
                        } else {
                            FileOpener.open(context, location)
                        }
                    },
                )
            }
            composable(Tab.BROWSER.route) { BrowserScreen(onOpenDownloads = { open(Tab.DOWNLOADS) }) }
            composable(Tab.FILES.route) {
                FilesScreen(
                    onOpen = { FileOpener.open(context, it) },
                    requested = requestedFile,
                    onRequestHandled = { requestedFile = null },
                    onOpenCloud = { navigation.navigate(CLOUD_ROUTE) },
                )
            }
            composable(Tab.SETTINGS.route) { SettingsScreen() }
            composable(CLOUD_ROUTE) { CloudScreen() }
        }
    }
}
