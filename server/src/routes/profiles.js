import { asyncRouter } from '../asyncRouter.js';
import { q } from '../db.js';
import { requireAdmin } from '../auth.js';
import { currentState, clean, extract, merge, diff } from '../profile.js';

export const profilesRouter = asyncRouter();

const COLS = 'id, name, policy, policy_version, applied_version, reported, apps, profile_id';
const isId = (x) => /^\d{1,9}$/.test(String(x));

async function device(adminId, id) {
  if (!isId(id)) return null;
  return (await q(`SELECT ${COLS} FROM devices WHERE id=$1 AND admin_id=$2`, [id, adminId])).rows[0] || null;
}
async function profile(adminId, id) {
  if (!isId(id)) return null;
  return (await q('SELECT * FROM profiles WHERE id=$1 AND admin_id=$2', [id, adminId])).rows[0] || null;
}
// הזמן נלקח בתוך המסד: בדרך דרך JavaScript הוא מתעגל, והמכשיר היה נראה כאילו לא קיבל את הגרסה האחרונה
const MARK = 'UPDATE devices SET profile_id=$1, profile_applied_at=(SELECT updated_at FROM profiles WHERE id=$1) WHERE id=$2';
const cleanName = (x) => String(x || '').trim().slice(0, 60);

/** בונה פרופיל ממכשיר. מכשיר שעוד לא דיווח מצב היה נשמר כפרופיל ריק שמכבה הכול. */
async function dataFrom(adminId, deviceId) {
  const d = await device(adminId, deviceId);
  if (!d) return { status: 404, error: 'מכשיר לא נמצא' };
  if (!d.reported?.state) return { status: 409, error: 'המכשיר עוד לא דיווח את ההגדרות שלו. מנסים אחרי הסנכרון הבא.' };
  return { data: extract(currentState(d), d.apps) };
}

profilesRouter.get('/', requireAdmin, async (req, res) => {
  const r = await q(
    `SELECT p.id, p.name, p.updated_at, count(d.id)::int AS devices,
            (count(d.id) FILTER (WHERE d.profile_applied_at < p.updated_at))::int AS outdated,
            COALESCE(array_agg(d.id ORDER BY d.id) FILTER (WHERE d.id IS NOT NULL), '{}') AS device_ids
     FROM profiles p LEFT JOIN devices d ON d.profile_id=p.id
     WHERE p.admin_id=$1 GROUP BY p.id ORDER BY p.name, p.id`, [req.admin.id]);
  res.json({ profiles: r.rows });
});

/** כל האפליקציות שיש במכשירים של המנהל, לבחירה בבניית פרופיל. */
profilesRouter.get('/catalog', requireAdmin, async (req, res) => {
  const r = await q(
    `SELECT DISTINCT ON (a->>'p') a->>'p' AS p, a->>'l' AS l, a->'s' AS s, a->'x' AS x, a->>'i' AS i
     FROM devices d, jsonb_array_elements(CASE WHEN jsonb_typeof(d.apps)='array' THEN d.apps ELSE '[]'::jsonb END) a
     WHERE d.admin_id=$1 AND a->>'p' IS NOT NULL AND a->>'p' <> 'com.kosherride.filter'
     ORDER BY a->>'p', (a->>'i' IS NOT NULL) DESC, d.last_seen DESC NULLS LAST`, [req.admin.id]);
  res.json({ apps: r.rows });
});

/** פרופיל אחד עם התוכן שלו, לעריכה. */
profilesRouter.get('/:id', requireAdmin, async (req, res) => {
  const p = await profile(req.admin.id, req.params.id);
  if (!p) return res.status(404).json({ error: 'הפרופיל לא נמצא' });
  res.json({ profile: { id: p.id, name: p.name, data: p.data } });
});

const isData = (x) => x && typeof x === 'object' && !Array.isArray(x);

/** פרופיל חדש: נבנה באתר (data) או נשמר ממכשיר (deviceId). */
profilesRouter.post('/', requireAdmin, async (req, res) => {
  const name = cleanName(req.body?.name);
  if (!name) return res.status(400).json({ error: 'נותנים שם לפרופיל' });
  const dup = await q('SELECT 1 FROM profiles WHERE admin_id=$1 AND lower(name)=lower($2)', [req.admin.id, name]);
  if (dup.rowCount) return res.status(409).json({ error: 'כבר יש פרופיל בשם הזה' });
  const built = isData(req.body?.data);
  const x = built ? { data: clean(req.body.data) } : await dataFrom(req.admin.id, req.body?.deviceId);
  if (x.error) return res.status(x.status).json({ error: x.error });
  const r = await q('INSERT INTO profiles (admin_id, name, data) VALUES ($1,$2,$3) RETURNING id', [req.admin.id, name, x.data]);
  // המכשיר שממנו נשמר כבר נמצא במצב של הפרופיל
  if (!built) await q(MARK, [r.rows[0].id, req.body.deviceId]);
  res.json({ id: r.rows[0].id });
});

