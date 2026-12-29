import { asyncRouter } from '../asyncRouter.js';
import crypto from 'crypto';
import rateLimit from 'express-rate-limit';
import { q } from '../db.js';
import { requireDevice } from '../auth.js';
import { clientIp } from '../clientIp.js';

export const deviceRouter = asyncRouter();

const enrollLimiter = rateLimit({ windowMs: 60 * 60 * 1000, max: 30, keyGenerator: clientIp, message: { error: 'יותר מדי רישומים. מנסים שוב מאוחר יותר.' } });

/** טקסט קצר מהמכשיר, או null. */
const short = (x) => (typeof x === 'string' && x.replaceAll('\0', '').trim() ? x.replaceAll('\0', '').trim().slice(0, 120) : null);
function rnd(n) { return crypto.randomBytes(n).toString('hex'); }

/**
 * רישום מכשיר חדש — מקבל מספר מכשיר רץ (100, 101, ...) ואסימון.
 * המכשיר משויך אוטומטית למנהל, כך שאין צורך בקוד קישור: מוצאים אותו באתר לפי המספר.
 */
deviceRouter.post('/enroll', enrollLimiter, async (req, res) => {
  const token = rnd(24);
  // deviceOwner אמיתי בלבד: המחרוזת "false" לא תיחשב true (כמו שקרה עם !!deviceOwner)
  const deviceOwner = req.body?.deviceOwner === true;
  const installId = short(req.body?.installId);
  const model = short(req.body?.model), android = short(req.body?.android);

  // רישום חוזר של אותה התקנה (למשל כשתשובה קודמת אבדה) מעדכן את המכשיר הקיים במקום ליצור מספר חדש.
  // בפקודה אחת, כדי ששני רישומים באותו רגע לא ייצרו שניים.
  const r = await q(
    `INSERT INTO devices (token, admin_id, model, android, device_owner, install_id, approved, last_seen, owner_lost_at)
     VALUES ($1, (SELECT id FROM admins ORDER BY id LIMIT 1), $2, $3, $4, $5, false, now(), CASE WHEN $4 THEN NULL ELSE now() END)
     ON CONFLICT (install_id) DO UPDATE SET token=EXCLUDED.token, model=COALESCE(EXCLUDED.model, devices.model),
       android=COALESCE(EXCLUDED.android, devices.android), device_owner=EXCLUDED.device_owner, last_seen=now(), applied_version=0,
       -- המכשיר יחיל את המדיניות מחדש, ולכן שומרים בה את המצב האחרון שדיווח
       policy=CASE WHEN devices.applied_version >= devices.policy_version AND devices.reported ? 'state' THEN devices.reported->'state' ELSE devices.policy END,
       owner_lost_at=CASE WHEN EXCLUDED.device_owner THEN NULL ELSE COALESCE(devices.owner_lost_at, now()) END
     RETURNING id`,
    [token, model, android, deviceOwner, installId]
  );
  const id = r.rows[0].id;
  await q(`INSERT INTO events (device_id, source, level, message) VALUES ($1,'device','INFO','המכשיר נרשם')`, [id]);
  res.json({ deviceId: id, token });
});

/** דיווח מצב מכשיר. */
deviceRouter.post('/status', requireDevice, async (req, res) => {
  const { deviceOwner, firewallOn, reported } = req.body || {};
  const model = short(req.body?.model), android = short(req.body?.android);
  // דיווח שנשלח לפני שהמכשיר משך שינוי חדש מהאתר לא מחליף את התמונה: המיזוג במכשיר מתבסס על הדיווח הקודם
  const at = Number.isInteger(req.body?.appliedVersion) ? req.body.appliedVersion : null;
  const r = await q(
    `UPDATE devices SET model=COALESCE($2,model), android=COALESCE($3,android),
       device_owner=COALESCE($4,device_owner), firewall_on=COALESCE($5,firewall_on), last_seen=now(),
       owner_lost_at=CASE WHEN $4::boolean IS FALSE THEN COALESCE(owner_lost_at, now())
                          WHEN $4::boolean IS TRUE THEN NULL ELSE owner_lost_at END,
       reported=CASE WHEN $7::int IS NULL OR policy_version=$7 THEN COALESCE($6::jsonb,reported) ELSE reported END,
       reported_at=CASE WHEN $6::jsonb IS NULL THEN reported_at ELSE now() END
     WHERE id=$1 RETURNING policy_version`,
    [req.device.id, model, android, typeof deviceOwner === 'boolean' ? deviceOwner : null, typeof firewallOn === 'boolean' ? firewallOn : null,
     reported && typeof reported === 'object' && !Array.isArray(reported) ? JSON.stringify(reported) : null, at]
  );
  res.json({ ok: true, stale: at !== null && r.rows[0]?.policy_version !== at });
});

/** רשימת האפליקציות במכשיר (שמות ואייקונים) — נשלחת כשהרשימה משתנה. */
deviceRouter.post('/apps', requireDevice, async (req, res) => {
  const apps = Array.isArray(req.body?.apps) ? req.body.apps.slice(0, 1500) : [];
  await q('UPDATE devices SET apps=$2, last_seen=now() WHERE id=$1', [req.device.id, JSON.stringify(apps)]);
  res.json({ ok: true, count: apps.length });
});

