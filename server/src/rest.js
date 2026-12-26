// חלון מנוחה: בשבת ובלילה השרת לא פונה כלל למסד הנתונים, כדי ש-Neon יירדם ולא ישרוף
// שעות חישוב מהמכסה החודשית. חשוב: הסינון והחסימה במכשירים ממשיכים לפעול מקומית —
// רק הניהול מרחוק, הסנכרון והדיווח לאתר מושהים לאותן שעות, וממשיכים לבד כשהחלון נגמר.
//
// החלונות (בשעון ישראל, כולל מעבר שעון קיץ/חורף דרך Intl):
//   שבת  — משישי 15:00 עד שבת 21:00 (רחב בכוונה, מכסה גם כניסת/צאת שבת בקיץ).
//   לילה — 01:00 עד 05:00 בכל יום, בשעות שבהן הרכבים ממילא חונים.

const TZ = 'Asia/Jerusalem';
const SHABBAT_START_MIN = 15 * 60; // שישי 15:00
const SHABBAT_END_MIN = 21 * 60;   // שבת 21:00
const NIGHT_START_MIN = 1 * 60;    // 01:00
const NIGHT_END_MIN = 5 * 60;      // 05:00

const fmt = new Intl.DateTimeFormat('en-US', {
  timeZone: TZ, weekday: 'short', hour: '2-digit', minute: '2-digit', hour12: false,
});

/** מחזיר 'shabbat' / 'night' / null לפי שעון ישראל. */
export function restingReason(now = new Date()) {
  // עוקף לבדיקות בלבד; לא מוגדר בשרת האמיתי.
  const forced = process.env.REST_FORCE;
  if (forced === 'shabbat' || forced === 'night') return forced;
  if (forced === 'off') return null;

  const p = Object.fromEntries(fmt.formatToParts(now).map((x) => [x.type, x.value]));
  const h = parseInt(p.hour, 10) % 24; // חצות מגיע לפעמים כ-24
  const mins = h * 60 + parseInt(p.minute, 10);
  const wd = p.weekday; // 'Fri' / 'Sat' / ...

  if (wd === 'Fri' && mins >= SHABBAT_START_MIN) return 'shabbat';
  if (wd === 'Sat' && mins < SHABBAT_END_MIN) return 'shabbat';
  if (mins >= NIGHT_START_MIN && mins < NIGHT_END_MIN) return 'night';
  return null;
}

export const isResting = (now) => restingReason(now) !== null;

/** הודעה ידידותית להצגה באתר כשהמערכת במנוחה. */
export function restMessage(reason) {
  return reason === 'shabbat'
    ? 'המערכת במנוחת שבת. הניהול מרחוק יחזור לפעול במוצאי שבת. הסינון במכשירים ממשיך לפעול כרגיל.'
    : 'המערכת במנוחת לילה. הניהול מרחוק יחזור לפעול בבוקר. הסינון במכשירים ממשיך לפעול כרגיל.';
}
