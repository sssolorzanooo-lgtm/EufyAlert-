package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.notifications.EufyNotificationFilter
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.GraphiteContainer
import com.example.ui.theme.SteelBorder

@Composable
fun BundleTriggerWordsCard(
    triggerWords: List<String>,
    onAddWord: (String) -> Unit,
    onRemoveWord: (String) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false
) {
    var draft by remember { mutableStateOf("") }
    val defaultNormalized = remember {
        EufyNotificationFilter.DEFAULT_TRIGGER_WORDS.map { it.lowercase() }
    }
    val matchesDefaults = triggerWords.map { it.lowercase() } == defaultNormalized

    fun submitDraft() {
        val cleaned = draft.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isNotEmpty()) {
            onAddWord(cleaned)
            draft = ""
        }
    }

    val bodyContent: @Composable () -> Unit = {
        Column(
            verticalArrangement = Arrangement.spacedBy(if (embedded) 10.dp else 12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .then(if (embedded) Modifier.testTag("settings_trigger_words_card") else Modifier)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!embedded) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AmberContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FilterAlt,
                            contentDescription = null,
                            tint = SignalAmber,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_trigger_words_title),
                        style = if (embedded) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        fontWeight = if (embedded) FontWeight.Medium else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (triggerWords.isEmpty()) {
                            "0 words active"
                        } else {
                            "${triggerWords.size} active · saved automatically"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (triggerWords.isEmpty()) AlertCoral else SignalAmber
                    )
                }
                if (!matchesDefaults) {
                    TextButton(
                        onClick = onResetDefaults,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("trigger_words_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Reset default trigger words",
                            tint = SignalAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Reset",
                            color = SignalAmber
                        )
                    }
                }
            }

            Text(
                text = if (embedded) {
                    "Requires a matching device and at least one word below."
                } else {
                    stringResource(R.string.settings_trigger_words_body)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.settings_trigger_words_hint),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitDraft() }),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SignalAmber,
                        unfocusedBorderColor = SteelBorder,
                        focusedContainerColor = ObsidianCanvas,
                        unfocusedContainerColor = ObsidianCanvas,
                        cursorColor = SignalAmber
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("trigger_words_input")
                )

                Button(
                    onClick = { submitDraft() },
                    enabled = draft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SignalAmber,
                        contentColor = ObsidianCanvas
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("trigger_words_add_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add")
                }
            }

            if (triggerWords.isEmpty()) {
                Surface(
                    color = AlertCoral.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AlertCoral.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .testTag("trigger_words_empty_notice")
                ) {
                    Text(
                        text = stringResource(R.string.settings_trigger_words_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = AlertCoral,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else if (embedded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    triggerWords.forEachIndexed { index, word ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = SteelBorder.copy(alpha = 0.5f),
                                thickness = 1.dp
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("trigger_word_row_${word.lowercase().replace(" ", "_")}")
                        ) {
                            Text(
                                text = word,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 10.dp)
                            )
                            IconButton(
                                onClick = { onRemoveWord(word) },
                                modifier = Modifier.testTag(
                                    "trigger_word_remove_${word.lowercase().replace(" ", "_")}"
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove $word",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    triggerWords.forEach { word ->
                        Surface(
                            color = GraphiteContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SteelBorder, RoundedCornerShape(12.dp))
                                .testTag("trigger_word_row_${word.lowercase().replace(" ", "_")}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 4.dp)
                            ) {
                                Text(
                                    text = word,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 12.dp)
                                )
                                IconButton(
                                    onClick = { onRemoveWord(word) },
                                    modifier = Modifier.testTag(
                                        "trigger_word_remove_${word.lowercase().replace(" ", "_")}"
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove $word",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (embedded) {
        Box(modifier = modifier.fillMaxWidth()) {
            bodyContent()
        }
    } else {
        Surface(
            color = SlateSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = modifier
                .fillMaxWidth()
                .border(1.dp, SignalAmber.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                .testTag("settings_trigger_words_card")
        ) {
            bodyContent()
        }
    }
}
