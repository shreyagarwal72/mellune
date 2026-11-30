/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.mellune.ui.preferences.destinations

import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.mellune.MelluneApp
import app.mellune.data.iconoverride.IconOverrideRepository
import app.mellune.homescreenfiles.HomeScreenFilesManager
import app.mellune.nexuslauncher.OverlayCallbackImpl
import app.mellune.organizer.SpaceCreatorActivity
import app.mellune.organizer.WorkspaceOrganizerActivity
import app.mellune.preferences.getAdapter
import app.mellune.preferences.preferenceManager
import app.mellune.preferences2.preferenceManager2
import app.mellune.theme.color.ColorMode
import app.mellune.ui.preferences.LocalIsExpandedScreen
import app.mellune.ui.preferences.components.FeedPreference
import app.mellune.ui.preferences.components.GestureHandlerPreference
import app.mellune.ui.preferences.components.HomeLayoutSettings
import app.mellune.ui.preferences.components.NavigationActionPreference
import app.mellune.ui.preferences.components.OverlayHandlerPreference
import app.mellune.ui.preferences.components.controls.ClickablePreference
import app.mellune.ui.preferences.components.controls.ListPreference
import app.mellune.ui.preferences.components.controls.ListPreferenceEntry
import app.mellune.ui.preferences.components.controls.SliderPreference
import app.mellune.ui.preferences.components.controls.SwitchPreference
import app.mellune.ui.preferences.components.layout.ExpandAndShrink
import app.mellune.ui.preferences.components.layout.PreferenceGroup
import app.mellune.ui.preferences.components.layout.PreferenceLayout
import app.mellune.ui.preferences.navigation.HomeScreenGrid
import app.mellune.util.collectAsStateBlocking
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.celllayout.CellPosMapper
import kotlinx.coroutines.launch

