import { Readable } from 'stream';
import { pipeline } from 'stream/promises';
import crypto from 'crypto';
import rateLimit from 'express-rate-limit';
import { asyncRouter } from '../asyncRouter.js';
import { requireAdmin, requireDevice } from '../auth.js';
import { q } from '../db.js';

/**
 * עדכוני האפליקציה. פרסום גרסה לא מגיע למכשירים לבד: המנהל שולח אותה מהאתר.
 * הקובץ נמשך מהפרסום בגיטהאב (apk-latest) ועובר דרך השרת הזה,
 * שכבר מאושר בנטפרי, כך שהמכשיר לא צריך גישה לגיטהאב.
 */
export const appUpdateRouter = asyncRouter();

const RELEASES = process.env.RELEASES_API || 'https://api.github.com/repos/c0504190601-web/SHN/releases/tags';

// כשהמאגר פרטי, הקריאה לגיטהאב עובדת רק עם מפתח קריאה (מוגדר ב-Render). במאגר ציבורי אפשר בלעדיו.
const RELEASE_TOKEN = (process.env.RELEASE_TOKEN || '').trim();
const ghHeaders = (accept) => ({
  'User-Agent': 'kosherride-server', Accept: accept,
  ...(RELEASE_TOKEN ? { Authorization: 'Bearer ' + RELEASE_TOKEN } : {}),
});

// גיבוי בלי ה-API: ל-API יש מכסה לפי כתובת IP, ושרתי Render החינמיים חולקים כתובת עם אחרים
const RELEASES_FEED = 'https://github.com/c0504190601-web/SHN/releases.atom';
const DOWNLOADS = 'https://github.com/c0504190601-web/SHN/releases/download';
const APK_URL = `${DOWNLOADS}/apk-latest/KosherRide.apk`;

let cache = { at: 0, info: null };

async function release(tag) {
  const r = await fetch(`${RELEASES}/${tag}`, { signal: AbortSignal.timeout(15_000), headers: ghHeaders('application/vnd.github+json') });
  if (!r.ok) throw new Error('GitHub ' + r.status);
  const rel = await r.json();
  const asset = (rel.assets || []).find(a => /\.apk$/i.test(a.name));
  const m = String(rel.name || '').match(/(\d+(?:\.\d+)+)/);
  if (!asset || !m) throw new Error('לא נמצא קובץ APK בפרסום');
  return { versionName: m[1], size: asset.size, url: RELEASE_TOKEN ? asset.url : asset.browser_download_url };
}

async function fromFeed() {
  const r = await fetch(RELEASES_FEED, { signal: AbortSignal.timeout(15_000), headers: { 'User-Agent': 'kosherride-server' } });
  if (!r.ok) throw new Error('feed ' + r.status);
  const m = (await r.text()).match(/<title>KosherRide APK (\d+(?:\.\d+)+)<\/title>/);
  if (!m) throw new Error('לא נמצאה גרסה ברשימת הפרסומים');
  return { versionName: m[1], size: null, url: APK_URL };
}

/** הגרסה האחרונה שפורסמה בגיטהאב (שמורה 10 דקות; maxAge קצר יותר כשהמנהל פותח את האתר). */
async function latest(maxAge = 10 * 60 * 1000) {
  if (cache.info && Date.now() - cache.at < maxAge) return cache.info;
  let info;
  try { info = await release('apk-latest'); } catch (e) {
    console.warn('בדיקת עדכון דרך ה-API נכשלה:', e.message);
    try { info = await fromFeed(); } catch (e2) {
      if (cache.info) return cache.info; // עדיף מידע ישן מכלום
      throw e2;
    }
  }
  cache = { at: Date.now(), info };
  return info;
}

/** הגרסה שהמנהל שלח למכשירים מהאתר, או null. רק אותה המכשירים רואים. */
async function sent() {
  const r = await q(`SELECT value, updated_at FROM settings WHERE key='appUpdate'`);
  const v = r.rows[0]?.value?.version;
  return v ? { version: v, at: r.rows[0].updated_at } : null;
}

