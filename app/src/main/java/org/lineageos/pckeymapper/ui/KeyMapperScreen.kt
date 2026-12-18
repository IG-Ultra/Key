package org.lineageos.pckeymapper.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import org.lineageos.pckeymapper.BindingLabels
import org.lineageos.pckeymapper.KeyMapperStore
import org.lineageos.pckeymapper.R
import org.lineageos.pckeymapper.core.Hotkey
import org.lineageos.pckeymapper.core.KeymapperSettings
import org.lineageos.pckeymapper.core.Profile

/** An installed app the person can add as a game. */
data class GameChoice(val packageName: String, val label: String)

/** Which shortcut the person is changing. */
private enum class HotkeySlot { EDITOR, PAUSE }

/** From this width the settings and the games sit side by side. */
private val TWO_COLUMN_WIDTH = 980.dp
private const val LABEL_OPACITY_STEP = 10
private val SETTINGS_COLUMN_WIDTH = 400.dp
private val GAME_CARD_MIN_WIDTH = 320.dp

@Composable
fun KeyMapperScreen(
    store: KeyMapperStore,
    labels: BindingLabels,
    isServiceOn: Boolean,
    findGames: () -> List<GameChoice>,
    onServiceChange: (Boolean) -> Unit,
    onEdit: (Profile) -> Unit,
    onExport: (String) -> Unit,
    onImport: () -> Unit,
) {
    val profiles by store.profiles.collectAsState()
    val settings by store.settings.collectAsState()
    var isAdding by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf<HotkeySlot?>(null) }
    val games = profiles.values.sortedBy { it.label.lowercase() }
    val onAdd = { isAdding = true }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isWide = maxWidth >= TWO_COLUMN_WIDTH
        Column(Modifier.widthIn(max = PAGE_MAX_WIDTH).fillMaxSize().verticalScroll(rememberScrollState()).padding(PAGE_PADDING)) {
            PageHeader(Icons.Filled.SportsEsports, stringResource(R.string.app_name), stringResource(R.string.page_subtitle)) {
                OutlinedButton(onClick = onImport, modifier = Modifier.testTag("import_profile_button")) {
                    Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.import_profile))
                }
                Button(onClick = onAdd, modifier = Modifier.testTag("add_game_button")) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_game))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(
                    if (isWide) Modifier.width(SETTINGS_COLUMN_WIDTH) else Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    ServiceHero(isServiceOn, onServiceChange)
                    ShortcutsSection(
                        settings,
                        labels,
                        onChange = { changing = it },
                        onHintChange = { store.saveSettings(settings.copy(isHintShown = it)) },
                        onLabelOpacityChange = { store.saveSettings(settings.copy(labelOpacity = it)) },
                    )
                    if (!isWide) GamesSection(games, Modifier.fillMaxWidth(), store, onAdd, onEdit, onExport)
                }
                if (isWide) GamesSection(games, Modifier.weight(1f), store, onAdd, onEdit, onExport)
            }
        }
    }

    if (isAdding) {
        AddGameDialog(findGames(), onDismiss = { isAdding = false }) { choice ->
            isAdding = false
            onEdit(Profile(choice.packageName, choice.label))
        }
    }
    changing?.let { slot ->
        HotkeyDialog(onDismiss = { changing = null }) { hotkey ->
            changing = null
            store.saveSettings(HOTKEY_SETTERS.getValue(slot)(settings, hotkey))
        }
    }
}

private val HOTKEY_SETTERS: Map<HotkeySlot, (KeymapperSettings, Hotkey) -> KeymapperSettings> = mapOf(
    HotkeySlot.EDITOR to { s, h -> s.copy(editorHotkey = h) },
    HotkeySlot.PAUSE to { s, h -> s.copy(pauseHotkey = h) },
)

