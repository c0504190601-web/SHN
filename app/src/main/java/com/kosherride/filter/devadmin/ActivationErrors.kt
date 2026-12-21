package com.kosherride.filter.devadmin

/**
 * תרגום הודעות השגיאה של "dpm set-device-owner" להוראות ברורות בעברית.
 * משותף להפעלה דרך רוט ודרך ADB מקומי (וזהה להודעות בדף ההפעלה מהמחשב).
 */
object ActivationErrors {
    fun explain(output: String): String {
        val o = output.lowercase()
        return when {
            "account" in o ->
                "יש חשבונות בטלפון. הסר את כולם (הגדרות ← חשבונות ← כל חשבון ← הסר) ונסה שוב. אחרי ההפעלה אפשר להחזיר אותם."
            "several users" in o || "multiple users" in o || "users on the device" in o ->
                "יש יותר ממשתמש אחד בטלפון (תיקייה מאובטחת / פרופיל עבודה / Dual App / אורח). הסר אותם ונסה שוב."
            "already set" in o || "already has a device owner" in o || "already provisioned" in o ->
                "הטלפון כבר מנוהל או שכבר עבר הגדרה שאוסרת זאת. אם תוכנה אחרת מנהלת אותו — הסר אותה; אחרת נדרש איפוס להגדרות יצרן."
            "unknown admin" in o || "bad admin" in o ->
                "רכיב הניהול של האפליקציה לא נמצא. התקן מחדש את הגרסה העדכנית ונסה שוב."
            "manage_device_admins" in o || "securityexception" in o ->
                "אין הרשאה להפעלה. בשיאומי/רדמי: בהגדרות המפתח הדלק גם \"ניפוי באגים ב-USB (הגדרות אבטחה)\" ונסה שוב."
            "not found" in o || "inaccessible" in o || "permission denied" in o ->
                "הפקודה לא הורשתה. ודא שאישרת את בקשת הרוט (Magisk/KernelSU) ונסה שוב."
            output.isBlank() -> "לא התקבלה תשובה. ודא שאישרת את בקשת ההרשאה בטלפון ונסה שוב."
            else -> "ההפעלה לא הושלמה: $output"
        }
    }
}
