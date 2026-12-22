package com.kosherride.filter.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.ui.RoadButton
import com.kosherride.filter.ui.RoadHeader
import com.kosherride.filter.ui.RoadOutlinedButton
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.RoadGreen
import com.kosherride.filter.ui.theme.RoadLine
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import com.kosherride.filter.update.AppUpdater

/**
 * עדכון האפליקציה. כל זמן העדכון האפליקציה נעולה על המסך ושורת המצב חסומה, כך שאי אפשר לצאת.
 * בסוף: "הפעלה מחדש" מתקינה את העדכון והמכשיר מופעל מחדש, כבר עם הגרסה החדשה.
 * ביטול מותר רק לפני ההתקנה (למשל כשאין אינטרנט), אחרת המכשיר היה נשאר נעול.
 */
@Composable
fun UpdateScreen(onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? android.app.Activity
    val ui by AppUpdater.ui.collectAsState()
    val version = remember { AppUpdater.available(ctx) ?: "" }

    BackHandler { /* אי אפשר לצאת באמצע העדכון */ }

    LaunchedEffect(Unit) {
        // קודם מסמנים שהעדכון פעיל: אחרת השירות ברקע היה רואה מסך נעול בלי עדכון ומשחרר אותו
        AppUpdater.start(ctx)
        activity?.let { AppUpdater.lockScreen(it) }
    }

    Column(Modifier.fillMaxSize().background(RoadBg)) {
        RoadHeader(subtitle = "עדכון האפליקציה")
        Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth()
                    .background(Color.White, RoundedCornerShape(12.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    if (version.isNotBlank()) "עדכון לגרסה $version" else "עדכון האפליקציה",
                    color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "עד שהעדכון נגמר אי אפשר לצאת מהאפליקציה.",
                    color = TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))

                when (val st = ui) {
                    AppUpdater.Ui.Idle, is AppUpdater.Ui.Downloading -> {
                        val percent = (st as? AppUpdater.Ui.Downloading)?.percent ?: 0
                        Text("מוריד את העדכון… $percent%", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(10.dp),
                            color = RoadGreen, trackColor = RoadLine
                        )
                    }
                    AppUpdater.Ui.Ready -> {
                        Text("העדכון מוכן.", color = RoadGreen, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "לחיצה על \"הפעלה מחדש\" מתקינה את העדכון ומפעילה מחדש את המולטימדיה.",
                            color = TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
                        )
                        RoadButton(onClick = { AppUpdater.install(ctx) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                            Text("הפעלה מחדש", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    AppUpdater.Ui.Installing -> {
                        Text("מתקין ומפעיל מחדש…", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("המסך ייכבה לכמה שניות.", color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(10.dp), color = RoadGreen, trackColor = RoadLine)
                    }
                    is AppUpdater.Ui.Failed -> {
                        Text(st.message, color = NeonRed, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RoadButton(onClick = { AppUpdater.start(ctx) }) { Text("ניסיון חוזר", fontWeight = FontWeight.Bold) }
                            RoadOutlinedButton(onClick = {
                                AppUpdater.cancel(activity, ctx)
                                onCancel()
                            }) { Text("ביטול") }
                        }
                    }
                }
            }
        }
    }
}
