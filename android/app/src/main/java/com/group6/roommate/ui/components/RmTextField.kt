package com.group6.roommate.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.group6.roommate.ui.theme.RoomMateTheme

@Composable
fun RmTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    warning: String? = null,
    password: Boolean = false,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    placeholder: String? = null,
    containerColor: Color = RoomMateTheme.colors.input,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    passwordVisible: Boolean = false,
    grouped: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val body = MaterialTheme.typography.bodyLarge
    val footnote = MaterialTheme.typography.bodySmall
    val secondary = RoomMateTheme.colors.textSecondary
    val warningColor = RoomMateTheme.colors.warning
    val border = when {
        error != null -> Modifier.border(1.dp, colors.error, shape)
        warning != null -> Modifier.border(1.dp, warningColor, shape)
        else -> Modifier
    }
    val fieldLabel: @Composable () -> Unit = {
        Text(label, Modifier.clearAndSetSemantics {}, color = secondary, style = footnote)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!grouped) fieldLabel()
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).background(containerColor, shape)
                .then(border).semantics {
                    contentDescription = label
                    if (error != null) this.error(error)
                },
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = body.copy(color = colors.onSurface.copy(alpha = if (enabled) 1f else 0.38f)),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = if (password) keyboardOptions.copy(keyboardType = KeyboardType.Password) else keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = if (password && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { field ->
                Row(
                    Modifier.padding(horizontal = if (grouped) 0.dp else 14.dp, vertical = if (grouped) 2.dp else 10.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (grouped) fieldLabel()
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty() && placeholder != null) {
                                Text(placeholder, Modifier.clearAndSetSemantics {}, color = secondary, style = body)
                            }
                            field()
                        }
                    }
                    trailingContent?.invoke()
                }
            },
        )
        if (error != null) Text(error, Modifier.clearAndSetSemantics {}, color = colors.error, style = footnote)
        else if (warning != null) Text(warning, color = warningColor, style = footnote)
    }
}
