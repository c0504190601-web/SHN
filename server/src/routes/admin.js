import { asyncRouter } from '../asyncRouter.js';
import bcrypt from 'bcryptjs';
import rateLimit from 'express-rate-limit';
import { q } from '../db.js';
import { signAdmin, requireAdmin } from '../auth.js';
import { merge3, same } from '../merge.js';
import { clientIp } from '../clientIp.js';

export const adminRouter = asyncRouter();

// נספרים רק ניסיונות שנכשלו
const loginLimiter = rateLimit({
  windowMs: 15 * 60 * 1000, max: 20, keyGenerator: clientIp, skipSuccessfulRequests: true,
  message: { error: 'יותר מדי ניסיונות כניסה. מחכים 15 דקות ומנסים שוב.' },
});
/** טקסט שנשמר במסד: בלי תו NUL, ש-Postgres לא מקבל. */
const clean = (x, max) => (typeof x === 'string' ? x.replaceAll('\0', '').trim().slice(0, max) : '');

/** כניסת מנהל. */
adminRouter.post('/auth/login', loginLimiter, async (req, res) => {
  const { username, password } = req.body || {};
  if (typeof username !== 'string' || typeof password !== 'string' || !username || !password) return res.status(400).json({ error: 'חסרים פרטים' });
  const r = await q('SELECT * FROM admins WHERE username=$1', [username]);
  if (r.rowCount === 0) return res.status(401).json({ error: 'שם משתמש או סיסמה שגויים' });
  const ok = await bcrypt.compare(password, r.rows[0].password);
  if (!ok) return res.status(401).json({ error: 'שם משתמש או סיסמה שגויים' });
  res.json({ token: signAdmin(r.rows[0]), username: r.rows[0].username });
});

/** שינוי שם למכשיר (לנוחות בלבד — הזיהוי הוא לפי המספר). */
adminRouter.put('/devices/:id/name', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const name = clean(req.body?.name, 80) || null;
  await q('UPDATE devices SET name=$2, approved=true WHERE id=$1', [d.id, name]);
  res.json({ ok: true });
});

/** קישור מכשיר לחשבון לפי קוד חד-פעמי (לתאימות לאחור). */
adminRouter.post('/devices/link', requireAdmin, async (req, res) => {
  const { code, name } = req.body || {};
  if (!code) return res.status(400).json({ error: 'חסר קוד קישור' });
  const r = await q('SELECT id FROM devices WHERE link_code=$1', [String(code)]);
  if (r.rowCount === 0) return res.status(404).json({ error: 'קוד קישור לא נמצא' });
  await q('UPDATE devices SET admin_id=$1, name=$2, link_code=NULL WHERE id=$3',
    [req.admin.id, clean(name, 80) || null, r.rows[0].id]);
  res.json({ ok: true, deviceId: r.rows[0].id });
});

/** רשימת מכשירי המנהל. */
adminRouter.get('/devices', requireAdmin, async (req, res) => {
  const r = await q(
    `SELECT id, name, model, android, device_owner, owner_lost_at, firewall_on, policy_version,
            applied_version, last_seen, approved,
            -- silent=true: מכשיר שדיווח בלי info מקבל ריק. בלי זה strict זורק שגיאה וכל הרשימה נופלת
            jsonb_path_query_first(reported, 'strict $.info[*] ? (@[0] == "גרסת האפליקציה")[1]', '{}', true) #>> '{}' AS app_version,
            -- התראות. חומת האש: רק אם היא אמורה לפעול (לפי המכשיר או לפי האתר) ולא פועלת; אם המנהל כיבה אותה זו לא תקלה
            (reported IS NOT NULL AND applied_version >= policy_version AND NOT COALESCE(firewall_on, false)
              AND ('true' IN (policy #>> '{firewall,enabled}', reported #>> '{state,firewall,enabled}'))) AS alert_firewall,
            (last_seen < now() - interval '4 days') AS alert_offline,
            -- לפי אותו מצב שמוצג בדף המכשיר: אפליקציה שכבר אושרה באתר לא נספרת, גם אם המכשיר עוד לא התחבר
            jsonb_array_length(jsonb_path_query_array(
              CASE WHEN applied_version >= policy_version AND reported ? 'state' THEN reported->'state' ELSE policy END,
              '$.apps.* ? (@.pending == true)')) AS pending_apps,
            COALESCE(reported->>'frpStatus' LIKE ANY (ARRAY['לא פעיל%', 'פעיל חלקית%', 'הכיבוי נכשל%']), false) AS alert_frp,
            (now() - last_seen < interval '3 minutes') AS online,
            (SELECT count(*)::int FROM messages m WHERE m.device_id=devices.id AND NOT m.from_admin AND NOT m.read_by_admin) AS unread
     FROM devices WHERE admin_id=$1 ORDER BY id`,
    [req.admin.id]
  );
  res.json({ devices: r.rows });
});

