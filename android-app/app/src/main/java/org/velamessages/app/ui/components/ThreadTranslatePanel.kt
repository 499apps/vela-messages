package org.velamessages.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.velamessages.app.platform.translation.TranslationResult
import org.velamessages.app.platform.translation.VelaLanguage
import org.velamessages.app.platform.translation.VelaTranslationService

private enum class LanguagePickerTarget {
    RECEIVE, LEFT, RIGHT
}

@Composable
fun ThreadTranslatePanel(
    receiveLangCode: String,
    sourceLangCode: String,
    targetLangCode: String,
    customLibreTranslateUrl: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onChangeReceiveLang: (String) -> Unit,
    onChangeSourceLang: (String) -> Unit,
    onChangeTargetLang: (String) -> Unit,
    onSwapLanguages: () -> Unit,
    onCopyTranslation: (String) -> Unit,
    onInsertIntoComposer: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val receiveLang = remember(receiveLangCode) { VelaTranslationService.languageByCode(receiveLangCode) }
    val sourceLang = remember(sourceLangCode) { VelaTranslationService.languageByCode(sourceLangCode) }
    val targetLang = remember(targetLangCode) { VelaTranslationService.languageByCode(targetLangCode) }

    var leftText by remember { mutableStateOf("") }
    var translationResult by remember { mutableStateOf<TranslationResult?>(null) }
    var isTranslating by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf<LanguagePickerTarget?>(null) }

    LaunchedEffect(leftText, sourceLangCode, targetLangCode, customLibreTranslateUrl) {
        val clean = leftText.trim()
        if (clean.isEmpty()) {
            translationResult = null
            isTranslating = false
            return@LaunchedEffect
        }
        isTranslating = true
        delay(300L)
        translationResult = VelaTranslationService.translate(
            text = clean,
            sourceLang = sourceLangCode,
            targetLang = targetLangCode,
            customEndpoint = customLibreTranslateUrl
        )
        isTranslating = false
    }

    val panelShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, panelShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, panelShape)
            .testTag("translate_two_column_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Compact header bar: Translate title + Incoming target chip + expand toggle + close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Translate",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier
                        .testTag("translate_receive_lang_button")
                        .clickable { pickerTarget = LanguagePickerTarget.RECEIVE }
                ) {
                    Text(
                        text = "Incoming → ${receiveLang.name} ▾",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                        contentDescription = if (expanded) "Collapse translator" else "Expand translator",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close translate mode",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (expanded) {
                // Language selector strip for 2-column live translator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("translate_left_lang_button")
                            .clickable { pickerTarget = LanguagePickerTarget.LEFT }
                    ) {
                        Text(
                            text = "${sourceLang.name} ▾",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            val prevRight = translationResult?.translatedText.orEmpty()
                            onSwapLanguages()
                            if (prevRight.isNotBlank()) leftText = prevRight
                        },
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("translate_swap_langs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwapHoriz,
                            contentDescription = "Swap languages",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("translate_right_lang_button")
                            .clickable { pickerTarget = LanguagePickerTarget.RIGHT }
                    ) {
                        Text(
                            text = "${targetLang.name} ▾",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                // 2-Column Side-by-Side Workspace (Your Language | Live Translation)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    OutlinedTextField(
                        value = leftText,
                        onValueChange = { leftText = it },
                        placeholder = {
                            Text(
                                text = "Type in ${sourceLang.name}…",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingIcon = if (leftText.isNotEmpty()) {
                            {
                                IconButton(
                                    onClick = { leftText = "" },
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear text",
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        } else null,
                        keyboardOptions = EnglishTextFormatting.sentenceKeyboardOptions,
                        minLines = 3,
                        maxLines = 5,
                        textStyle = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 94.dp, max = 136.dp)
                            .testTag("translate_left_input")
                    )

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 94.dp, max = 136.dp)
                            .testTag("translate_right_output")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            when {
                                isTranslating -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            text = "Translating…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                translationResult?.errorMessage != null -> {
                                    Text(
                                        text = translationResult?.errorMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                !translationResult?.translatedText.isNullOrBlank() -> {
                                    Text(
                                        text = translationResult?.translatedText.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                else -> {
                                    Text(
                                        text = "${targetLang.name} translation appears here",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    )
                                }
                            }
                        }
                    }
                }

                // Action buttons for Copy-Paste & 1-Tap Insert into Chat Composer
                val translatedOutput = translationResult?.translatedText.orEmpty()
                val hasOutput = translatedOutput.isNotBlank() && translationResult?.errorMessage == null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = hasOutput,
                        onClick = { onCopyTranslation(translatedOutput) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("translate_copy_button")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy", maxLines = 1, softWrap = false)
                    }
                    Button(
                        enabled = hasOutput,
                        onClick = { onInsertIntoComposer(translatedOutput) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("translate_insert_button")
                    ) {
                        Text("Use in Chat", maxLines = 1, softWrap = false)
                    }
                }

                Text(
                    text = "On-demand only · Tap T on received messages to translate",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    pickerTarget?.let { target ->
        val currentCode = when (target) {
            LanguagePickerTarget.RECEIVE -> receiveLangCode
            LanguagePickerTarget.LEFT -> sourceLangCode
            LanguagePickerTarget.RIGHT -> targetLangCode
        }
        val dialogTitle = when (target) {
            LanguagePickerTarget.RECEIVE -> "Translate Incoming Messages To"
            LanguagePickerTarget.LEFT -> "Your Language (Left Column)"
            LanguagePickerTarget.RIGHT -> "Translate To (Right Column)"
        }
        LanguagePickerDialog(
            title = dialogTitle,
            selectedCode = currentCode,
            onSelect = { lang ->
                when (target) {
                    LanguagePickerTarget.RECEIVE -> onChangeReceiveLang(lang.code)
                    LanguagePickerTarget.LEFT -> onChangeSourceLang(lang.code)
                    LanguagePickerTarget.RIGHT -> onChangeTargetLang(lang.code)
                }
                pickerTarget = null
            },
            onDismiss = { pickerTarget = null }
        )
    }
}

@Composable
fun LanguagePickerDialog(
    title: String,
    selectedCode: String,
    onSelect: (VelaLanguage) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) VelaTranslationService.SUPPORTED_LANGUAGES
        else VelaTranslationService.SUPPORTED_LANGUAGES.filter {
            it.name.lowercase().contains(q) ||
                it.nativeName.lowercase().contains(q) ||
                it.code.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("Search language…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.code }) { lang ->
                        val isSelected = lang.code.equals(selectedCode, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lang_option_${lang.code}")
                                .clickable { onSelect(lang) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${lang.name} · ${lang.nativeName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = lang.code.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
