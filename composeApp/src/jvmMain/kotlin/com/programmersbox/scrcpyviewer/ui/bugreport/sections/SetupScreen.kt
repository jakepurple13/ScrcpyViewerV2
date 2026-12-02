package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.SetupData
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring

private const val SetupTitle = "Device setup"
private const val SetupSub = "Users, accounts, management and input."

/** The device owner's pill. */
const val ManagedPill = "Managed"

private val FactsShape = RoundedCornerShape(12.dp)
private val PillShape = RoundedCornerShape(50)

/**
 * A Device setup fact: [label] and its [value]; a non-empty [list] opens under the row when the row is clicked.
 * [managed] puts the "Managed" pill after the value.
 */
internal data class SetupFact(
    val label: String,
    val value: String,
    val list: List<String> = emptyList(),
    val managed: Boolean = false,
)

/**
 * How the phone is set up and managed: facts on users, account types (never account names), the device owner (with a
 * "Managed" pill), profile owners, device admins, allowed launchers and keyboards (lists of several open on click),
 * then "Changed settings" as bars by change count. A fact the report lacks is left out. [data] null: "Not in this
 * report".
 */
@Composable
fun SetupScreen(data: SetupData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen(SetupTitle, modifier)
    val grow = rememberBarGrowth()
    val facts = setupFacts(data)
    val open = remember { mutableStateMapOf<String, Boolean>() }
    SectionList(SetupTitle, SetupSub, modifier) { _ ->
        if (facts.isNotEmpty()) {
            item(key = "facts") { SetupFacts(facts, open) }
        }
        if (data.changedSettings.isNotEmpty()) {
            item(key = "settings") {
                // The bars sit inside a card: they stack by the card's inner width, not the list's.
                BoxWithConstraints {
                    val stacked = barsStacked(maxWidth - BarCardPadH * 2)
                    val most = data.changedSettings.maxOf { it.second }.coerceAtLeast(1)
                    BarCard("Changed settings", "Most changed, from the settings history") {
                        for ((key, n) in data.changedSettings) {
                            LabeledBar(key, changesText(n), n.toFloat() / most, stacked, monospace = true, growth = grow)
                        }
                    }
                }
            }
        }
    }
}

/** The facts block's rows, in order; a fact the report lacks is left out. Account names are never part of it. */
internal fun setupFacts(data: SetupData): List<SetupFact> = listOfNotNull(
    data.users.takeIf { it.isNotEmpty() }?.let { users ->
        SetupFact("Users", "${users.size} · " + users.joinToString(", ") { it.name?.lowercase() ?: "user ${it.id}" })
    },
    if (data.hasAccounts) SetupFact("Accounts", accountsText(data.accountTypes)) else null,
    if (data.hasPolicy) {
        SetupFact("Device owner", data.deviceOwner ?: "None", managed = data.deviceOwner != null)
    } else {
        null
    },
    data.profileOwners.takeIf { it.isNotEmpty() }?.let { listFact("Profile owner", it, "profile owners") },
    if (data.hasPolicy) {
        if (data.admins.isEmpty()) SetupFact("Device admins", "None") else listFact("Device admins", data.admins, "admins")
    } else {
        null
    },
    data.launchers.takeIf { it.isNotEmpty() }?.let { SetupFact("Allowed launchers", it.joinToString(", ")) },
    data.keyboards.takeIf { it.isNotEmpty() }?.let { listFact("Keyboards", it, "keyboards") },
)

/** One package as the value, else "[n] [noun]" with the packages to open under it. */
private fun listFact(label: String, packages: List<String>, noun: String): SetupFact =
    if (packages.size == 1) SetupFact(label, packages.single()) else SetupFact(label, "${packages.size} $noun", packages)

/** "1 · com.google.work", "3 · com.google ×2, com.whatsapp", or "None". */
internal fun accountsText(types: Map<String, Int>): String {
    val total = types.values.sum()
    if (total == 0) return "None"
    return "$total · " + types.entries.joinToString(", ") { (type, n) -> if (n > 1) "$type ×$n" else type }
}

/** "1 change", "5 changes". */
internal fun changesText(n: Int): String = if (n == 1) "1 change" else "$n changes"

@Composable
private fun SetupFacts(facts: List<SetupFact>, open: MutableMap<String, Boolean>) {
    Surface(Modifier.fillMaxWidth(), shape = FactsShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            for (f in facts) {
                if (f.list.isEmpty()) {
                    FactRow(f, expanded = null, Modifier)
                } else {
                    val expanded = open[f.label] == true
                    FactRow(
                        f, expanded,
                        Modifier
                            .clickable(role = Role.Button, onClickLabel = if (expanded) "Hide list" else "Show list") {
                                open[f.label] = !expanded
                            }
                            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                    )
                    PackageList(f.list, expanded)
                }
            }
        }
    }
}

/** A label and value row; [expanded] non-null adds a chevron that turns when the row's list opens. */
@Composable
private fun FactRow(f: SetupFact, expanded: Boolean?, modifier: Modifier) {
    val reduce = LocalReduceMotion.current
    val turn by animateFloatAsState(
        if (expanded == true) 180f else 0f,
        if (reduce) snap() else tween(200),
        label = "chevron",
    )
    AdaptiveRow(
        text = {
            Text(f.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        control = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    f.value, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                )
                if (f.managed) ManagedTag()
                if (expanded != null) {
                    Icon(
                        Icons.Outlined.ExpandMore, contentDescription = null,
                        modifier = Modifier.size(18.dp).rotate(turn),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        textMin = 140.dp,
    )
}

/** A fact's packages, monospace, opening and closing with the layout spring (a fade under reduced motion). */
@Composable
private fun PackageList(packages: List<String>, expanded: Boolean) {
    val reduce = LocalReduceMotion.current
    AnimatedVisibility(
        expanded,
        enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring(), expandFrom = Alignment.Top) + fadeIn(tween(150)),
        exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (p in packages) {
                Text(
                    p,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                )
            }
        }
    }
}

@Composable
private fun ManagedTag() {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.tertiaryContainer, shape = PillShape) {
        Text(
            ManagedPill, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = scheme.onTertiaryContainer,
        )
    }
}
