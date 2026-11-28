package ua.svitlo.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private enum class Picker { Region, Operator, Group }

@Composable
internal fun AddressForm(
    model: SvitloModel,
    editing: Place?,
    language: Language,
    bottom: Dp,
    onBack: () -> Unit,
    onSaved: (Place) -> Unit,
) {
    var alias by rememberSaveable(editing?.id) {
        mutableStateOf(editing?.takeUnless { it.automaticLabel }?.label.orEmpty())
    }
    var regionId by rememberSaveable(editing?.id) { mutableStateOf(editing?.regionId) }
    var operatorId by rememberSaveable(editing?.id) { mutableStateOf(editing?.operatorId) }
    var group by rememberSaveable(editing?.id) { mutableStateOf(editing?.takeUnless { it.needsGroupReview }?.group) }
    var picker by rememberSaveable(editing?.id) { mutableStateOf<Picker?>(null) }
    var manual by rememberSaveable(editing?.id) { mutableStateOf(false) }

    val region = Regions.find(regionId)
    val operator = region?.operators?.firstOrNull { it.id == operatorId }
    var publishedGroups by remember(regionId, operatorId) { mutableStateOf(operator?.groups.orEmpty()) }
    LaunchedEffect(regionId, operatorId) {
        if (region != null && operator != null) publishedGroups = model.groups(region, operator)
    }

    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val showPicker: (Picker) -> Unit = {
        focus.clearFocus()
        picker = it
    }
    val title = stringResource(if (editing == null) R.string.add_address else R.string.edit_address)
    Page(
        bottom = bottom,
        header = {
            Row(Modifier.fillMaxWidth().padding(start = 9.dp, end = 20.dp, top = 7.dp, bottom = 8.dp)
                .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BackButton(onBack)
                Text(title, style = MaterialTheme.typography.headlineMedium)
            }
        },
    ) {
        item {
            OutlinedTextField(
                value = alias,
                onValueChange = { alias = it.take(80) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.address_name)) },
                placeholder = { Text(stringResource(R.string.name_example)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            )
            Spacer(Modifier.height(13.dp))
            FieldRow(stringResource(R.string.region), region?.name(language) ?: stringResource(R.string.select_region)) {
                showPicker(Picker.Region)
            }
            if (region != null) {
                FieldRow(
                    stringResource(R.string.operator),
                    operator?.name(language) ?: stringResource(R.string.select_operator),
                    onClick = if (region.operators.size > 1) ({ showPicker(Picker.Operator) }) else null,
                )
            }
            if (operator != null) {
                FieldRow(stringResource(R.string.queue), group ?: stringResource(R.string.select_queue)) {
                    showPicker(Picker.Group)
                }
                operator.website?.let { url ->
                    WebLink(stringResource(if (operator.publishedCodesOnly) R.string.address_schedule_lookup else R.string.queue_lookup), url)
                }
                Text(stringResource(if (operator.publishedCodesOnly) R.string.address_schedule_hint else R.string.queue_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp))
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    if (region != null && operator != null) {
                        focus.clearFocus()
                        onSaved(model.save(editing?.id, alias, region, operator, group))
                    }
                },
                enabled = region != null && operator != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.save_address)) }
        }
    }

    picker?.let { active ->
        ChoiceSheet(onDismiss = { picker = null }) {
            when (active) {
                Picker.Region -> RegionPicker(language, regionId) {
                    if (it.id != regionId) {
                        regionId = it.id
                        operatorId = it.operators.singleOrNull()?.id
                        group = null
                    }
                    picker = null
                }
                Picker.Operator -> ChoiceList(
                    title = stringResource(R.string.select_operator),
                    choices = region?.operators.orEmpty().map { it.id to it.name(language) },
                    selected = operatorId,
                ) {
                    if (it != operatorId) group = null
                    operatorId = it
                    picker = null
                }
                Picker.Group -> ChoiceList(
                    title = stringResource(R.string.select_queue),
                    choices = listOf("" to stringResource(R.string.no_queue)) +
                        if (operator?.publishedCodesOnly == true) publishedGroups.map { it to it }
                        else listOf("manual" to stringResource(R.string.manual_queue)) +
                        publishedGroups.map { it to it },
                    selected = group.orEmpty(),
                ) {
                    picker = null
                    if (it == "manual") manual = true else group = it.ifBlank { null }
                }
            }
        }
    }

    if (manual) ManualGroupDialog(group, { manual = false }) {
        group = it
        manual = false
    }
}

@Composable
private fun ChoiceSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(colors.scrim.copy(alpha = 0.33f))) {
            Box(Modifier.matchParentSize().clearAndSetSemantics {}
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss))
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()
                    .statusBarsPadding().imePadding(),
                shape = RoundedCornerShape(topStart = 27.dp, topEnd = 27.dp),
                color = colors.surface,
            ) {
                Box(Modifier.navigationBarsPadding().padding(top = 20.dp)) { content() }
            }
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(Modifier.fillMaxWidth().then(click).heightIn(min = 62.dp).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
        if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun RegionPicker(language: Language, selected: String?, onChoose: (Region) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val regions = remember(term) {
        Regions.all.filter {
            term.isEmpty() || listOf(it.ukrainian, it.russian, it.english).any { name ->
                name.contains(term, ignoreCase = true)
            }
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 24.dp)) {
        Text(stringResource(R.string.select_region), style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 5.dp),
            label = { Text(stringResource(R.string.search_region)) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        if (regions.isEmpty()) {
            Text(stringResource(R.string.nothing_found), modifier = Modifier.padding(vertical = 22.dp))
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 18.dp)) {
                items(regions, key = { it.id }) { region ->
                    ChoiceRow(region.name(language), selected == region.id) { onChoose(region) }
                }
            }
        }
    }
}

@Composable
private fun ChoiceList(title: String, choices: List<Pair<String, String>>, selected: String?, onChoose: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 530.dp).padding(horizontal = 24.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 7.dp))
        LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
            items(choices, key = { it.first }) { (value, label) ->
                ChoiceRow(label, selected == value) { onChoose(value) }
            }
        }
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 49.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
        .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(19.dp))
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ManualGroupDialog(existing: String?, onCancel: () -> Unit, onConfirm: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(existing.orEmpty()) }
    val normalized = value.trim().replace(',', '.')
    val valid = ValidQueue.matches(normalized)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.manual_queue)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.take(8) },
                label = { Text(stringResource(R.string.queue)) },
                placeholder = { Text("2.1") },
                isError = value.isNotBlank() && !valid,
                supportingText = {
                    if (value.isNotBlank() && !valid) Text(stringResource(R.string.invalid_queue))
                },
                singleLine = true,
            )
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton(onClick = { onConfirm(normalized) }, enabled = valid) { Text(stringResource(R.string.confirm)) }
        },
    )
}
