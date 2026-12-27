package me.rerere.rikkahub.ui.theme.presets

import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import me.rerere.rikkahub.ui.theme.PresetTheme

private val Gold = Color(0xFFEAC778)
private val DeepGold = Color(0xFF74561B)

val KaitHubThemePreset by lazy {
    PresetTheme(
        id = "kaithub",
        name = { Text("KaitHUB Gold") },
        standardLight = AutumnThemePreset.standardLight.copy(
            primary = DeepGold,
            primaryContainer = Color(0xFFF9E8BE),
            onPrimaryContainer = Color(0xFF48340C),
        ),
        standardDark = BlackThemePreset.standardDark.copy(
            primary = Gold,
            onPrimary = Color(0xFF302205),
            primaryContainer = Color(0xFF4B3712),
            onPrimaryContainer = Color(0xFFFFE6A7),
            secondary = Color(0xFFD8BC83),
            secondaryContainer = Color(0xFF3B3222),
            onSecondaryContainer = Color(0xFFF9E8BE),
            tertiary = Gold,
            tertiaryContainer = Color(0xFF423415),
            onTertiaryContainer = Color(0xFFFFE6A7),
            background = Color(0xFF101010),
            surface = Color(0xFF101010),
            surfaceContainerLowest = Color(0xFF131314),
            surfaceContainerLow = Color(0xFF1B1B1D),
            surfaceContainer = Color(0xFF222224),
            surfaceContainerHigh = Color(0xFF303032),
            surfaceContainerHighest = Color(0xFF373739),
            outlineVariant = Color(0xFF39393D),
        ),
    )
}
