package org.velamessages.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.velamessages.app.BuildConfig
import java.net.URLEncoder

private const val GITHUB_ISSUES_NEW_URL = "https://github.com/499apps/vela-messages/issues/new"
const val FEEDBACK_EMAIL_ADDRESS = "499.applications@gmail.com"

enum class FeedbackCategory(
    val label: String,
    val githubLabel: String,
    val subjectPrefix: String
) {
    FEATURE("Feature Request", "enhancement", "[Feature]"),
    PERFORMANCE("Performance Improvement", "performance", "[Performance]"),
    UX("UI / UX Polish", "ux", "[UX]"),
    BUG("Bug Report", "bug", "[Bug]")
}

data class FeedbackDraft(
    val category: FeedbackCategory,
    val title: String,
    val details: String,
    val includeAppInfo: Boolean = true
)

private fun encodeQueryComponent(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

/**
 * Builds the transparent, PII-free feedback body.
 * Only appends app version, build number, and Android API level when [FeedbackDraft.includeAppInfo] is true.
 */
fun buildFeedbackBody(
    draft: FeedbackDraft,
    appVersion: String,
    versionCode: Int,
    androidApi: Int
): String {
    val cleanTitle = draft.title.trim()
    val cleanDetails = draft.details.trim()
    return buildString {
        appendLine("### ${draft.category.label}")
        if (cleanTitle.isNotEmpty()) {
            appendLine("**Summary:** $cleanTitle")
            appendLine()
        }
        if (cleanDetails.isNotEmpty()) {
            appendLine(cleanDetails)
            appendLine()
        }
        if (draft.includeAppInfo) {
            appendLine("---")
            append("App Info: Vela Messages v$appVersion (Build $versionCode) · Android API $androidApi")
        }
    }.trimEnd()
}

/**
 * Builds a pre-filled GitHub Issues URL with zero background network calls.
 * User reviews and submits the issue directly inside their browser.
 */
fun buildGitHubIssueUrl(
    draft: FeedbackDraft,
    appVersion: String,
    versionCode: Int,
    androidApi: Int
): String {
    val cleanTitle = draft.title.trim().ifEmpty { draft.category.label }
    val fullTitle = "${draft.category.subjectPrefix} $cleanTitle"
    val body = buildFeedbackBody(draft, appVersion, versionCode, androidApi)
    return "$GITHUB_ISSUES_NEW_URL" +
        "?title=${encodeQueryComponent(fullTitle)}" +
        "&labels=${encodeQueryComponent(draft.category.githubLabel)}" +
        "&body=${encodeQueryComponent(body)}"
}

/**
 * Builds a pre-filled `mailto:` URI targeting [FEEDBACK_EMAIL_ADDRESS].
 * User reviews and sends directly inside their own email app.
 */
fun buildFeedbackMailtoUri(
    draft: FeedbackDraft,
    appVersion: String,
    versionCode: Int,
    androidApi: Int
): String {
    val cleanTitle = draft.title.trim().ifEmpty { draft.category.label }
    val subject = "${draft.category.subjectPrefix} $cleanTitle"
    val body = buildFeedbackBody(draft, appVersion, versionCode, androidApi)
    return "mailto:$FEEDBACK_EMAIL_ADDRESS" +
        "?subject=${encodeQueryComponent(subject)}" +
        "&body=${encodeQueryComponent(body)}"
}

/**
 * Zero-telemetry, open-source compliant Feature Request & Feedback Dialog.
 * Never makes HTTP requests and never collects messages, contacts, or identifiers.
 * Hands off strictly what the user writes to GitHub Issues (browser) or their Email app.
 */
@Composable
fun FeedbackFormDialog(
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSendEmail: (String) -> Unit,
    appVersion: String = BuildConfig.VERSION_NAME,
    versionCode: Int = BuildConfig.VERSION_CODE,
    androidApi: Int = android.os.Build.VERSION.SDK_INT
) {
    var category by remember { mutableStateOf(FeedbackCategory.FEATURE) }
    var title by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var includeAppInfo by remember { mutableStateOf(true) }
    val canSubmit = title.isNotBlank() || details.isNotBlank()
    val currentDraft = FeedbackDraft(
        category = category,
        title = title,
        details = details,
        includeAppInfo = includeAppInfo
    )
    val infoPreview = "Vela Messages v$appVersion (Build $versionCode) · Android API $androidApi"

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Request Feature / Feedback",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Zero telemetry · Nothing is sent automatically. Opens GitHub or your email app with only what you write.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Text(
                    text = "Category",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FeedbackCategory.entries.forEach { option ->
                        val selected = category == option
                        Surface(
                            onClick = { category = option },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            contentColor = if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp)
                                .testTag("feedback_category_${option.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Short title") },
                    placeholder = { Text("e.g., Faster scroll in large threads") },
                    singleLine = true,
                    keyboardOptions = EnglishTextFormatting.sentenceKeyboardOptions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_title_input")
                )

                OutlinedTextField(
                    value = details,
                    onValueChange = { details = it },
                    label = { Text("Details (avoid private SMS or phone numbers)") },
                    placeholder = { Text("Describe the feature, slowdown, or improvement…") },
                    minLines = 3,
                    maxLines = 6,
                    keyboardOptions = EnglishTextFormatting.sentenceKeyboardOptions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_details_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = "Include app version & Android API",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = infoPreview,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = includeAppInfo,
                        onCheckedChange = { includeAppInfo = it },
                        modifier = Modifier
                            .semantics { contentDescription = "Include app version and Android API" }
                            .testTag("feedback_include_app_info_switch")
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        enabled = canSubmit,
                        onClick = {
                            val url = buildGitHubIssueUrl(currentDraft, appVersion, versionCode, androidApi)
                            onOpenUrl(url)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("feedback_submit_github")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "  Open on GitHub Issues",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        enabled = canSubmit,
                        onClick = {
                            val mailto = buildFeedbackMailtoUri(currentDraft, appVersion, versionCode, androidApi)
                            onSendEmail(mailto)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("feedback_submit_email")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "  Draft in Email App",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("feedback_cancel_button")
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}
