/**
 * מיזוג של שלוש גרסאות: base = מה שהדף הציג כשנטען, mine = המצב העדכני, theirs = מה שהדף שולח.
 * רק מה שהמנהל באמת שינה בדף (theirs שונה מ-base) נכנס; כל השאר נשאר כמו במצב העדכני.
 * כך שינוי שנעשה בינתיים במכשיר או בחלון אחר לא נדרס. זהה ל-PolicyMerge באפליקציה.
 */
const isObj = (x) => x !== null && typeof x === 'object' && !Array.isArray(x);
export function same(a, b) {
  if (a === b) return true;
  if (Array.isArray(a) && Array.isArray(b)) return a.length === b.length && a.every((x, i) => same(x, b[i]));
  if (isObj(a) && isObj(b)) {
    const k = Object.keys(a);
    return k.length === Object.keys(b).length && k.every((x) => Object.hasOwn(b, x) && same(a[x], b[x]));
  }
  return false;
}
/** רשימה של ערכים פשוטים: מוסיפים מה שנוסף, מורידים מה שהוסר. */
function mergeList(base, mine, theirs) {
  const removed = new Set(base.filter((x) => !theirs.includes(x)));
  const added = theirs.filter((x) => !base.includes(x));
  return [...new Set([...mine.filter((x) => !removed.has(x)), ...added])];
}
const plainList = (x) => Array.isArray(x) && x.every((v) => typeof v !== 'object');

export function merge3(base, mine, theirs) {
  const out = {};
  for (const k of new Set([...Object.keys(mine), ...Object.keys(theirs)])) {
    if (k === '__proto__') continue;
    const inB = Object.hasOwn(base, k), inM = Object.hasOwn(mine, k), inT = Object.hasOwn(theirs, k);
    if (!inT) { if (!inB) out[k] = mine[k]; continue; }          // המנהל מחק את השדה, או שהדף לא הכיר אותו
    if (!inM) { if (!inB || !same(base[k], theirs[k])) out[k] = theirs[k]; continue; }
    if (inB && same(base[k], theirs[k])) { out[k] = mine[k]; continue; }
    if (isObj(theirs[k]) && isObj(mine[k])) out[k] = merge3(isObj(base[k]) ? base[k] : {}, mine[k], theirs[k]);
    else if (inB && plainList(base[k]) && plainList(mine[k]) && plainList(theirs[k])) out[k] = mergeList(base[k], mine[k], theirs[k]);
    else out[k] = theirs[k];
  }
  return out;
}
