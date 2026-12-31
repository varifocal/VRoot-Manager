@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, androidx.compose.ui.text.ExperimentalTextApi::class)

package ab.c.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ab.c.R

internal object VdexTokens {
    fun scheme(context: Context, dark: Boolean): ColorScheme =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else if (dark) {
            darkColorScheme()
        } else {
            lightColorScheme()
        }

    fun flexFamily(
        wght: Int = 500,
        wdth: Float = 100f,
        rond: Float = 45f,
        grad: Float = 0f,
        opsz: Float = 16f,
    ): FontFamily =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            FontFamily(
                Font(
                    resId = R.font.google_sans_flex,
                    variationSettings = FontVariation.Settings(
                        FontVariation.weight(wght.coerceIn(1, 1000)),
                        FontVariation.Setting("wdth", wdth.coerceIn(25f, 151f)),
                        FontVariation.Setting("ROND", rond.coerceIn(0f, 100f)),
                        FontVariation.Setting("GRAD", grad.coerceIn(0f, 100f)),
                        FontVariation.Setting("opsz", opsz.coerceIn(6f, 144f)),
                    ),
                )
            )
        } else {
            FontFamily(Font(resId = R.font.google_sans_flex))
        }

    private val cachedTypography: Typography by lazy {
        val base = Typography()
        val display = flexFamily(wght = 740, wdth = 106f, rond = 75f, opsz = 36f)
        val headline = flexFamily(wght = 680, wdth = 104f, rond = 65f, opsz = 26f)
        val title = flexFamily(wght = 620, wdth = 102f, rond = 55f, opsz = 18f)
        val body = flexFamily(wght = 440, wdth = 100f, rond = 25f, opsz = 14f)
        val label = flexFamily(wght = 600, wdth = 104f, rond = 60f, opsz = 13f)
        base.copy(
            displayLarge = base.displayLarge.copy(fontFamily = display),
            displayMedium = base.displayMedium.copy(fontFamily = display),
            displaySmall = base.displaySmall.copy(fontFamily = display),
            headlineLarge = base.headlineLarge.copy(fontFamily = headline),
            headlineMedium = base.headlineMedium.copy(fontFamily = headline),
            headlineSmall = base.headlineSmall.copy(fontFamily = headline),
            titleLarge = base.titleLarge.copy(fontFamily = title),
            titleMedium = base.titleMedium.copy(fontFamily = title),
            titleSmall = base.titleSmall.copy(fontFamily = title),
            bodyLarge = base.bodyLarge.copy(fontFamily = body),
            bodyMedium = base.bodyMedium.copy(fontFamily = body),
            bodySmall = base.bodySmall.copy(fontFamily = body),
            labelLarge = base.labelLarge.copy(fontFamily = label),
            labelMedium = base.labelMedium.copy(fontFamily = label),
            labelSmall = base.labelSmall.copy(fontFamily = label),
        )
    }

    fun typography(): Typography = cachedTypography
}

@Composable
internal fun VdexAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = remember(context, darkTheme) { VdexTokens.scheme(context, darkTheme) }
    val typography = remember { VdexTokens.typography() }
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = typography,
        content = content,
    )
}

@Composable
internal fun VdexGroup(
    title: String? = null,
    rows: List<@Composable (Shape) -> Unit>,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp),
            )
        }
        rows.forEachIndexed { index, row ->
            val top = if (index == 0) 24.dp else 4.dp
            val bottom = if (index == rows.lastIndex) 24.dp else 4.dp
            row(RoundedCornerShape(top, top, bottom, bottom))
        }
    }
}

@Composable
internal fun VdexListItem(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    shape: Shape = RoundedCornerShape(4.dp),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .then(
                if (onClick != null && enabled) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 18.dp, vertical = if (summary == null) 16.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) colors.onSurfaceVariant else colors.outline,
                modifier = Modifier.size(21.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) colors.onSurface else colors.outline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke(this)
    }
}

@Composable
internal fun VdexSwitchItem(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    shape: Shape,
    enabled: Boolean = true,
) = VdexListItem(
    title = title,
    summary = summary,
    icon = icon,
    shape = shape,
    enabled = enabled,
    onClick = { onCheckedChange(!checked) },
) {
    val colors = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = if (enabled) onCheckedChange else null,
        enabled = enabled,
        thumbContent = {
            Icon(
                imageVector = if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                contentDescription = null,
                tint = if (checked) colors.onPrimaryContainer else colors.surfaceContainerHighest,
                modifier = Modifier.size(14.dp),
            )
        },
    )
}
