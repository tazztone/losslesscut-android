package com.tazztone.losslesscut.ui.compose.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tazztone.losslesscut.R
import com.tazztone.losslesscut.data.AppPreferences
import com.tazztone.losslesscut.viewmodel.SettingsUiState

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onChangePath: () -> Unit,
    onResetPath: () -> Unit,
    onLanguageChanged: (String) -> Unit,
    onAccentColorChanged: (String) -> Unit,
    onUndoLimitChanged: (Int) -> Unit = {},
    onSnapshotFormatChanged: (Boolean) -> Unit = {},
    onJpgQualityChanged: (Int) -> Unit = {},
    onDeleteOriginalAfterExportChanged: (Boolean) -> Unit = {},
    onAutoExtractWaveformsChanged: (Boolean) -> Unit = {},
    onVisualFrameStepChanged: (Int) -> Unit = {},
    onCacheCapacityChanged: (Int) -> Unit = {},
    onCacheRetentionChanged: (Int) -> Unit = {},
    onClearCache: () -> Unit = {},
    onClose: () -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    onScrollChanged: (Int) -> Unit = {}
) {
    val scrollState = rememberScrollState()
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(scrollState.value) {
        onScrollChanged(scrollState.value)
    }

    val isJpeg = uiState.snapshotFormat == "JPEG"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Drag Handle for BottomSheet
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .align(Alignment.CenterHorizontally)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
            )

            // Header Bar with Title and Close Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )

                IconButton(onClick = onClose) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_close_24),
                        contentDescription = stringResource(R.string.close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 1. Workflow & Editing Card
            SettingsSectionCard(
                icon = R.drawable.ic_split_24,
                title = stringResource(R.string.category_editing)
            ) {
                LosslessModeStatusCard()

                Spacer(modifier = Modifier.height(16.dp))

                SettingSliderWithPresets(
                    title = stringResource(R.string.undo_limit),
                    description = stringResource(R.string.undo_limit_desc),
                    currentValue = uiState.undoLimit,
                    displayValueProvider = { value -> "$value" },
                    valueRange = 1f..100f,
                    presets = listOf(10 to "10", 25 to "25", 50 to "50", 100 to "100"),
                    onValueChanged = onUndoLimitChanged
                )
            }

            // 2. Export & Storage Card
            SettingsSectionCard(
                icon = R.drawable.ic_export_24,
                title = stringResource(R.string.category_export)
            ) {
                ExportFolderSetting(
                    customOutputUri = uiState.customOutputUri,
                    onChangePath = onChangePath,
                    onResetPath = onResetPath
                )

                SettingsDivider()

                SnapshotFormatSetting(
                    isJpeg = isJpeg,
                    jpgQuality = uiState.jpgQuality,
                    onFormatChanged = onSnapshotFormatChanged,
                    onQualityChanged = onJpgQualityChanged
                )

                SettingsDivider()

                DeleteOriginalDefaultSetting(
                    deleteOriginal = uiState.deleteOriginalAfterExport,
                    onToggled = onDeleteOriginalAfterExportChanged
                )
            }

            // 3. Performance & Analysis Cache Card
            SettingsSectionCard(
                icon = R.drawable.ic_smart_cut_24,
                title = stringResource(R.string.category_performance)
            ) {
                AutoExtractWaveformsSetting(
                    autoExtract = uiState.autoExtractWaveforms,
                    onToggled = onAutoExtractWaveformsChanged
                )

                SettingsDivider()

                SettingSliderWithPresets(
                    title = stringResource(R.string.setting_visual_sample_interval),
                    description = stringResource(R.string.setting_visual_sample_interval_desc),
                    currentValue = uiState.visualFrameStep,
                    displayValueProvider = { value ->
                        if (value == 0) {
                            stringResource(R.string.visual_frame_step_auto)
                        } else {
                            pluralStringResource(R.plurals.visual_frame_step_frames, value, value)
                        }
                    },
                    valueRange = 0f..30f,
                    presets = listOf(
                        0 to stringResource(R.string.visual_frame_step_auto_short),
                        1 to "1f",
                        5 to "5f",
                        10 to "10f",
                        15 to "15f",
                        30 to "30f"
                    ),
                    onValueChanged = onVisualFrameStepChanged
                )

                SettingsDivider()

                SettingSliderWithPresets(
                    title = stringResource(R.string.setting_cache_capacity),
                    description = stringResource(R.string.setting_cache_capacity_desc),
                    currentValue = uiState.cacheCapacityMB,
                    displayValueProvider = { value ->
                        if (value == AppPreferences.MAX_CACHE_CAPACITY_MB) {
                            stringResource(R.string.preset_gib, 1)
                        } else {
                            stringResource(R.string.preset_mib, value)
                        }
                    },
                    valueRange = AppPreferences.MIN_CACHE_CAPACITY_MB.toFloat()..AppPreferences.MAX_CACHE_CAPACITY_MB.toFloat(),
                    presets = listOf(
                        100 to stringResource(R.string.preset_mib, 100),
                        250 to stringResource(R.string.preset_mib, 250),
                        500 to stringResource(R.string.preset_mib, 500),
                        AppPreferences.MAX_CACHE_CAPACITY_MB to stringResource(R.string.preset_gib, 1)
                    ),
                    onValueChanged = onCacheCapacityChanged
                )

                SettingsDivider()

                SettingSliderWithPresets(
                    title = stringResource(R.string.setting_cache_retention),
                    description = stringResource(R.string.setting_cache_retention_desc),
                    currentValue = uiState.cacheRetentionDays,
                    displayValueProvider = { value ->
                        pluralStringResource(R.plurals.cache_retention_days, value, value)
                    },
                    valueRange = 1f..90f,
                    presets = listOf(7 to "7d", 14 to "14d", 30 to "30d", 90 to "90d"),
                    onValueChanged = onCacheRetentionChanged
                )

                SettingsDivider()

                CacheUsageAndClearSetting(
                    usageBytes = uiState.cacheUsageBytes,
                    isClearing = uiState.isClearingCache,
                    onClearClicked = { showClearConfirmDialog = true }
                )
            }

            // 4. Appearance & Language Card
            SettingsSectionCard(
                icon = R.drawable.ic_save_color_24,
                title = stringResource(R.string.category_appearance)
            ) {
                AccentColorSetting(
                    currentAccentColor = uiState.accentColor,
                    onAccentColorChanged = onAccentColorChanged
                )

                SettingsDivider()

                LanguageSetting(
                    currentLanguage = uiState.language,
                    onLanguageChanged = onLanguageChanged
                )
            }

            // 5. About & System Card
            SettingsSectionCard(
                icon = R.drawable.ic_info_24,
                title = stringResource(R.string.category_about)
            ) {
                AboutSystemContent(onOpenUrl = onOpenUrl)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text(stringResource(R.string.clear_cache_confirm_title)) },
            text = { Text(stringResource(R.string.clear_cache_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearCache()
                    }
                ) {
                    Text(
                        stringResource(R.string.clear_analysis_cache),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}
