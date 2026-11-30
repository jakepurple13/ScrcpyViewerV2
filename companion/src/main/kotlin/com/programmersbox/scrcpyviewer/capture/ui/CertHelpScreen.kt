package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val SNIPPET = """<debug-overrides>
  <trust-anchors>
    <certificates src="user" />
  </trust-anchors>
</debug-overrides>"""

private fun bold(vararg parts: Pair<String, Boolean>): AnnotatedString = buildAnnotatedString {
    for ((text, strong) in parts) {
        if (strong) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text) } else append(text)
    }
}

/** How to install our certificate by hand: four steps, a Save button and an Open Settings button. */
@Composable
fun CertHelpScreen(
    onBack: () -> Unit,
    onSave: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onBack).defaultMinSize(minHeight = 40.dp)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(rememberVectorPainter(BackIcon), null, Modifier.size(18.dp), tint = scheme.primary)
            Text("Back", color = scheme.primary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(scheme.surfaceContainer).padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(scheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(rememberVectorPainter(CertIcon), null, Modifier.size(24.dp), tint = scheme.onSurfaceVariant) }
            Column(Modifier.weight(1f)) {
                Text("Read HTTPS from your apps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Android asks you to install the certificate yourself. It takes four taps.",
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface.copy(alpha = 0.85f),
                )
            }
        }
        Card {
            Step(1, bold("Tap " to false, "Save certificate" to true, ". It goes to Downloads as " to false, "scrcpy-vwr-ca.crt" to true, "." to false))
            Step(2, bold("Tap " to false, "Open Settings" to true, ", then " to false, "Install a certificate" to true, " › " to false, "CA certificate" to true, "." to false))
            Step(3, bold("Choose " to false, "Install anyway" to true, " and pick the file from Downloads." to false))
            Step(4, bold("Your debug build must trust user certificates:" to false))
            Box(
                Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(scheme.surfaceContainerHighest).horizontalScroll(rememberScrollState()).padding(12.dp),
            ) {
                Text(
                    SNIPPET, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 17.sp, softWrap = false,
                )
            }
        }
        Button("Save certificate", null, scheme.secondaryContainer, scheme.onSecondaryContainer, onSave)
        Button("Open Settings", SettingsIcon, scheme.primary, scheme.onPrimary, onOpenSettings)
        Text(
            "Release builds of other apps won’t trust it. On a rooted phone Scrcpy Vwr installs it for every app.",
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Step(n: Int, text: AnnotatedString) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(scheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Text("$n", color = scheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) }
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Button(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    fill: Color,
    content: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).clip(RoundedCornerShape(22.dp)).background(fill)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(rememberVectorPainter(icon), null, Modifier.size(18.dp), tint = content)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = content, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}