/** The service switch, large: a tonal card that lights up while mapping is on. */
@Composable
private fun ServiceHero(isOn: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(if (isOn) colors.primaryContainer else colors.surface, label = "serviceContainer")
    val content by animateColorAsState(if (isOn) colors.onPrimaryContainer else colors.onSurface, label = "serviceContent")
    Surface(
        onClick = { onChange(!isOn) },
        modifier = Modifier.fillMaxWidth().testTag("service_toggle_card"),
        shape = PanelShape,
        color = container,
        contentColor = content,
    ) {
        Column(Modifier.padding(24.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    if (isOn) Icons.Filled.SportsEsports else Icons.Outlined.SportsEsports,
                    size = 64.dp,
                    shape = RoundedCornerShape(20.dp),
                    container = if (isOn) colors.primary else colors.secondaryContainer,
                    content = if (isOn) colors.onPrimary else colors.onSecondaryContainer,
                )
                Spacer(Modifier.weight(1f))
                Switch(checked = isOn, onCheckedChange = onChange, modifier = Modifier.testTag("service_switch"))
            }
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.service_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            AnimatedContent(if (isOn) R.string.service_on else R.string.service_off, label = "serviceSummary") { summary ->
                Text(stringResource(summary), style = MaterialTheme.typography.bodyLarge, color = content.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
private fun ShortcutsSection(
    settings: KeymapperSettings,
    labels: BindingLabels,
    onChange: (HotkeySlot) -> Unit,
    onHintChange: (Boolean) -> Unit,
    onLabelOpacityChange: (Int) -> Unit,
) {
    SettingsSection(stringResource(R.string.hotkeys_title)) {
        HotkeyRow(Icons.Outlined.EditNote, R.string.hotkey_editor, labels.ofHotkey(settings.editorHotkey)) { onChange(HotkeySlot.EDITOR) }
        RowDivider()
        HotkeyRow(Icons.Outlined.PauseCircle, R.string.hotkey_pause, labels.ofHotkey(settings.pauseHotkey)) { onChange(HotkeySlot.PAUSE) }
        RowDivider()
        SettingRow(
            Icons.Outlined.Lightbulb,
            stringResource(R.string.hint_setting),
            null,
            onClick = { onHintChange(!settings.isHintShown) },
        ) {
            Switch(checked = settings.isHintShown, onCheckedChange = onHintChange)
        }
        RowDivider()
        LabelOpacityRow(settings.labelOpacity, onLabelOpacityChange)
    }
}

/** How strong the keys drawn over the game are, from off to full, in steps of 10. */
@Composable
private fun LabelOpacityRow(opacity: Int, onChange: (Int) -> Unit) {
    val value = if (opacity == 0) stringResource(R.string.label_opacity_off) else "$opacity%"
    SettingRow(
        Icons.Outlined.Keyboard,
        stringResource(R.string.label_opacity_setting),
        value,
        onClick = null,
        supporting = {
            Slider(
                value = opacity.toFloat(),
                onValueChange = { onChange(Math.round(it / LABEL_OPACITY_STEP) * LABEL_OPACITY_STEP) },
                valueRange = 0f..KeymapperSettings.MAX_LABEL_OPACITY.toFloat(),
            )
        },
    )
}

/** A shortcut: its name, the keys as key caps under it, and Change. */
@Composable
private fun HotkeyRow(icon: ImageVector, title: Int, value: String, onChange: () -> Unit) {
    SettingRow(icon, stringResource(title), null, onClick = onChange, supporting = { KeyCaps(value) }) {
        FilledTonalButton(onClick = onChange) { Text(stringResource(R.string.change)) }
    }
}

/** The games: a title and the cards in as many columns as fit. */
@Composable
private fun GamesSection(
    games: List<Profile>,
    modifier: Modifier,
    store: KeyMapperStore,
    onAdd: () -> Unit,
    onEdit: (Profile) -> Unit,
    onExport: (String) -> Unit,
) {
    Column(modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.games_title))
            if (games.isNotEmpty()) Pill(games.size.toString(), Modifier.padding(start = 2.dp, bottom = 10.dp))
        }
        if (games.isEmpty()) EmptyGames(onAdd)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / GAME_CARD_MIN_WIDTH).toInt().coerceAtLeast(1)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                games.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { profile ->
                            key(profile.packageName) { GameCard(profile, Modifier.weight(1f), onEdit, onExport, store) }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyGames(onAdd: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(PanelShape).background(MaterialTheme.colorScheme.surface)) {
        EmptyState(Icons.Outlined.SportsEsports, stringResource(R.string.games_empty)) {
            Button(onClick = onAdd, modifier = Modifier.testTag("empty_add_game_button")) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_game))
            }
        }
    }
}