async function ownDevice(adminId, id, cols = 'id') {
  // מזהה לא מספרי היה מפיל את השאילתה ב-500; עכשיו פשוט "לא נמצא"
  if (!/^\d{1,9}$/.test(String(id))) return null;
  const r = await q(`SELECT ${cols} FROM devices WHERE id=$1 AND admin_id=$2`, [id, adminId]);
  return r.rowCount ? r.rows[0] : null;
}

/** פרטי מכשיר ומדיניות. */
adminRouter.get('/devices/:id', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id, '*');
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  delete d.profile_undo; // שארית מהפרופילים שהוסרו (גדולה, ולא בשימוש)
  delete d.token; delete d.link_code; delete d.install_id; // סודות המכשיר לא נשלחים לדפדפן
  res.json({ device: d });
});

/**
 * מחיקת מכשיר מהאתר. לא משנה כלום במכשיר עצמו: ההגדרות נשארות בו,
 * ומכשיר מנוהל שיתחבר שוב יירשם מחדש עם מספר חדש.
 */
adminRouter.delete('/devices/:id', requireAdmin, async (req, res) => {
  if (!(await ownDevice(req.admin.id, req.params.id))) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  // המחיקה והתיעוד בפקודה אחת: או ששניהם קורים או שאף אחד
  const r = await q(
    `WITH gone AS (DELETE FROM devices WHERE id=$1 AND admin_id=$2 RETURNING id, name, model)
     INSERT INTO device_removals (device_id, name, model, reason)
       SELECT id, name, model, 'נמחק על ידי המנהל' FROM gone RETURNING device_id`, [req.params.id, req.admin.id]);
  if (!r.rowCount) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  res.json({ ok: true });
});

/** עדכון מדיניות מהאתר. */
adminRouter.put('/devices/:id/policy', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const policy = req.body?.policy;
  if (!policy || typeof policy !== 'object' || Array.isArray(policy)) return res.status(400).json({ error: 'מדיניות לא תקינה' });
  const summary = clean(req.body?.summary, 200) || 'עדכון מדיניות מהאתר';
  const pageBase = req.body?.base;
  if (pageBase && typeof pageBase === 'object' && !Array.isArray(pageBase)) return mergeSave(req, res, d.id, policy, pageBase, summary);
  // הגנה מדריסה: אם מאז שהדף נטען המכשיר (או לשונית אחרת) שמר שינוי — לא דורסים אותו בשקט.
  const base = req.body?.baseVersion;
  const params = [d.id, policy];
  let sql = 'UPDATE devices SET policy=$2, policy_version=policy_version+1 WHERE id=$1';
  if (Number.isInteger(base)) { sql += ' AND policy_version=$3'; params.push(base); }
  const r = await q(sql + ' RETURNING policy_version', params);
  if (r.rowCount === 0) {
    const cur = await q('SELECT policy_version FROM devices WHERE id=$1', [d.id]);
    return res.status(409).json({ error: 'המדיניות השתנתה בינתיים (מהמכשיר או מחלון אחר)', version: cur.rows[0]?.policy_version });
  }
  const v = r.rows[0].policy_version;
  await q(`INSERT INTO change_log (device_id, actor, summary, version) VALUES ($1,$2,$3,$4)`,
    [d.id, `web:${req.admin.username}`, summary, v]);
  res.json({ version: v });
});

