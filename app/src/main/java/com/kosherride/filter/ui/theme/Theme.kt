package com.kosherride.filter.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.kosherride.filter.R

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

/**
 * הגופן Rubik — אותו גופן של אתר הניהול, כדי שהאפליקציה והאתר ייראו אותו דבר.
 * רישיון: SIL Open Font License (assets/licenses/Rubik-OFL.txt).
 */
val Rubik = FontFamily(
    Font(R.font.rubik_regular, FontWeight.Normal),
    Font(R.font.rubik_medium, FontWeight.Medium),
    Font(R.font.rubik_bold, FontWeight.Bold),
    Font(R.font.rubik_extrabold, FontWeight.ExtraBold),
)

private val RoadTypography: Typography = Typography().run {
    Typography(
        displayLarge = displayLarge.copy(fontFamily = Rubik),
        displayMedium = displayMedium.copy(fontFamily = Rubik),
        displaySmall = displaySmall.copy(fontFamily = Rubik),
        headlineLarge = headlineLarge.copy(fontFamily = Rubik),
        headlineMedium = headlineMedium.copy(fontFamily = Rubik),
        headlineSmall = headlineSmall.copy(fontFamily = Rubik),
        titleLarge = titleLarge.copy(fontFamily = Rubik),
        titleMedium = titleMedium.copy(fontFamily = Rubik),
        titleSmall = titleSmall.copy(fontFamily = Rubik),
        bodyLarge = bodyLarge.copy(fontFamily = Rubik),
        bodyMedium = bodyMedium.copy(fontFamily = Rubik),
        bodySmall = bodySmall.copy(fontFamily = Rubik),
        labelLarge = labelLarge.copy(fontFamily = Rubik),
        labelMedium = labelMedium.copy(fontFamily = Rubik),
        labelSmall = labelSmall.copy(fontFamily = Rubik),
    )
}

@Composable
fun KosherRideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KosherRideColors,
        typography = RoadTypography,
        content = content
    )
}