/** המכשיר שואל אם יש עדכון. מחרוזת ריקה = המנהל לא שלח עדכון, ולא מוצג כלום. */
appUpdateRouter.get('/latest', requireDevice, async (_req, res) => {
  res.json({ versionName: (await sent())?.version || '' });
});

/** פותח את קובץ ה-APK של גרסה מסוימת, או null. המפתח לא עובר הלאה כשגיטהאב מפנה לשרת הקבצים. */
async function openApk(version) {
  const get = (url) => fetch(url, { headers: ghHeaders('application/octet-stream'), redirect: 'follow' });
  let r = null;
  if (RELEASE_TOKEN) {
    const rel = await release('apk-v' + version).catch(() => null);
    if (rel) r = await get(rel.url);
  } else r = await get(`${DOWNLOADS}/apk-v${version}/KosherRide.apk`);
  if (!r || r.status === 404) {
    // גרסאות שפורסמו לפני שהתחלנו לשמור קובץ לכל גרסה: מותר רק אם זו עדיין הגרסה האחרונה
    const l = await latest(0).catch(() => null);
    if (l?.versionName === version) r = await get(l.url);
  }
  return r?.ok && r.body ? r : null;
}

async function pipeApk(r, version, res) {
  res.setHeader('Content-Type', 'application/vnd.android.package-archive');
  const len = r.headers.get('content-length');
  if (len) res.setHeader('Content-Length', len);
  res.setHeader('X-Version-Name', version);
  // pipeline סוגר את שני הצדדים גם כשהמכשיר מתנתק באמצע ההורדה
  await pipeline(Readable.fromWeb(r.body), res).catch(() => res.destroy());
}

/** קובץ ה-APK של הגרסה שנשלחה, גם אם בינתיים פורסמה גרסה חדשה יותר. */
appUpdateRouter.get('/apk', requireDevice, async (_req, res) => {
  const s = await sent();
  if (!s) return res.status(404).json({ error: 'אין עדכון זמין' });
  const r = await openApk(s.version);
  if (!r) return res.status(502).json({ error: 'הורדת העדכון נכשלה' });
  await pipeApk(r, s.version, res);
});

// ---------- הורדה ראשונה: רק עם קישור שהמנהל יצר ----------
export const downloadRouter = asyncRouter();
const LINK_HOURS = 24, LINK_USES = 5;
const codeLimiter = rateLimit({ windowMs: 60 * 1000, max: 20 });

const page = (title, body) => `<!doctype html><html lang="he" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><title>נסיעה כשרה</title>
<link rel="stylesheet" href="/style.css"></head><body><div style="max-width:460px;margin:12vh auto;padding:0 16px">
<div class="card"><h3>${title}</h3>${body}</div></div></body></html>`;

const findLink = async (code) => (/^\d{8}$/.test(code)
  ? (await q('SELECT version FROM download_links WHERE code=$1 AND expires_at > now() AND uses < $2', [code, LINK_USES])).rows[0]
  : null);
const badLink = (res) => res.status(404).send(page('הקישור לא פעיל', '<p>הקישור פג או שגוי. מבקשים קישור חדש מהמנהל.</p>'));

downloadRouter.get('/:code', codeLimiter, async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  const l = await findLink(req.params.code);
  if (!l) return badLink(res);
  // הקוד עובר בעוגייה ולא בכתובת הקובץ: כתובת קבועה לכל גרסה, שנטפרי יכולים לבדוק ולאשר פעם אחת
  res.cookie('dl', req.params.code, { httpOnly: true, sameSite: 'lax', secure: req.secure, path: '/download', maxAge: LINK_HOURS * 3600 * 1000 });
  res.send(page('הורדת נסיעה כשרה', `<p>גרסה ${l.version}. אחרי ההורדה פותחים את הקובץ ומאשרים התקנה.</p>
    <a href="/download/KosherRide-${l.version}.apk" style="display:block;text-align:center;background:#00573F;color:#fff;border-radius:8px;padding:12px;font-weight:700;text-decoration:none">הורדה</a>`));
});

