package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import me.rerere.rikkahub.ui.theme.RuakScaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.rememberAmoledDarkMode
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingPreferencesThemePage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var amoledDarkMode by rememberAmoledDarkMode()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current

    RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(stringResource(R.string.setting_page_preferences_theme))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                CardGroup {
                    switchItem(
                        checked = settings.dynamicColor,
                        onCheckedChange = { vm.updateSettings { latest -> latest.copy(dynamicColor = it) } },
                        supportingContent = { Text(stringResource(R.string.setting_page_dynamic_color_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_page_dynamic_color)) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.SettingTheme) },
                        headlineContent = { Text(stringResource(R.string.setting_page_theme_setting)) },
                        supportingContent = { Text(stringResource(R.string.setting_page_theme_setting_desc)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, contentDescription = null) },
                    )
                    switchItem(
                        checked = amoledDarkMode,
                        onCheckedChange = { amoledDarkMode = it },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_amoled_dark_mode_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_amoled_dark_mode_title)) },
                    )
                }
            }
            item {
                val display = settings.displaySetting
                val currentStyle = me.rerere.rikkahub.ui.theme.LiveAnimeStyle.fromKey(display.liveAnimeStyle)
                val currentQuality = me.rerere.rikkahub.ui.theme.LiveAnimeQuality.fromKey(display.liveAnimeQuality)
                val runtimeConfig = me.rerere.rikkahub.ui.theme.LiveAnimeRuntimeConfig(
                    enabled = display.liveAnimeEnabled,
                    style = currentStyle,
                    quality = currentQuality,
                    animatedBorder = display.liveAnimeAnimatedBorder,
                )
                val pauseReason = me.rerere.rikkahub.ui.theme.rememberLiveAnimePauseReason(runtimeConfig)
                CardGroup(title = { Text("Live Anime Engine") }) {
                    switchItem(
                        checked = display.liveAnimeEnabled,
                        onCheckedChange = { enabled ->
                            vm.updateSettings { latest ->
                                latest.copy(displaySetting = latest.displaySetting.copy(liveAnimeEnabled = enabled))
                            }
                        },
                        headlineContent = { Text("Live Anime Engine") },
                        supportingContent = {
                            Text("Status: ${pauseReason.label}. Optional Canvas UI with 3 modes (capped at 30 FPS). Off restores the exact default UI.")
                        },
                    )
                    if (display.liveAnimeEnabled) {
                        item(
                            onClick = {
                                val entries = me.rerere.rikkahub.ui.theme.LiveAnimeStyle.entries
                                val next = entries[(entries.indexOf(currentStyle) + 1) % entries.size]
                                vm.updateSettings { latest ->
                                    latest.copy(displaySetting = latest.displaySetting.copy(liveAnimeStyle = next.key))
                                }
                            },
                            headlineContent = { Text("Background style") },
                            supportingContent = { Text("${currentStyle.label} — ${currentStyle.description} (tap to cycle)") },
                        )
                        item(
                            onClick = {
                                val entries = me.rerere.rikkahub.ui.theme.LiveAnimeQuality.entries
                                val next = entries[(entries.indexOf(currentQuality) + 1) % entries.size]
                                vm.updateSettings { latest ->
                                    latest.copy(displaySetting = latest.displaySetting.copy(liveAnimeQuality = next.key))
                                }
                            },
                            headlineContent = { Text("Quality & frame cap") },
                            supportingContent = {
                                Text("${currentQuality.label} · ${pauseReason.label} · pauses off-screen, Battery Saver & reduced motion (tap to cycle)")
                            },
                        )
                        switchItem(
                            checked = display.liveAnimeAnimatedBorder,
                            onCheckedChange = { enabled ->
                                vm.updateSettings { latest ->
                                    latest.copy(displaySetting = latest.displaySetting.copy(liveAnimeAnimatedBorder = enabled))
                                }
                            },
                            headlineContent = { Text("Animated neon borders") },
                            supportingContent = { Text("Glass cards with glowing border & press burst.") },
                        )
                    }
                }
            }
        }
    }
}
