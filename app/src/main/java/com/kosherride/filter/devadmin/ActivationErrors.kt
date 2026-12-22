package com.kosherride.filter.devadmin

/**
 * תרגום הודעות השגיאה של "dpm set-device-owner" למשפט אחד ברור בעברית.
 * משותף להפעלה בטלפון עצמו ולהפעלה ברוט (ותואם להודעות בדף ההפעלה מהמחשב).
 */
object ActivationErrors {
    fun explain(output: String): String {
        val o = output.lowercase()
        return when {
            "account" in o ->
                "יש בטלפון חשבון (גוגל או אחר). מסירים אותו בהגדרות ← חשבונות, ומנסים שוב. אחרי ההפעלה אפשר להחזיר אותו."
            "several users" in o || "multiple users" in o || "users on the device" in o ->
                "יש בטלפון יותר ממשתמש אחד (משתמש אורח, תיקייה מאובטחת, אפליקציות כפולות). מסירים אותם ומנסים שוב."
            "already set" in o || "already has a device owner" in o || "device owner is already" in o ->
                "הטלפון כבר מנוהל על ידי אפליקציה אחרת. צריך להסיר אותה לפני ההפעלה."
            "already provisioned" in o ->
                "הטלפון עבר כבר הגדרה ראשונית שלא מאפשרת הפעלה. נדרש איפוס להגדרות יצרן, ולהפעיל לפני הוספת חשבון."
            "unknown admin" in o || "bad admin" in o ->
                "רכיב הניהול של האפליקציה לא נמצא. מתקינים מחדש את הגרסה העדכנית ומנסים שוב."
            "manage_device_admins" in o || "securityexception" in o ->
                "אין הרשאה להפעלה. בשיאומי ורדמי: באפשרויות המפתחים מדליקים גם \"ניפוי באגים ב-USB (הגדרות אבטחה)\" ומנסים שוב."
            "permission denied" in o || "inaccessible" in o || "not found" in o ->
                "הפקודה נדחתה. אם ההפעלה הייתה ברוט — מאשרים את בקשת הרוט שעל המסך ומנסים שוב."
            output.isBlank() ->
                "לא התקבלה תשובה מהמערכת. מנסים שוב."
            else -> "ההפעלה לא הושלמה. פרטים: $output"
        }
    }
}
