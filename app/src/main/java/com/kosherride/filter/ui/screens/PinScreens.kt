package com.kosherride.filter.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kosherride.filter.security.PinManager
import com.kosherride.filter.ui.RoadButton
import com.kosherride.filter.ui.RoadHeader
import com.kosherride.filter.ui.theme.NeonRed
import com.kosherride.filter.ui.theme.RoadBg
import com.kosherride.filter.ui.theme.TextMuted
import com.kosherride.filter.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * מסכי קוד המנהל. בדיקת הקוד (PBKDF2, 120 אלף סבבים) רצה ברקע —
 * במכשירים חלשים היא לוקחת שנייה ויותר, ובחוט הראשי הייתה מקפיאה את המסך.
 */
@Composable
fun PinSetupScreen(pm: PinManager, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun submit() {
        if (busy) return
        when {
            pin.length < PinManager.MIN_PIN_LEN -> error = "הקוד צריך להיות באורך ${PinManager.MIN_PIN_LEN} ספרות לפחות."
            pin != confirm -> error = "שני הקודים לא זהים. מקלידים שוב."
            else -> {
                busy = true; error = null
                scope.launch {
                    val ok = withContext(Dispatchers.Default) { pm.setPin(pin) }
                    busy = false
                    if (ok) onDone() else error = "שמירת הקוד נכשלה. מנסים שוב."
                }
            }
        }
    }

    PinFrame(
        title = "בחירת קוד מנהל",
        text = "הקוד נדרש בכל כניסה לאפליקציה. בוחרים קוד של ${PinManager.MIN_PIN_LEN} ספרות לפחות, ששומרים במקום בטוח."
    ) {
        PinField(pin, "קוד חדש", ImeAction.Next) { pin = it }
        PinField(confirm, "הקלדה חוזרת של הקוד", ImeAction.Done, onDone = { submit() }) { confirm = it }
        error?.let { Text(it, color = NeonRed, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
        RoadButton(
            onClick = { submit() }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 50.dp)
        ) { Text(if (busy) "שומר…" else "שמירה והמשך", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun PinEntryScreen(pm: PinManager, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun submit() {
        if (busy || pin.isEmpty()) return
        busy = true
        val attempt = pin
        scope.launch {
            val r = withContext(Dispatchers.Default) { pm.verify(attempt) }
            busy = false
            pin = ""
            when (r) {
                is PinManager.Result.Success -> { error = null; onSuccess() }
                is PinManager.Result.Wrong -> {
                    val left = PinManager.MAX_BEFORE_DELAY - r.attempts
                    error = if (left > 0) "קוד שגוי. נותרו $left ניסיונות לפני המתנה." else "קוד שגוי."
                }
                is PinManager.Result.Locked -> error = "יותר מדי ניסיונות. אפשר לנסות שוב בעוד ${(r.remainingMs + 999) / 1000} שניות."
                is PinManager.Result.NotSet -> error = "עדיין לא נבחר קוד מנהל."
            }
        }
    }

    PinFrame(title = "כניסת מנהל", text = "מקלידים את קוד המנהל כדי להיכנס.", showNumber = true) {
        PinField(pin, "קוד מנהל", ImeAction.Done, onDone = { submit() }) { pin = it }
        error?.let { Text(it, color = NeonRed, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
        RoadButton(
            onClick = { submit() }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 50.dp)
        ) { Text(if (busy) "בודק…" else "כניסה", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun PinFrame(title: String, text: String, showNumber: Boolean = false, content: @Composable () -> Unit) {
    val num = com.kosherride.filter.ui.rememberDeviceNumber()
    Column(Modifier.fillMaxSize().background(RoadBg)) {
        // מספר המכשיר גלוי גם בלי קוד, כדי שמי שמחזיק את המכשיר יוכל להקריא אותו למנהל
        RoadHeader { num?.let { com.kosherride.filter.ui.LicensePlate(it) } }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(24.dp))
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth()
                    .background(Color.White, RoundedCornerShape(12.dp))
                    .padding(20.dp)
            ) {
                if (showNumber) {
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth().padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("מספר המכשיר", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (num != null) "בפנייה למנהל מקריאים את המספר הזה."
                                else "המספר יופיע כאן אחרי שהמכשיר יתחבר לאינטרנט.",
                                color = TextMuted, fontSize = 12.sp
                            )
                        }
                        if (num != null) com.kosherride.filter.ui.LicensePlate(num, fontSize = 30.sp)
                    }
                }
                Text(title, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text(text, color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                content()
            }
        }
    }
}

@Composable
private fun PinField(
    value: String, label: String, ime: ImeAction,
    onDone: (() -> Unit)? = null, onChange: (String) -> Unit
) {
    com.kosherride.filter.ui.RoadTextField(
        value = value, onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(16)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ime),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}
