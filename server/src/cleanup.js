import { q } from './db.js';
import { isResting } from './rest.js';

/** מכשיר שמדווח בלי ניהול (Device Owner) במשך יממה שלמה נמחק מהאתר. */
const GRACE = '24 hours';

/**
 * בדיקה יומית: מוחקת מהאתר מכשירים שאין להם הרשאות ניהול (MDM).
 * יממת חסד מונעת מחיקה בגלל דיווח רגעי. מכשיר שנמחק בטעות ועדיין מנוהל
 * יירשם לבד מחדש (עם מספר חדש) בפעם הבאה שהוא מתחבר.
 */
export async function removeUnmanagedDevices() {
  // מכשיר בלי ניהול שהתנתק לפני שהאתר התחיל לרשום מתי הניהול אבד: בלי שעת התחלה הספירה לא הייתה יורדת והוא לא היה נמחק לעולם
  await q('UPDATE devices SET owner_lost_at=now() WHERE device_owner = false AND owner_lost_at IS NULL');
  const r = await q(
    // המחיקה והתיעוד בפקודה אחת: או ששניהם קורים או שאף אחד
    `WITH gone AS (
       DELETE FROM devices WHERE device_owner = false AND owner_lost_at IS NOT NULL
         AND owner_lost_at < now() - interval '${GRACE}'
       RETURNING id, name, model)
     INSERT INTO device_removals (device_id, name, model, reason)
       SELECT id, name, model, 'אין הרשאות ניהול (MDM) כבר יותר מיממה' FROM gone
     RETURNING device_id AS id, name, model`);
  // רישומים שלא אושרו ולא התחברו שבוע (למשל רישום מזויף)
  await q(`DELETE FROM devices WHERE NOT approved AND last_seen < now() - interval '7 days'`);
  if (r.rowCount) console.log(`נמחקו ${r.rowCount} מכשירים בלי ניהול: ${r.rows.map(d => d.id).join(', ')}`);
  return r.rows;
}

/** מריץ את הבדיקה בעליית השרת ואחר כך כל שעה (המחיקה עצמה רק אחרי יממה בלי ניהול). */
export function scheduleCleanup() {
  // בזמן מנוחה מדלגים, כדי לא להעיר את מסד הנתונים. הבדיקה תרוץ בשעה הבאה.
  const run = () => { if (isResting()) return; removeUnmanagedDevices().catch(e => console.error('בדיקת מכשירים נכשלה:', e.message)); };
  setTimeout(run, 30_000);
  setInterval(run, 60 * 60 * 1000).unref();
}
