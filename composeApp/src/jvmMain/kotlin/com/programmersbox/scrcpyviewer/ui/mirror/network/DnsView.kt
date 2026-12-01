package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.DnsInfo
import com.programmersbox.scrcpyviewer.capture.DnsRecord
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.dnsRcodeName
import com.programmersbox.scrcpyviewer.capture.dnsTypeName
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

private val TYPE_COL = 52.dp
private val TTL_COL = 64.dp

/** A record's time to live: "45 s" under two minutes, "5 min" under two hours, else "3 h". */
internal fun ttlText(seconds: Long): String = when {
    seconds < 120 -> "$seconds s"
    seconds < 7_200 -> "${seconds / 60} min"
    else -> "${seconds / 3_600} h"
}

/** The answer's headline: "NOERROR", "NXDOMAIN (the name doesn't exist)", or why there is none yet. */
internal fun dnsAnswerText(e: Exchange): String {
    val rcode = e.dns?.rcode
    return when {
        rcode == null && e.error != null -> "No answer: ${e.error}"
        rcode == null -> "Waiting for the answer"
        else -> dnsRcodeName(rcode) + when (rcode) {
            2 -> " (the server failed)"
            3 -> " (the name doesn't exist)"
            5 -> " (the server refused)"
            else -> ""
        }
    }
}

/**
 * A DNS lookup: the question (name, record type, server, time to answer, the answer's code), then the answers as a
 * table of type, data and time to live; a record for another name than the question's (after a CNAME) shows its name
 * above its data. The table's columns are fixed but data, so it reads the same at every width. The answers fade in
 * when they arrive (they appear at once under reduced motion).
 */
@Composable
internal fun DnsView(e: Exchange, motion: Boolean) {
    val dns = e.dns ?: return Empty("No lookup recorded", null)
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    Section("Question", null, motion) {
        KeyValues(
            listOfNotNull(
                "Name" to dns.question.name,
                "Type" to dnsTypeName(dns.question.type),
                "Server" to dns.server,
                "Answer" to dnsAnswerText(e),
                e.timing.ttfbMs?.let { "Time" to "$it ms" },
            ),
        )
    }
    Section("Answers", dns.answers.size.takeIf { dns.rcode != null }, motion) {
        AnimatedContent(
            dns.rcode != null,
            Modifier.fillMaxWidth(),
            transitionSpec = {
                if (motion) (fadeIn(tween(220)) togetherWith fadeOut(tween(90))).using(SizeTransform { _, _ -> layoutSpring() })
                else EnterTransition.None togetherWith ExitTransition.None
            },
            contentAlignment = Alignment.TopStart,
        ) { answered ->
            when {
                !answered -> Text(
                    if (e.error != null) "No answer: ${e.error}" else "Waiting for the answer…",
                    style = MaterialTheme.typography.bodySmall, color = if (e.error != null) colors.error else colors.onSurfaceVariant,
                )
                dns.answers.isEmpty() -> Text(
                    if (dns.rcode == 0) "The server answered with no records." else dnsAnswerText(e),
                    style = MaterialTheme.typography.bodySmall, color = if (dns.rcode == 0) colors.onSurfaceVariant else colors.error,
                )
                else -> AnswersTable(dns, p)
            }
        }
    }
}

@Composable
private fun AnswersTable(dns: DnsInfo, p: NetPalette) {
    val colors = MaterialTheme.colorScheme
    val head = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceContainerLow, RoundedCornerShape(10.dp)).padding(vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("TYPE", Modifier.width(TYPE_COL), style = head, color = colors.onSurfaceVariant, maxLines = 1)
            Text("DATA", Modifier.weight(1f), style = head, color = colors.onSurfaceVariant, maxLines = 1)
            Text("TTL", Modifier.width(TTL_COL), style = head, color = colors.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
        }
        SelectionContainer {
            Column {
                dns.answers.forEachIndexed { i, a ->
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                    AnswerRow(a, a.name.equals(dns.question.name, ignoreCase = true), p)
                }
            }
        }
    }
}

@Composable
private fun AnswerRow(a: DnsRecord, sameName: Boolean, p: NetPalette) {
    val colors = MaterialTheme.colorScheme
    val mono = NetMono.copy(fontSize = 11.5.sp, lineHeight = 17.sp)
    Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(dnsTypeName(a.type), Modifier.width(TYPE_COL), style = mono.copy(fontWeight = FontWeight.Medium), color = p.key, maxLines = 1)
        Column(Modifier.weight(1f)) {
            if (!sameName) Text(a.name, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(a.data, style = mono)
        }
        Text(ttlText(a.ttl), Modifier.width(TTL_COL), style = mono, color = colors.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
    }
}