/** עריכה באתר (שם ותוכן), או עדכון התוכן לפי מכשיר. מכשירים שכבר קיבלו את הפרופיל לא משתנים עד שמחילים שוב. */
profilesRouter.put('/:id', requireAdmin, async (req, res) => {
  const p = await profile(req.admin.id, req.params.id);
  if (!p) return res.status(404).json({ error: 'הפרופיל לא נמצא' });
  if (req.body?.deviceId !== undefined) {
    const x = await dataFrom(req.admin.id, req.body.deviceId);
    if (x.error) return res.status(x.status).json({ error: x.error });
    await q('UPDATE profiles SET data=$2, updated_at=now() WHERE id=$1', [p.id, x.data]);
    await q(MARK, [p.id, req.body.deviceId]);
  } else {
    const name = cleanName(req.body?.name);
    if (!name) return res.status(400).json({ error: 'נותנים שם לפרופיל' });
    const dup = await q('SELECT 1 FROM profiles WHERE admin_id=$1 AND lower(name)=lower($2) AND id<>$3', [req.admin.id, name, p.id]);
    if (dup.rowCount) return res.status(409).json({ error: 'כבר יש פרופיל בשם הזה' });
    // הזמן מתעדכן רק אם ההגדרות השתנו: שינוי שם לא אומר שמכשירים צריכים לקבל משהו
    if (isData(req.body?.data)) await q(
      'UPDATE profiles SET name=$2, data=$3, updated_at=CASE WHEN data=$3::jsonb THEN updated_at ELSE now() END WHERE id=$1',
      [p.id, name, clean(req.body.data)]);
    else await q('UPDATE profiles SET name=$2 WHERE id=$1', [p.id, name]);
  }
  res.json({ ok: true });
});

/** מחיקת פרופיל לא משנה שום מכשיר. */
profilesRouter.delete('/:id', requireAdmin, async (req, res) => {
  const p = await profile(req.admin.id, req.params.id);
  if (!p) return res.status(404).json({ error: 'הפרופיל לא נמצא' });
  await q('DELETE FROM profiles WHERE id=$1', [p.id]);
  res.json({ ok: true });
});

const ids = (x) => (Array.isArray(x) ? [...new Set(x.map(String))].filter(isId).slice(0, 1000) : []);

/** מה ישתנה בכל מכשיר, בלי לשנות כלום. */
profilesRouter.post('/:id/preview', requireAdmin, async (req, res) => {
  const p = await profile(req.admin.id, req.params.id);
  if (!p) return res.status(404).json({ error: 'הפרופיל לא נמצא' });
  const out = [];
  for (const id of ids(req.body?.deviceIds)) {
    const d = await device(req.admin.id, id);
    if (!d) continue;
    const st = currentState(d);
    out.push({ id: d.id, name: d.name, changes: diff(st, merge(st, p.data, d.apps), p.data, d.apps) });
  }
  res.json({ updatedAt: p.updated_at, devices: out });
});

/** החלה על המכשירים שנבחרו. */
profilesRouter.post('/:id/apply', requireAdmin, async (req, res) => {
  const p = await profile(req.admin.id, req.params.id);
  if (!p) return res.status(404).json({ error: 'הפרופיל לא נמצא' });
  const done = [], failed = [];
  for (const id of ids(req.body?.deviceIds)) {
    let ok = false;
    // אם המכשיר שמר שינוי בדיוק עכשיו, קוראים שוב את המצב החדש ולא דורסים אותו
    for (let i = 0; i < 3 && !ok; i++) {
      const d = await device(req.admin.id, id);
      if (!d) break;
      const st = currentState(d);
      const r = await q(
        `UPDATE devices SET policy=$2, policy_version=policy_version+1, profile_id=$3, profile_applied_at=now(),
           profile_undo=$4 WHERE id=$1 AND policy_version=$5 RETURNING policy_version`,
        [d.id, merge(st, p.data, d.apps), p.id, { state: st, profileId: d.profile_id, at: new Date().toISOString(), name: p.name }, d.policy_version]);
      if (r.rowCount) {
        ok = true;
        await q('INSERT INTO change_log (device_id, actor, summary, version) VALUES ($1,$2,$3,$4)',
          [d.id, `web:${req.admin.username}`, `הוחל פרופיל: ${p.name}`, r.rows[0].policy_version]);
      }
    }
    (ok ? done : failed).push(Number(id));
  }
  res.json({ done, failed });
});

/** חזרה למצב שלפני החלת הפרופיל האחרונה. */
profilesRouter.post('/undo/:deviceId', requireAdmin, async (req, res) => {
  const d = await device(req.admin.id, req.params.deviceId);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const u = (await q('SELECT profile_undo FROM devices WHERE id=$1', [d.id])).rows[0].profile_undo;
  if (!u?.state) return res.status(409).json({ error: 'אין מצב קודם לחזור אליו' });
  const now = currentState(d), back = { ...u.state, apps: { ...(u.state.apps || {}) } };
  // כללים שהפרופיל שם על אפליקציות שלא מותקנות: משחררים אותם במפורש, אחרת היו נשארים ומופעלים בהתקנה
  for (const src of [now.apps, d.policy?.apps]) for (const p of Object.keys(src || {}))
    if (!back.apps[p]) back.apps[p] = { hidden: false, suspended: false, noUninstall: false, browser: false };
  // אפליקציה שחיכתה לאישור והפרופיל אישר אותה: חוזרת לחסומה (המכשיר מתעלם מ"ממתינה" שמגיעה מהאתר)
  for (const [p, a] of Object.entries(back.apps))
    if (a.pending && !a.net && now.apps?.[p] && !now.apps[p].pending) back.apps[p] = { ...a, pending: false };
  const r = await q(
    `UPDATE devices SET policy=$2, policy_version=policy_version+1, profile_undo=NULL, profile_applied_at=NULL,
       profile_id=(SELECT id FROM profiles WHERE id=$3) WHERE id=$1 AND policy_version=$4 RETURNING policy_version`,
    [d.id, back, u.profileId ?? null, d.policy_version]);
  if (!r.rowCount) return res.status(409).json({ error: 'המכשיר שמר שינוי בדיוק עכשיו. מנסים שוב.' });
  await q('INSERT INTO change_log (device_id, actor, summary, version) VALUES ($1,$2,$3,$4)',
    [d.id, `web:${req.admin.username}`, 'חזרה למצב שלפני הפרופיל', r.rows[0].policy_version]);
  res.json({ ok: true });
});
