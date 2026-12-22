import { Readable } from 'stream';
import { pipeline } from 'stream/promises';
import { asyncRouter } from '../asyncRouter.js';
import { requireAdmin, requireDevice } from '../auth.js';
import { q } from '../db.js';

/**
 * עדכוני האפליקציה. פרסום גרסה לא מגיע למכשירים לבד: המנהל שולח אותה מהאתר.
 * הקובץ נמשך מהפרסום בגיטהאב (apk-latest) ועובר דרך השרת הזה,
 * שכבר מאושר בנטפרי, כך שהמכשיר לא צריך גישה לגיטהאב.
 */
export const appUpdateRouter = asyncRouter();

const RELEASE_API = process.env.RELEASE_API ||
  'https://api.github.com/repos/c0504190601-web/SHN/releases/tags/apk-latest';

// גיבוי בלי ה-API: ל-API יש מכסה לפי כתובת IP, ושרתי Render החינמיים חולקים כתובת עם אחרים
const RELEASES_FEED = 'https://github.com/c0504190601-web/SHN/releases.atom';
const DOWNLOADS = 'https://github.com/c0504190601-web/SHN/releases/download';
const APK_URL = `${DOWNLOADS}/apk-latest/KosherRide.apk`;

let cache = { at: 0, info: null };

async function fromApi() {
  const r = await fetch(RELEASE_API, { signal: AbortSignal.timeout(15_000), headers: { 'User-Agent': 'kosherride-server', Accept: 'application/vnd.github+json' } });
  if (!r.ok) throw new Error('GitHub ' + r.status);
  const rel = await r.json();
  const asset = (rel.assets || []).find(a => /\.apk$/i.test(a.name));
  const m = String(rel.name || '').match(/(\d+(?:\.\d+)+)/);
  if (!asset || !m) throw new Error('לא נמצא קובץ APK בפרסום');
  return { versionName: m[1], size: asset.size, url: asset.browser_download_url };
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
  try { info = await fromApi(); } catch (e) {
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

/** קובץ ה-APK של הגרסה שנשלחה, גם אם בינתיים פורסמה גרסה חדשה יותר. */
appUpdateRouter.get('/apk', requireDevice, async (_req, res) => {
  const s = await sent();
  if (!s) return res.status(404).json({ error: 'אין עדכון זמין' });
  const get = (url) => fetch(url, { headers: { 'User-Agent': 'kosherride-server' }, redirect: 'follow' });
  let r = await get(`${DOWNLOADS}/apk-v${s.version}/KosherRide.apk`);
  if (r.status === 404) {
    // גרסאות שפורסמו לפני שהתחלנו לשמור קובץ לכל גרסה: מותר רק אם זו עדיין הגרסה האחרונה
    const l = await latest(0).catch(() => null);
    if (l?.versionName === s.version) r = await get(l.url);
  }
  if (!r.ok || !r.body) return res.status(502).json({ error: 'הורדת העדכון נכשלה' });
  res.setHeader('Content-Type', 'application/vnd.android.package-archive');
  const len = r.headers.get('content-length');
  if (len) res.setHeader('Content-Length', len);
  res.setHeader('X-Version-Name', s.version);
  // pipeline סוגר את שני הצדדים גם כשהמכשיר מתנתק באמצע ההורדה
  await pipeline(Readable.fromWeb(r.body), res).catch(() => res.destroy());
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