/** הקובץ עצמו. נפתח רק למי שנכנס קודם לקישור שהמנהל יצר, ורק לגרסה של הקישור. */
export const downloadFileRouter = asyncRouter();
downloadFileRouter.get('/:file', codeLimiter, async (req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  const code = (String(req.headers.cookie || '').match(/(?:^|;\s*)dl=(\d{8})(?:;|$)/) || [])[1] || '';
  const l = await findLink(code);
  if (!l || req.params.file !== `KosherRide-${l.version}.apk`) return badLink(res);
  if (req.method === 'HEAD') return res.type('application/vnd.android.package-archive').end();
  const r = await openApk(l.version);
  if (!r) return res.status(502).send(page('ההורדה נכשלה', '<p>מנסים שוב בעוד דקה.</p>'));
  // הספירה והבדיקה בפקודה אחת, כדי ששתי הורדות יחד לא יעברו את המכסה
  const u = await q('UPDATE download_links SET uses=uses+1 WHERE code=$1 AND expires_at > now() AND uses < $2', [code, LINK_USES]);
  if (!u.rowCount) { await r.body.cancel().catch(() => {}); return badLink(res); }
  res.setHeader('Content-Disposition', `attachment; filename="${req.params.file}"`);
  await pipeApk(r, l.version, res);
});

// ---------- האתר ----------
export const appUpdateAdminRouter = asyncRouter();

/** מה פורסם, מה נשלח למכשירים. */
appUpdateAdminRouter.get('/', requireAdmin, async (_req, res) => {
  const l = await latest(60 * 1000).catch(() => null);
  res.json({ latest: l?.versionName || null, sent: await sent() });
});

/** שליחת העדכון לכל המכשירים. רק הגרסה שהמנהל ראה על המסך, ורק אם היא עדיין האחרונה. */
appUpdateAdminRouter.post('/', requireAdmin, async (req, res) => {
  const v = String(req.body?.version || '');
  const l = await latest(60 * 1000).catch(() => null);
  if (!l) return res.status(503).json({ error: 'אי אפשר לבדוק עכשיו איזו גרסה פורסמה. מנסים שוב בעוד דקה.' });
  if (v !== l.versionName) return res.status(409).json({ error: `בינתיים פורסמה גרסה ${l.versionName}. בודקים ושולחים שוב.` });
  await q(`INSERT INTO settings (key, value, updated_at) VALUES ('appUpdate', $1, now())
           ON CONFLICT (key) DO UPDATE SET value=EXCLUDED.value, updated_at=now()`, [{ version: v }]);
  res.json({ ok: true, sent: await sent() });
});

/** ביטול: הפס נעלם ממכשירים שעוד לא עדכנו. */
appUpdateAdminRouter.delete('/', requireAdmin, async (_req, res) => {
  await q(`DELETE FROM settings WHERE key='appUpdate'`);
  res.json({ ok: true });
});

/** קישור הורדה זמני לגרסה האחרונה, לשליחה למי שהמנהל אישר. */
appUpdateAdminRouter.post('/link', requireAdmin, async (_req, res) => {
  const l = await latest(60 * 1000).catch(() => null);
  if (!l) return res.status(503).json({ error: 'אי אפשר לבדוק עכשיו איזו גרסה פורסמה. מנסים שוב בעוד דקה.' });
  await q('DELETE FROM download_links WHERE expires_at < now()');
  const code = String(crypto.randomInt(10_000_000, 100_000_000));
  await q(`INSERT INTO download_links (code, version, expires_at) VALUES ($1, $2, now() + interval '${LINK_HOURS} hours')`, [code, l.versionName]);
  res.json({ path: '/d/' + code, version: l.versionName, hours: LINK_HOURS, uses: LINK_USES });
});

/** ביטול כל הקישורים שעוד פעילים. */
appUpdateAdminRouter.delete('/link', requireAdmin, async (_req, res) => {
  await q('DELETE FROM download_links');
  res.json({ ok: true });
});
