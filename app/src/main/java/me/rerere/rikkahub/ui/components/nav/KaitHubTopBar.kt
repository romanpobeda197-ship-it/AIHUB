package me.rerere.rikkahub.ui.components.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import me.rerere.rikkahub.ui.theme.CustomColors

@Composable
internal fun KaitHubTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    navigationIcon: @Composable () -> Unit = { BackButton() },
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = CustomColors.topBarColors,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    TopAppBar(
        title = {
            Column {
                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                if (subtitle != null) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                        ProvideTextStyle(MaterialTheme.typography.labelMedium, subtitle)
                    }
                }
            }
        },
        modifier = modifier.drawWithCache {
            val edge = Brush.horizontalGradient(listOf(
                Color.White.copy(alpha = 0.32f),
                accent.copy(alpha = 0.25f),
                accent.copy(alpha = 0f),
            ))
            val lineHeight = 1.dp.toPx()
            onDrawWithContent {
                drawContent()
                drawRect(edge, topLeft = Offset(0f, size.height - lineHeight), size = Size(size.width, lineHeight))
            }
        },
        navigationIcon = {
            Box(Modifier.padding(end = 4.dp)) { navigationIcon() }
        },
        actions = actions,
        colors = colors,
        scrollBehavior = scrollBehavior,
    )
}
