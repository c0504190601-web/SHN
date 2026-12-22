package com.kosherride.filter.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.ui.RoadShield
import com.kosherride.filter.ui.RoadStripe
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.TextMuted

/**
 * המסך הראשון — מופיע לפני הקוד, ורק כשהאפליקציה עדיין לא מנהלת את המכשיר.
 * כשהניהול מופעל (מהמחשב, ברוט או בלי מחשב) המסך ממשיך לבד לשלב הקוד.
 */
@Composable
fun OnboardingScreen(onReady: () -> Unit, onSkipLimited: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().background(RoadBg)) {
        Row(
            Modifier.fillMaxWidth().background(RoadGreen).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoadShield(Modifier.size(40.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text("נסיעה כשרה", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text("הפעלת ניהול המכשיר", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
            }
        }
        RoadStripe()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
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
                    com.kosherride.filter.devadmin.ActivationHelper.cancelCodesNotification(ctx)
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
