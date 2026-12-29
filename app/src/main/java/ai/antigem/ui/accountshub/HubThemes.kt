package ai.antigem.ui.accountshub

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Hub color themes. Palettes follow UI UX Pro Max guidance consulted for this
 * screen (dark "vault" blue + secure green for account tools; dark slate +
 * green accent for dashboards) and Material 3 semantic tokens: composables
 * should read MaterialTheme.colorScheme, never hard-coded colors.
 *
 * DEFAULT = CURRENT APP COLORS, UNCHANGED: [HubThemeStore.load] returns null
 * until the user explicitly picks a theme, and null means "keep whatever
 * colors the app already uses". Do not wrap the hub in a theme color scheme
 * while the choice is null. Only wrap with theme.toColorScheme() after an
 * explicit pick (pending design/screenshot approval before any color change
 * ships). Show [HubThemePicker] in hub settings.
 */
data class HubTheme(
    val id: String,
    val nameEn: String,
    val nameBn: String,
    val dark: Boolean,
    val primary: Color,
    val onPrimary: Color,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val onSurface: Color,
    val accent: Color,
    val outline: Color
) {
    fun toColorScheme(): ColorScheme =
        if (dark) darkColorScheme(
            primary = primary, onPrimary = onPrimary,
            secondary = accent, onSecondary = background,
            background = background, onBackground = onSurface,
            surface = surface, onSurface = onSurface,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurface,
            outline = outline
        ) else lightColorScheme(
            primary = primary, onPrimary = onPrimary,
            secondary = accent, onSecondary = Color.White,
            background = background, onBackground = onSurface,
            surface = surface, onSurface = onSurface,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurface,
            outline = outline
        )
}

val HUB_THEMES = listOf(
    // User decision 29 Dec 2026: existing UI/UX unchanged by default;
    // ONLY Variant B Warm Ivory + Teal added as an extra option.
    // Colors from idm-ui-concept/CONCEPT-NOTE.md (approved concept).
    HubTheme(
        id = "warm-ivory-teal", nameEn = "Warm Ivory + Teal", nameBn = "উষ্ণ আইভরি + টিল",
        dark = false,
        primary = Color(0xFF0E5A4C), onPrimary = Color.White,
        background = Color(0xFFFAF6EE), surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFF3ECDC), onSurface = Color(0xFF1C2420),
        accent = Color(0xFFE8A020), outline = Color(0xFFEDE4D0)
    )
)

object HubThemeStore {
    private const val PREFS = "accounts_hub"
    private const val KEY = "hub_theme"

    /** Null = no theme picked = keep current app colors exactly as they are. */
    fun load(context: Context): HubTheme? {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return null
        return HUB_THEMES.firstOrNull { it.id == id }
    }

    /** Pass null to go back to the current/default app colors. */
    fun save(context: Context, theme: HubTheme?) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (theme == null) editor.remove(KEY) else editor.putString(KEY, theme.id)
        editor.apply()
    }
}

/** Current hub theme as Compose state; pair with [HubThemePicker]. */
@Composable
fun rememberHubTheme(): Pair<HubTheme?, (HubTheme?) -> Unit> {
    val context = LocalContext.current
    var theme by remember { mutableStateOf<HubTheme?>(HubThemeStore.load(context)) }
    return theme to { picked: HubTheme? ->
        theme = picked
        HubThemeStore.save(context, picked)
    }
}

/**
 * Theme picker: one card per theme with background/primary/accent swatches,
 * selected card outlined in the accent color. 48dp+ touch targets, 8dp gaps.
 */
@Composable
fun HubThemePicker(
    selected: HubTheme?,
    modifier: Modifier = Modifier,
    bengali: Boolean = false,
    onPick: (HubTheme?) -> Unit
) {
    Column(modifier.fillMaxWidth()) {
        Text(
            if (bengali) "হাবের রঙ" else "Hub theme",
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        // Default: current app colors, unchanged until a theme is picked.
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .heightIn(min = 56.dp)
                .clickable { onPick(null) }
                .border(
                    BorderStroke(
                        if (selected == null) 2.dp else 1.dp,
                        if (selected == null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline
                    ),
                    MaterialTheme.shapes.medium
                )
        ) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (bengali) "বর্তমান রঙ (ডিফল্ট)" else "Current colors (default)",
                    Modifier.weight(1f),
                    fontWeight = if (selected == null) FontWeight.Bold
                    else FontWeight.Normal
                )
                if (selected == null) Text(if (bengali) "চালু" else "Active")
            }
        }
        HUB_THEMES.forEach { theme ->
            val isSelected = theme.id == selected?.id
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .heightIn(min = 56.dp)
                    .clickable { onPick(theme) }
                    .border(
                        BorderStroke(
                            if (isSelected) 2.dp else 1.dp,
                            if (isSelected) theme.accent
                            else MaterialTheme.colorScheme.outline
                        ),
                        MaterialTheme.shapes.medium
                    )
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(theme.background, theme.primary, theme.accent)
                        .forEach { swatch ->
                            Box(
                                Modifier.size(24.dp).clip(CircleShape)
                                    .background(swatch)
                                    .border(1.dp, theme.outline, CircleShape)
                            )
                            Spacer(Modifier.size(8.dp))
                        }
                    Text(
                        if (bengali) theme.nameBn else theme.nameEn,
                        Modifier.weight(1f),
                        fontWeight = if (isSelected) FontWeight.Bold
                        else FontWeight.Normal
                    )
                    if (isSelected) Text(if (bengali) "চালু" else "Active")
                }
            }
        }
    }
}
