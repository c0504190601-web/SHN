package com.kosherride.filter.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// עיצוב "שלט דרכים": ירוק של שילוט בין-עירוני, צהוב של קו הפרדה, שחור ולבן.
val RoadGreen = Color(0xFF00573F)
val RoadGreenDark = Color(0xFF003D2C)
val RoadYellow = Color(0xFFFFC72C)
val RoadInk = Color(0xFF111111)
val RoadBg = Color(0xFFEDEFEA)
val RoadLine = Color(0xFFDDE1DA)

// השמות הישנים נשארים (כל המסכים משתמשים בהם) — עכשיו הם מצביעים על צבעי "שלט דרכים".
// כל צבע טקסט עומד ביחס ניגודיות 4.5:1 לפחות על לבן ועל רקע המסך.
val BgDark = RoadBg
val SurfaceDark = Color(0xFFFFFFFF)
val SurfaceElevated = RoadLine
val NeonCyan = RoadGreen                 // צבע ראשי: כותרות, בחירה, כפתורים
val NeonGreen = Color(0xFF1B6E3A)        // "פועל" / "מותר"
val NeonAmber = Color(0xFF8A5A00)        // אזהרה (טקסט כהה, קריא על לבן)
val NeonRed = Color(0xFFB3261E)          // חסום / שגיאה
val NeonPurple = Color(0xFF5B3C8C)
val TextPrimary = RoadInk
val TextMuted = Color(0xFF4A524C)

private val KosherRideColors = lightColorScheme(
    primary = RoadGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5E8DF),
    onPrimaryContainer = RoadGreenDark,
    secondary = RoadYellow,
    onSecondary = RoadInk,
    background = RoadBg,
    onBackground = RoadInk,
    surface = Color.White,
    onSurface = RoadInk,
    surfaceVariant = RoadLine,
    onSurfaceVariant = TextMuted,
    outline = Color(0xFF8E978F),
    error = NeonRed,
)

@Composable
fun KosherRideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KosherRideColors,
        typography = Typography(),
        content = content
    )
}