/** שמירה עם מיזוג: רק מה שהשתנה בדף נכנס, מעל המצב העדכני (דיווח המכשיר, או שינויים שעוד ממתינים לו). */
async function mergeSave(req, res, id, policy, pageBase, summary) {
  for (let i = 0; i < 5; i++) {
    const cur = (await q('SELECT policy, policy_version, applied_version, reported->\'state\' AS state FROM devices WHERE id=$1', [id])).rows[0];
    if (!cur) return res.status(404).json({ error: 'מכשיר לא נמצא' });
    const synced = cur.applied_version >= cur.policy_version && cur.state && typeof cur.state === 'object';
    const next = merge3(pageBase, (synced ? cur.state : cur.policy) || {}, policy);
    const r = await q('UPDATE devices SET policy=$2, policy_version=policy_version+1, approved=true WHERE id=$1 AND policy_version=$3 RETURNING policy_version',
      [id, next, cur.policy_version]);
    if (!r.rowCount) continue; // מישהו שמר באותו רגע: קוראים שוב וממזגים מחדש
    const v = r.rows[0].policy_version;
    await q('INSERT INTO change_log (device_id, actor, summary, version) VALUES ($1,$2,$3,$4)', [id, `web:${req.admin.username}`, summary, v]);
    // policy מוחזר רק כשהמיזוג הוסיף שינויים שהדף לא מכיר, כדי שהדף יציג אותם
    return res.json(same(next, policy) ? { version: v } : { version: v, policy: next });
  }
  res.status(409).json({ error: 'המדיניות משתנה עכשיו ממקום אחר. מנסים שוב.' });
}

/** אישור מכשיר חדש. עד האישור הוא מופיע ברשימה נפרדת, וההודעות שלו לא נכנסות לתיבה. */
adminRouter.post('/devices/:id/approve', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  await q('UPDATE devices SET approved=true WHERE id=$1', [d.id]);
  res.json({ ok: true });
});

/** יומן אירועים. */
adminRouter.get('/devices/:id/events', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const r = await q('SELECT level, message, source, created_at FROM events WHERE device_id=$1 ORDER BY id DESC LIMIT 200', [d.id]);
  res.json({ events: r.rows });
});

/** יומן שינויי מדיניות. */
adminRouter.get('/devices/:id/changes', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const r = await q('SELECT actor, summary, version, created_at FROM change_log WHERE device_id=$1 ORDER BY id DESC LIMIT 200', [d.id]);
  res.json({ changes: r.rows });
});

/** השיחה עם מכשיר (200 ההודעות האחרונות). פתיחה מסמנת את הודעות המכשיר כנקראו. */
adminRouter.get('/devices/:id/messages', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const r = await q(
    `SELECT id, from_admin, body, read_by_device, created_at FROM
       (SELECT * FROM messages WHERE device_id=$1 ORDER BY id DESC LIMIT 200) t ORDER BY id`, [d.id]);
  if (req.query.peek !== '1') await q('UPDATE messages SET read_by_admin=true WHERE device_id=$1 AND NOT from_admin AND NOT read_by_admin', [d.id]);
  res.json({ messages: r.rows });
});

/** תשובה מהמנהל למכשיר. */
adminRouter.post('/devices/:id/messages', requireAdmin, async (req, res) => {
  const d = await ownDevice(req.admin.id, req.params.id);
  if (!d) return res.status(404).json({ error: 'מכשיר לא נמצא' });
  const body = clean(req.body?.body, 1000);
  if (!body) return res.status(400).json({ error: 'הודעה ריקה' });
  const r = await q(`INSERT INTO messages (device_id, from_admin, body, read_by_admin) VALUES ($1, true, $2, true)
                     RETURNING id, from_admin, body, read_by_device, created_at`, [d.id, body]);
  res.json({ message: r.rows[0] });
});

/** כל ההודעות מכל המכשירים (400 האחרונות), החדשות קודם, עם מספר ושם המכשיר. */
adminRouter.get('/messages', requireAdmin, async (req, res) => {
  const r = await q(
    `SELECT m.id, m.device_id, d.name AS device_name, m.from_admin, m.body, m.read_by_admin, m.read_by_device, m.created_at
     FROM messages m JOIN devices d ON d.id = m.device_id
     WHERE d.admin_id=$1 AND d.approved ORDER BY m.id DESC LIMIT 400`, [req.admin.id]);
  res.json({ messages: r.rows });
});
