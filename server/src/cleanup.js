import { q } from './db.js';

/** מכשיר שמדווח בלי ניהול (Device Owner) במשך יממה שלמה נמחק מהאתר. */
const GRACE = '24 hours';

/**
 * בדיקה יומית: מוחקת מהאתר מכשירים שאין להם הרשאות ניהול (MDM).
 * יממת חסד מונעת מחיקה בגלל דיווח רגעי. מכשיר שנמחק בטעות ועדיין מנוהל
 * יירשם לבד מחדש (עם מספר חדש) בפעם הבאה שהוא מתחבר.
 */
export async function removeUnmanagedDevices() {
  const r = await q(
    `DELETE FROM devices WHERE device_owner = false AND owner_lost_at IS NOT NULL
       AND owner_lost_at < now() - interval '${GRACE}'
     RETURNING id, name, model`);
  for (const d of r.rows) {
    await q(`INSERT INTO device_removals (device_id, name, model, reason) VALUES ($1,$2,$3,$4)`,
      [d.id, d.name, d.model, 'אין הרשאות ניהול (MDM) כבר יותר מיממה']);
  }
  if (r.rowCount) console.log(`נמחקו ${r.rowCount} מכשירים בלי ניהול: ${r.rows.map(d => d.id).join(', ')}`);
  return r.rows;
}

/** מריץ את הבדיקה בעליית השרת ואחר כך כל שעה (המחיקה עצמה רק אחרי יממה בלי ניהול). */
export function scheduleCleanup() {
  const run = () => removeUnmanagedDevices().catch(e => console.error('בדיקת מכשירים נכשלה:', e.message));
  setTimeout(run, 30_000);
  setInterval(run, 60 * 60 * 1000).unref();
}
