package com.arcanatable

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Owner, Dec 28 ("Make sure all options in a popup have ample space to tap. They group really close together"):
 * every button in a pop-up is at least [HEIGHT] tall with [GAP] of dead space above and below it, and every menu item
 * likewise. Set once here and used by the shared buttons, so new pop-ups get it too.
 */
internal val LocalPopupTap = staticCompositionLocalOf { false }

/** Buttons draw an outline here, so the edge of what you can tap shows (question pop-ups). */
internal val LocalPopupOutline = staticCompositionLocalOf { false }

internal object ChimeraTapSpace {
    val HEIGHT = 48.dp
    val GAP = 4.dp
    val MENU_HEIGHT = 48.dp
    val MENU_GAP = 2.dp
    val SHAPE = RoundedCornerShape(12.dp)

    @Composable
    fun outline(enabled: Boolean) = BorderStroke(1.dp, if (enabled) Mint.copy(alpha = 0.55f) else Muted.copy(alpha = 0.25f))
}

internal fun Modifier.popupTap(): Modifier = padding(vertical = ChimeraTapSpace.GAP).heightIn(min = ChimeraTapSpace.HEIGHT)

internal fun Modifier.menuTap(): Modifier = padding(vertical = ChimeraTapSpace.MENU_GAP).heightIn(min = ChimeraTapSpace.MENU_HEIGHT)

/** Material's text button with pop-up spacing. */
@Composable
internal fun ChimeraTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.TextButton(onClick = onClick, modifier = modifier.popupTap(), enabled = enabled,
        shape = ChimeraTapSpace.SHAPE, border = if (LocalPopupOutline.current) ChimeraTapSpace.outline(enabled) else null, content = content)

/** Material's menu item with pop-up spacing. */
@Composable
internal fun ChimeraMenuItem(text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null) =
    androidx.compose.material3.DropdownMenuItem(text = text, onClick = onClick, modifier = modifier.menuTap(), enabled = enabled,
        leadingIcon = leadingIcon, trailingIcon = trailingIcon)