/** A game: its icon and name with the switch, the sensitivity slider and its actions. */
@Composable
private fun GameCard(profile: Profile, modifier: Modifier, onEdit: (Profile) -> Unit, onExport: (String) -> Unit, store: KeyMapperStore) {
    var isDeleting by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val border by animateColorAsState(
        if (isHovered) MaterialTheme.colorScheme.outlineVariant else Color.Transparent,
        label = "gameBorder",
    )
    val iconAlpha by animateFloatAsState(if (profile.isEnabled) 1f else 0.45f, label = "gameIcon")
    Column(
        modifier.clip(PanelShape).background(MaterialTheme.colorScheme.surface).border(1.dp, border, PanelShape)
            .hoverable(interaction).padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(profile.packageName, profile.label, Modifier.graphicsLayer { alpha = iconAlpha }, size = 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    profile.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    profile.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = profile.isEnabled, onCheckedChange = { store.saveProfile(profile.copy(isEnabled = it)) })
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.sensitivity_value, String.format(Locale.getDefault(), "%.1f", profile.sensitivity)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = profile.sensitivity,
            onValueChange = { store.saveProfile(profile.copy(sensitivity = (Math.round(it * 10f) / 10f))) },
            valueRange = Profile.MIN_SENSITIVITY..Profile.MAX_SENSITIVITY,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Keyboard, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.hide_input),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = profile.isInputHidden, onCheckedChange = { store.saveProfile(profile.copy(isInputHidden = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.TouchApp, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.mouse_touch),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = profile.isMouseTouch, onCheckedChange = { store.saveProfile(profile.copy(isMouseTouch = it)) })
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { onEdit(profile) }, modifier = Modifier.testTag("edit_layout_${profile.packageName}")) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.edit_layout))
            }
            Spacer(Modifier.weight(1f))
            ToolButton(Icons.Outlined.Share, R.string.export_profile) { onExport(profile.packageName) }
            ToolButton(Icons.Outlined.Delete, R.string.delete, tint = MaterialTheme.colorScheme.error) { isDeleting = true }
        }
    }
    if (isDeleting) {
        AlertDialog(
            onDismissRequest = { isDeleting = false },
            icon = {
                IconBadge(
                    Icons.Outlined.Delete,
                    size = 56.dp,
                    shape = RoundedCornerShape(18.dp),
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )
            },
            title = { Text(stringResource(R.string.delete_title, profile.label), fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                Button(
                    onClick = { isDeleting = false; store.deleteProfile(profile.packageName) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = { TextButton(onClick = { isDeleting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** An icon button with a tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolButton(icon: ImageVector, label: Int, tint: Color = LocalContentColor.current, onClick: () -> Unit) {
    val text = stringResource(label)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(text) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = text, tint = tint) }
    }
}

@Composable
private fun AddGameDialog(choices: List<GameChoice>, onDismiss: () -> Unit, onPick: (GameChoice) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            IconBadge(
                Icons.Filled.SportsEsports,
                size = 56.dp,
                shape = RoundedCornerShape(18.dp),
                container = MaterialTheme.colorScheme.primaryContainer,
                content = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        },
        title = { Text(stringResource(R.string.add_game_title), fontWeight = FontWeight.SemiBold) },
        text = {
            if (choices.isEmpty()) {
                Text(stringResource(R.string.no_games_found), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(choices, key = { it.packageName }) { choice -> ChoiceRow(choice) { onPick(choice) } }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** An app to pick: its icon and name, highlighted under the pointer. */
@Composable
private fun ChoiceRow(choice: GameChoice, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RowShape).background(hoverColor(isHovered)).hoverable(interaction)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(choice.packageName, choice.label, size = 36.dp)
        Spacer(Modifier.width(14.dp))
        Text(choice.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