/** סנכרון: המכשיר מושך מדיניות ומדווח איזו גרסה הוחלה. */
deviceRouter.get('/sync', requireDevice, async (req, res) => {
  const applied = parseInt(req.query.applied, 10);
  if (applied >= 0 && applied <= 2147483647) {
    await q('UPDATE devices SET applied_version=$2 WHERE id=$1', [req.device.id, applied]);
  }
  await q('UPDATE devices SET last_seen=now() WHERE id=$1', [req.device.id]);
  const r = await q('SELECT policy, policy_version FROM devices WHERE id=$1', [req.device.id]);
  res.json({ version: r.rows[0].policy_version, policy: r.rows[0].policy });
});

/**
 * בדיקה קלה שהמכשיר שולח כל 30 שניות: מעדכנת "נראה לאחרונה" ומחזירה את גרסת המדיניות.
 * אם הגרסה חדשה מזו שהמכשיר החיל — הוא מושך את המדיניות המלאה מיד.
 */
deviceRouter.get('/ping', requireDevice, async (req, res) => {
  const r = await q('UPDATE devices SET last_seen=now() WHERE id=$1 RETURNING policy_version', [req.device.id]);
  const m = await q('SELECT count(*)::int AS n FROM messages WHERE device_id=$1 AND from_admin AND NOT read_by_device', [req.device.id]);
  const u = await q(`SELECT value->>'version' AS v FROM settings WHERE key='appUpdate'`);
  res.json({ version: r.rows[0]?.policy_version ?? 0, unread: m.rows[0].n, update: u.rows[0]?.v || '' });
});

/**
 * הודעות: המכשיר מושך את מה שחדש מאז הסמן שלו (since).
 * תשובת מנהל מסומנת "התקבל" רק כשהמכשיר חוזר עם סמן שכולל אותה, כלומר אחרי שבאמת שמר אותה.
 * כך תשובה שהלכה לאיבוד בדרך נשלחת שוב.
 */
deviceRouter.get('/messages', requireDevice, async (req, res) => {
  const since = /^\d{1,18}$/.test(String(req.query.since || '')) ? req.query.since : '0';
  await q('UPDATE messages SET read_by_device=true WHERE device_id=$1 AND from_admin AND NOT read_by_device AND id<=$2', [req.device.id, since]);
  const r = await q(
    `SELECT id, from_admin, body, created_at FROM messages WHERE device_id=$1 AND id>$2 ORDER BY id LIMIT 200`,
    [req.device.id, since]);
  res.json({ messages: r.rows });
});

// עד 10 הודעות בדקה מכל מכשיר, כדי שלא יציפו את המנהל
const msgLimiter = rateLimit({
  windowMs: 60 * 1000, max: 10,
  keyGenerator: (req) => 'dev:' + req.device.id,
  message: { error: 'יותר מדי הודעות. מחכים דקה ושולחים שוב.' },
});

/** המכשיר שולח הודעה למנהל. */
deviceRouter.post('/messages', requireDevice, msgLimiter, async (req, res) => {
  const body = typeof req.body?.body === 'string' ? req.body.body.replaceAll('\0', '').trim().slice(0, 1000) : '';
  if (!body) return res.status(400).json({ error: 'הודעה ריקה' });
  const r = await q(`INSERT INTO messages (device_id, from_admin, body) VALUES ($1, false, $2) RETURNING id, from_admin, body, created_at`,
    [req.device.id, body]);
  res.json({ message: r.rows[0] });
});

/** המכשיר דוחף שינוי מקומי במדיניות. */
deviceRouter.put('/policy', requireDevice, async (req, res) => {
  const policy = req.body?.policy;
  if (!policy || typeof policy !== 'object' || Array.isArray(policy)) return res.status(400).json({ error: 'מדיניות לא תקינה' });
  // יש באתר שינוי שהמכשיר עוד לא החיל: לא דורסים אותו. המכשיר מסנכרן קודם ואז דוחף
  const r = await q(
    `UPDATE devices SET policy=$2, policy_version=policy_version+1,
       applied_version=policy_version+1, last_seen=now()
     WHERE id=$1 AND policy_version=COALESCE($3::int, applied_version) RETURNING policy_version`,
    [req.device.id, policy, Number.isInteger(req.body?.baseVersion) ? req.body.baseVersion : null]
  );
  if (!r.rowCount) return res.status(409).json({ error: 'באתר יש שינויים שעוד לא הוחלו במכשיר. מרעננים ומנסים שוב.' });
  const v = r.rows[0].policy_version;
  await q(`INSERT INTO change_log (device_id, actor, summary, version) VALUES ($1,'device','שינוי מקומי מהמכשיר',$2)`, [req.device.id, v]);
  res.json({ version: v });
});

/** המכשיר שולח אירועי יומן. */
deviceRouter.post('/events', requireDevice, async (req, res) => {
  const events = Array.isArray(req.body?.events) ? req.body.events : [];
  for (const e of events.slice(0, 200)) {
    await q(
      `INSERT INTO events (device_id, source, level, message) VALUES ($1,'device',$2,$3)`,
      [req.device.id, String(e?.level || 'INFO').slice(0, 8), String(e?.message || '').slice(0, 500)]
    );
  }
  res.json({ ok: true, stored: events.length });
});
