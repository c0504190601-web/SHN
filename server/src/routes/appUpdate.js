import { Readable } from 'stream';
import { pipeline } from 'stream/promises';
import { asyncRouter } from '../asyncRouter.js';
import { requireDevice } from '../auth.js';

/**
 * עדכוני האפליקציה. הקובץ נמשך מהפרסום בגיטהאב (apk-latest) ועובר דרך השרת הזה,
 * שכבר מאושר בנטפרי, כך שהמכשיר לא צריך גישה לגיטהאב.
 */
export const appUpdateRouter = asyncRouter();

const RELEASE_API = process.env.RELEASE_API ||
  'https://api.github.com/repos/c0504190601-web/SHN/releases/tags/apk-latest';

// גיבוי בלי ה-API: ל-API יש מכסה לפי כתובת IP, ושרתי Render החינמיים חולקים כתובת עם אחרים
const RELEASES_FEED = 'https://github.com/c0504190601-web/SHN/releases.atom';
const APK_URL = 'https://github.com/c0504190601-web/SHN/releases/download/apk-latest/KosherRide.apk';

let cache = { at: 0, info: null };

async function fromApi() {
  const r = await fetch(RELEASE_API, { headers: { 'User-Agent': 'kosherride-server', Accept: 'application/vnd.github+json' } });
  if (!r.ok) throw new Error('GitHub ' + r.status);
  const rel = await r.json();
  const asset = (rel.assets || []).find(a => /\.apk$/i.test(a.name));
  const m = String(rel.name || '').match(/(\d+(?:\.\d+)+)/);
  if (!asset || !m) throw new Error('לא נמצא קובץ APK בפרסום');
  return { versionName: m[1], size: asset.size, url: asset.browser_download_url };
}

async function fromFeed() {
  const r = await fetch(RELEASES_FEED, { headers: { 'User-Agent': 'kosherride-server' } });
  if (!r.ok) throw new Error('feed ' + r.status);
  const m = (await r.text()).match(/<title>KosherRide APK (\d+(?:\.\d+)+)<\/title>/);
  if (!m) throw new Error('לא נמצאה גרסה ברשימת הפרסומים');
  return { versionName: m[1], size: null, url: APK_URL };
}

/** פרטי הגרסה האחרונה (שמורים 10 דקות, כדי לא לפנות לגיטהאב על כל מכשיר). */
async function latest() {
  if (cache.info && Date.now() - cache.at < 10 * 60 * 1000) return cache.info;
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

/** הגרסה האחרונה שפורסמה. */
appUpdateRouter.get('/latest', requireDevice, async (_req, res) => {
  try {
    const i = await latest();
    res.json({ versionName: i.versionName, size: i.size });
  } catch (e) {
    res.status(503).json({ error: 'אין מידע על עדכונים כרגע' });
  }
});

/** קובץ ה-APK של הגרסה האחרונה. */
appUpdateRouter.get('/apk', requireDevice, async (_req, res) => {
  let i;
  try { i = await latest(); } catch { return res.status(503).json({ error: 'אין מידע על עדכונים כרגע' }); }
  const r = await fetch(i.url, { headers: { 'User-Agent': 'kosherride-server' }, redirect: 'follow' });
  if (!r.ok || !r.body) return res.status(502).json({ error: 'הורדת העדכון נכשלה' });
  res.setHeader('Content-Type', 'application/vnd.android.package-archive');
  const len = r.headers.get('content-length');
  if (len) res.setHeader('Content-Length', len);
  res.setHeader('X-Version-Name', i.versionName);
  // pipeline סוגר את שני הצדדים גם כשהמכשיר מתנתק באמצע ההורדה
  await pipeline(Readable.fromWeb(r.body), res).catch(() => res.destroy());
});
