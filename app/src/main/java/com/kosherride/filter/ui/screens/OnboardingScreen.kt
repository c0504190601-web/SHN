package com.kosherride.filter.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.devadmin.ActivationHelper
import com.kosherride.filter.ui.RoadHeader
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.TextMuted

/**
 * המסך הראשון — מופיע לפני הקוד, ורק כשהאפליקציה עדיין לא מנהלת את המכשיר.
 * כשהניהול מופעל (בטלפון עצמו, מהמחשב או ברוט) המסך ממשיך לבד לשלב הקוד.
 */
@Composable
fun OnboardingScreen(onReady: () -> Unit, onSkipLimited: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().background(RoadBg)) {
        RoadHeader(subtitle = "הפעלת ניהול המכשיר")
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // במסך רחב האשף נפרש לשני חלקים (שלבים בצד, שלב פתוח), ולכן הרוחב המרבי גדול
            Column(Modifier.widthIn(max = 1100.dp).fillMaxWidth()) {
                Text(
                    "כדי שהחסימות יעבדו ושאי אפשר יהיה להסיר את האפליקציה, מפעילים פעם אחת את ניהול המכשיר. " +
                        "אחר כך בוחרים קוד מנהל.",
                    color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp
                )
                Spacer(Modifier.height(10.dp))
                ActivationPanel(onActivated = onReady)
                Spacer(Modifier.height(18.dp))
                TextButton(
                    onClick = {
                        ActivationHelper.cancelCodesNotification(ctx)
                        onSkipLimited()
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("המשך בלי ניהול (רוב החסימות לא יפעלו)", color = TextMuted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
