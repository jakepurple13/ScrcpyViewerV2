package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.onWarnContainerColor
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import com.programmersbox.scrcpyviewer.ui.theme.warnContainerColor

/** The Overview's "N parts missing" pill's test tag. */
const val MissingPartsTag = "overviewMissingParts"

/** "1 part missing", "5 parts missing". */
internal fun missingPartsLabel(count: Int) = if (count == 1) "1 part missing" else "$count parts missing"

/**
 * An amber "[missing] parts missing" pill that opens Report health through [onClick]. Hidden at 0; it fades in and
 * its row grows on [layoutSpring] (a fade alone under reduced motion). The last count stays while it leaves.
 */
@Composable
internal fun MissingPartsPill(missing: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val fade = tween<Float>(150)
    var shown by remember { mutableIntStateOf(missing) }
    if (missing > 0) shown = missing
    AnimatedVisibility(
        missing > 0,
        modifier = modifier,
        enter = if (reduce) fadeIn(fade) else fadeIn(fade) + expandVertically(layoutSpring(), expandFrom = Alignment.Top),
        exit = if (reduce) fadeOut(fade) else fadeOut(fade) + shrinkVertically(layoutSpring(), shrinkTowards = Alignment.Top),
    ) {
        Surface(
            onClick = onClick,
            shape = styledCorner(999.dp),
            color = warnContainerColor(),
            contentColor = onWarnContainerColor(),
            modifier = Modifier.padding(top = 4.dp).pointerHoverIcon(PointerIcon.Hand).testTag(MissingPartsTag),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    missingPartsLabel(shown), Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Open Report health",
                    modifier = Modifier.padding(start = 4.dp).size(18.dp),
                )
            }
        }
    }
}