@Composable
fun HomeScreenPreferences(
    modifier: Modifier = Modifier,
) {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    PreferenceLayout(
        label = stringResource(id = R.string.home_screen_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        val lockHomeScreenAdapter = prefs2.lockHomeScreen.getAdapter()
        val showDeckLayout = prefs2.showDeckLayout.getAdapter().state.value

        if (showDeckLayout) {
            HomeLayoutSettings()
        }

        PreferenceGroup(heading = stringResource(id = R.string.general_label)) {
            val addIconToHomeAdapter = prefs.addIconToHome.getAdapter()
            val isDeckLayoutAdapter = prefs2.deckLayout.getAdapter()
            ExpandAndShrink(visible = !isDeckLayoutAdapter.state.value) {
                SwitchPreference(
                    checked = (!lockHomeScreenAdapter.state.value && addIconToHomeAdapter.state.value) || isDeckLayoutAdapter.state.value,
                    onCheckedChange = addIconToHomeAdapter::onChange,
                    label = stringResource(id = R.string.auto_add_shortcuts_label),
                    description = if (lockHomeScreenAdapter.state.value) stringResource(id = R.string.home_screen_locked) else null,
                    enabled = lockHomeScreenAdapter.state.value.not(),
                )
            }
            GestureHandlerPreference(
                adapter = prefs2.doubleTapGestureHandler.getAdapter(),
                label = stringResource(id = R.string.gesture_double_tap),
            )
            SwitchPreference(
                prefs.infiniteScrolling.getAdapter(),
                label = stringResource(id = R.string.infinite_scrolling_label),
                description = stringResource(id = R.string.infinite_scrolling_description),
            )
        }
        PreferenceGroup(heading = stringResource(id = R.string.home_screen_actions)) {
            ClickablePreference(
                label = stringResource(id = R.string.organize_pages_title),
                subtitle = stringResource(id = R.string.organize_pages_desc),
                onClick = {
                    context.startActivity(Intent(context, WorkspaceOrganizerActivity::class.java))
                },
            )
            ClickablePreference(
                label = stringResource(id = R.string.create_space_title),
                subtitle = stringResource(id = R.string.create_space_desc),
                onClick = {
                    context.startActivity(Intent(context, SpaceCreatorActivity::class.java))
                },
            )
            ClickablePreference(
                label = stringResource(id = R.string.home_screen_files_title),
                subtitle = stringResource(id = R.string.home_screen_files_desc),
                onClick = {
                    scope.launch {
                        HomeScreenFilesManager.syncFilesToWorkspace(context)
                    }
                },
            )
            ClickablePreference(
                label = stringResource(id = R.string.remove_all_views_from_home_screen),
                confirmationText = stringResource(id = R.string.remove_all_views_from_home_screen_desc),
                onClick = {
                    scope.launch {
                        clearAllViewsFromHomeScreen(context, LauncherSettings.Favorites.CONTAINER_DESKTOP)
                    }
                },
            )
        }
        val feedAvailable = OverlayCallbackImpl.minusOneAvailable(LocalContext.current)
        val enableFeedAdapter = prefs2.enableFeed.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.minus_one)) {
            SwitchPreference(
                adapter = enableFeedAdapter,
                label = stringResource(id = R.string.minus_one_enable),
                description = if (feedAvailable) null else stringResource(id = R.string.minus_one_unavailable),
                enabled = feedAvailable,
            )
            ExpandAndShrink(visible = feedAvailable && enableFeedAdapter.state.value) {
                FeedPreference()
            }
        }
        PreferenceGroup(heading = stringResource(R.string.style)) {
            HomeScreenTextColorPreference()
            OverlayHandlerPreference(
                adapter = prefs2.closingAppOverlay.getAdapter(),
                label = stringResource(id = R.string.app_closing_animation),
            )
            SwitchPreference(
                adapter = prefs2.enableUnlockRingAnimation.getAdapter(),
                label = stringResource(id = R.string.unlock_ring_animation_label),
                description = stringResource(id = R.string.unlock_ring_animation_desc),
            )
            ExpandAndShrink(visible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SwitchPreference(
                    adapter = prefs2.enableUnlockShaderShimmer.getAdapter(),
                    label = stringResource(id = R.string.unlock_shader_shimmer_label),
                    description = stringResource(id = R.string.unlock_shader_shimmer_desc),
                )
            }
        }
        PreferenceGroup(heading = stringResource(id = R.string.wallpaper)) {
            SwitchPreference(
                prefs.wallpaperScrolling.getAdapter(),
                label = stringResource(id = R.string.wallpaper_scrolling_label),
            )
            ExpandAndShrink(visible = Utilities.ATLEAST_R) {
                SwitchPreference(
                    prefs2.wallpaperDepthEffect.getAdapter(),
                    label = stringResource(id = R.string.wallpaper_depth_effect_label),
                    description = stringResource(id = R.string.wallpaper_depth_effect_description),
                )
            }
            SwitchPreference(
                adapter = prefs2.showTopShadow.getAdapter(),
                label = stringResource(id = R.string.show_sys_ui_scrim),
            )
        }
        if (Utilities.ATLEAST_S) {
            val flagshipBlurAdapter = prefs2.flagshipBlur.getAdapter()
            PreferenceGroup(heading = stringResource(id = R.string.flagship_blur_category)) {
                SwitchPreference(
                    adapter = flagshipBlurAdapter,
                    label = stringResource(id = R.string.flagship_blur_label),
                    description = stringResource(id = R.string.flagship_blur_desc),
                )
                ExpandAndShrink(visible = flagshipBlurAdapter.state.value) {
                    Column {
                        SliderPreference(
                            label = stringResource(id = R.string.flagship_blur_intensity_label),
                            adapter = prefs2.flagshipBlurIntensity.getAdapter(),
                            step = 0.05F,
                            valueRange = 0.25F..1.5F,
                            showAsPercentage = true,
                        )
                        SwitchPreference(
                            adapter = prefs2.popupBlur.getAdapter(),
                            label = stringResource(id = R.string.popup_blur_label),
                            description = stringResource(id = R.string.popup_blur_desc),
                        )
                        SwitchPreference(
                            adapter = prefs2.widgetPickerBlur.getAdapter(),
                            label = stringResource(id = R.string.widget_picker_blur_label),
                            description = stringResource(id = R.string.widget_picker_blur_desc),
                        )
                    }
                }
            }
        }
        val bloomAdapter = prefs2.appOpenBloom.getAdapter()
        val bloomStyleAdapter = prefs2.appOpenBloomStyle.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.app_open_bloom_category)) {
            SwitchPreference(
                adapter = bloomAdapter,
                label = stringResource(id = R.string.app_open_bloom_label),
                description = stringResource(id = R.string.app_open_bloom_desc),
            )
            ExpandAndShrink(visible = bloomAdapter.state.value) {
                Column {
                    val bloomStyleEntries = listOf(
                        ListPreferenceEntry(
                            value = "frosted",
                            label = { stringResource(id = R.string.app_open_bloom_style_frosted) },
                        ),
                        ListPreferenceEntry(
                            value = "flat",
                            label = { stringResource(id = R.string.app_open_bloom_style_flat) },
                        ),
                    )
                    ListPreference(
                        adapter = bloomStyleAdapter,
                        entries = bloomStyleEntries,
                        label = stringResource(id = R.string.app_open_bloom_style_label),
                    )
                    ExpandAndShrink(visible = bloomStyleAdapter.state.value == "frosted") {
                        SliderPreference(
                            label = stringResource(id = R.string.app_open_bloom_blur_strength_label),
                            adapter = prefs2.appOpenBloomBlurStrength.getAdapter(),
                            step = 0.05F,
                            valueRange = 0.3F..1.5F,
                            showAsPercentage = true,
                        )
                    }
                    SwitchPreference(
                        adapter = prefs2.appOpenBloomSparkles.getAdapter(),
                        label = stringResource(id = R.string.app_open_bloom_sparkles_label),
                        description = stringResource(id = R.string.app_open_bloom_sparkles_desc),
                    )
                    val colorModeEntries = listOf(
                        ListPreferenceEntry(
                            value = "icon",
                            label = { stringResource(id = R.string.app_open_bloom_color_icon) },
                        ),
                        ListPreferenceEntry(
                            value = "fixed",
                            label = { stringResource(id = R.string.app_open_bloom_color_fixed) },
                        ),
                    )
                    ListPreference(
                        adapter = prefs2.appOpenBloomColorMode.getAdapter(),
                        entries = colorModeEntries,
                        label = stringResource(id = R.string.app_open_bloom_color_mode_label),
                    )
                }
            }
        }
        val homeReturnAdapter = prefs2.homeReturnAnimations.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.home_return_category)) {
            SwitchPreference(
                adapter = homeReturnAdapter,
                label = stringResource(id = R.string.home_return_animations_label),
                description = stringResource(id = R.string.home_return_animations_desc),
            )
            ExpandAndShrink(visible = homeReturnAdapter.state.value) {
                Column {
                    val styleEntries = listOf(
                        ListPreferenceEntry(
                            value = "radial_ripple",
                            label = { stringResource(id = R.string.home_return_style_radial_ripple) },
                        ),
                        ListPreferenceEntry(
                            value = "parallax_lift",
                            label = { stringResource(id = R.string.home_return_style_parallax_lift) },
                        ),
                        ListPreferenceEntry(
                            value = "minimal_elastic",
                            label = { stringResource(id = R.string.home_return_style_minimal_elastic) },
                        ),
                    )
                    ListPreference(
                        adapter = prefs2.homeReturnStyle.getAdapter(),
                        entries = styleEntries,
                        label = stringResource(id = R.string.home_return_style_label),
                    )
                    SliderPreference(
                        label = stringResource(id = R.string.home_return_intensity_label),
                        adapter = prefs2.homeReturnIntensity.getAdapter(),
                        step = 0.05F,
                        valueRange = 0.4F..1.5F,
                        showAsPercentage = true,
                    )
                    if (Utilities.ATLEAST_T) {
                        SwitchPreference(
                            adapter = prefs2.homeReturnSheen.getAdapter(),
                            label = stringResource(id = R.string.home_return_sheen_label),
                            description = stringResource(id = R.string.home_return_sheen_desc),
                        )
                    }
                }
            }
        }
        PreferenceGroup(heading = stringResource(id = R.string.notification_badges_category)) {
            val badgeEntries = listOf(
                ListPreferenceEntry(
                    value = "dots",
                    label = { stringResource(id = R.string.notification_badge_style_dots) },
                ),
                ListPreferenceEntry(
                    value = "numeric",
                    label = { stringResource(id = R.string.notification_badge_style_numeric) },
                ),
                ListPreferenceEntry(
                    value = "dynamic",
                    label = { stringResource(id = R.string.notification_badge_style_dynamic) },
                ),
            )
            ListPreference(
                adapter = prefs2.notificationBadgeStyle.getAdapter(),
                entries = badgeEntries,
                label = stringResource(id = R.string.notification_badge_style_label),
            )
            val scrollEffectEntries = listOf(
                ListPreferenceEntry(
                    value = "default",
                    label = { stringResource(id = R.string.workspace_scroll_effect_default) },
                ),
                ListPreferenceEntry(
                    value = "card_stack",
                    label = { stringResource(id = R.string.workspace_scroll_effect_card_stack) },
                ),
                ListPreferenceEntry(
                    value = "tablet",
                    label = { stringResource(id = R.string.workspace_scroll_effect_tablet) },
                ),
                ListPreferenceEntry(
                    value = "depth_cube",
                    label = { stringResource(id = R.string.workspace_scroll_effect_depth_cube) },
                ),
            )
            ListPreference(
                adapter = prefs2.workspaceScrollEffect.getAdapter(),
                entries = scrollEffectEntries,
                label = stringResource(id = R.string.workspace_scroll_effect_label),
            )
        }
        val columns by prefs.workspaceColumns.getAdapter()
        val rows by prefs.workspaceRows.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.layout)) {
            NavigationActionPreference(
                label = stringResource(id = R.string.home_screen_grid),
                destination = HomeScreenGrid,
                subtitle = stringResource(id = R.string.x_by_y, columns, rows),
            )
            SliderPreference(
                label = stringResource(id = R.string.horizontal_padding_label),
                adapter = prefs2.workspacePaddingHorizontalFactor.getAdapter(),
                step = 0.05f,
                valueRange = 0F..2F,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.vertical_padding_label),
                adapter = prefs2.workspacePaddingVerticalFactor.getAdapter(),
                step = 0.05f,
                valueRange = 0F..2F,
                showAsPercentage = true,
            )
            SwitchPreference(
                adapter = lockHomeScreenAdapter,
                label = stringResource(id = R.string.home_screen_lock),
                description = stringResource(id = R.string.home_screen_lock_description),
            )
        }
        PreferenceGroup(heading = stringResource(id = R.string.popup_menu)) {
            LauncherPopupPreferenceItem()
        }
        val showStatusBarAdapter = prefs2.showStatusBar.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.status_bar_label)) {
            SwitchPreference(
                adapter = showStatusBarAdapter,
                label = stringResource(id = R.string.show_status_bar),
            )
            ExpandAndShrink(visible = showStatusBarAdapter.state.value) {
                SwitchPreference(
                    adapter = prefs2.darkStatusBar.getAdapter(),
                    label = stringResource(id = R.string.dark_status_bar_label),
                )
            }
            ExpandAndShrink(visible = showStatusBarAdapter.state.value && MelluneApp.isRecentsEnabled) {
                SwitchPreference(
                    adapter = prefs2.statusBarClock.getAdapter(),
                    label = stringResource(id = R.string.status_bar_clock_label),
                    description = stringResource(id = R.string.status_bar_clock_description),
                )
            }
        }
        val homeScreenLabelsAdapter = prefs2.showIconLabelsOnHomeScreen.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.icons)) {
            SliderPreference(
                label = stringResource(id = R.string.icon_sizes),
                adapter = prefs2.homeIconSizeFactor.getAdapter(),
                step = 0.1f,
                valueRange = 0.5F..1.5F,
                showAsPercentage = true,
            )
            SwitchPreference(
                adapter = homeScreenLabelsAdapter,
                label = stringResource(id = R.string.show_labels),
            )
            ExpandAndShrink(visible = homeScreenLabelsAdapter.state.value) {
                SliderPreference(
                    label = stringResource(id = R.string.label_size),
                    adapter = prefs2.homeIconLabelSizeFactor.getAdapter(),
                    step = 0.1f,
                    valueRange = 0.5F..1.5F,
                    showAsPercentage = true,
                )
            }
        }
        val overrideRepo = IconOverrideRepository.INSTANCE.get(LocalContext.current)
        val customIconsCount by remember { overrideRepo.observeCount() }.collectAsStateBlocking()
        if (customIconsCount > 0) {
            PreferenceGroup {
                ClickablePreference(
                    label = stringResource(id = R.string.reset_custom_icons),
                    confirmationText = stringResource(id = R.string.reset_custom_icons_confirmation),
                    onClick = { scope.launch { overrideRepo.deleteAll() } },
                )
            }
        }
        PreferenceGroup(heading = stringResource(id = R.string.widget_button_text)) {
            SwitchPreference(
                adapter = prefs2.roundedWidgets.getAdapter(),
                label = stringResource(id = R.string.force_rounded_widgets),
            )
            SwitchPreference(
                adapter = prefs2.allowWidgetOverlap.getAdapter(),
                label = stringResource(id = R.string.allow_widget_overlap),
            )
            SwitchPreference(
                adapter = prefs2.widgetUnlimitedSize.getAdapter(),
                label = stringResource(id = R.string.widget_unlimited_size_label),
                description = stringResource(id = R.string.widget_unlimited_size_description),
            )
            SwitchPreference(
                adapter = prefs2.forceWidgetResize.getAdapter(),
                label = stringResource(id = R.string.force_widget_resize_label),
                description = stringResource(id = R.string.force_widget_resize_description),
            )
            SliderPreference(
                label = stringResource(id = R.string.widget_padding_label),
                adapter = prefs2.widgetPaddingFactor.getAdapter(),
                step = 0.05f,
                valueRange = 0F..2F,
                showAsPercentage = true,
            )
        }
    }
}

private fun clearAllViewsFromHomeScreen(context: Context, type: Int) {
    val launcherModel = LauncherAppState.getInstance(context).model
    val modelWriter = launcherModel.getWriter(
        verifyChanges = false,
        cellPosMapper = CellPosMapper.DEFAULT,
        owner = null,
    )
    val isViewsRemoved = modelWriter.clearAllHomeScreenViewsByType(type)
    if (isViewsRemoved) {
        launcherModel.forceReload()
        Toast.makeText(
            context,
            R.string.home_screen_all_views_removed_msg,
            Toast.LENGTH_SHORT,
        ).show()
    }
}

@Composable
fun HomeScreenTextColorPreference(
    modifier: Modifier = Modifier,
) {
    ListPreference(
        adapter = preferenceManager2().workspaceTextColor.getAdapter(),
        entries = ColorMode.entries(),
        label = stringResource(id = R.string.home_screen_text_color),
        modifier = modifier,
    )
}
