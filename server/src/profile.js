/**
 * לוגיקת הפרופילים, בלי מסד נתונים: מה נשמר ממכשיר, איך מחילים על מכשיר אחר, ומה משתנה.
 * לא נכנסים לפרופיל: קוד המנהל, שם המכשיר, חשבון ה-FRP והסתרת אייקון האפליקציה.
 */

/** חייב להתאים ל-RestrictionsManager באפליקציה ול-RESTRICTIONS באתר. */
export const RESTRICTION_IDS = ['hotspot', 'mobile', 'net_reset', 'private_dns', 'vpn', 'cell_broadcast',
  'factory_reset', 'safe_boot', 'dev_options', 'unknown_sources', 'install_apps', 'uninstall_apps', 'apps_control',
  'credentials', 'sys_update', 'add_user', 'user_switch', 'remove_user', 'accounts', 'managed_profile', 'statusbar'];

const obj = (x) => (x && typeof x === 'object' && !Array.isArray(x) ? x : {});
const list = (x) => (Array.isArray(x) ? [...new Set(x.filter(v => typeof v === 'string' && v))].sort() : []);
const OWN = 'com.kosherride.filter';

/** המצב העדכני של מכשיר: מה שהוא דיווח, או שינויים מהאתר שעוד ממתינים לו (כמו בדף המכשיר). */
export function currentState(d) {
  const state = obj(d.reported).state;
  const synced = (d.applied_version || 0) >= (d.policy_version || 0) && state && typeof state === 'object';
  return obj(synced ? state : d.policy);
}

function common(s) {
  const fw = obj(s.firewall), dom = obj(s.domains), maps = obj(s.mapsFilter), wm = obj(s.watermark), r = obj(s.restrictions);
  return {
    restrictions: Object.fromEntries(RESTRICTION_IDS.map(id => [id, !!r[id]])),
    firewall: {
      enabled: !!fw.enabled, blockWholeDevice: !!fw.blockWholeDevice,
      filterMode: fw.filterMode !== false, defaultAllow: fw.defaultAllow !== false,
    },
    domains: { mode: dom.mode === 'ALLOW' ? 'ALLOW' : 'BLOCK', blocked: list(dom.blocked), allowed: list(dom.allowed) },
    mapsFilter: { enabled: !!maps.enabled, extra: list(maps.extra) },
    adBlock: { enabled: !!obj(s.adBlock).enabled },
    watermark: { enabled: !!wm.enabled, position: wm.position === 'left' ? 'left' : 'center' },
  };
}

function appRule(a, defaultAllow) {
  return {
    net: a.net === undefined ? defaultAllow : !!a.net, browser: !!a.browser, browserAllow: list(a.browserAllow),
    hidden: !!a.hidden, suspended: !!a.suspended, noUninstall: !!a.noUninstall,
  };
}

/** בונה פרופיל ממכשיר. catalog = רשימת האפליקציות שלו, לשמות ולזיהוי רכיבי מערכת. */
export function extract(state, catalog) {
  const data = common(state), da = data.firewall.defaultAllow, info = {};
  for (const c of Array.isArray(catalog) ? catalog : []) if (c && c.p) info[c.p] = c;
  data.apps = {};
  for (const [p, a] of Object.entries(obj(state.apps))) {
    if (p === OWN || !a || typeof a !== 'object') continue;
    if (a.pending) continue; // אפליקציה שעוד לא הוחלט עליה לא נכנסת לפרופיל
    const rule = appRule(a, da), c = info[p];
    const special = rule.hidden || rule.suspended || rule.noUninstall || rule.browser || rule.net !== da;
    // רכיב מערכת בלי אייקון ובלי כלל מיוחד: אין מה לשמור
    if (!special && (!c || (c.s && !c.x))) continue;
    data.apps[p] = { ...rule, label: String(c?.l || p).slice(0, 80) };
  }
  return data;
}

/** פרופיל שנבנה באתר: נשמרים רק השדות המוכרים, וכל אפליקציה שהמנהל הכניס, גם אם אין לה כלל מיוחד. */
export function clean(input) {
  const s = obj(input), data = common(s);
  data.apps = {};
  for (const [p, a] of Object.entries(obj(s.apps)).slice(0, 3000)) {
    if (p === OWN || !/^[A-Za-z0-9_.]{1,200}$/.test(p) || !a || typeof a !== 'object') continue;
    data.apps[p] = { ...appRule(a, data.firewall.defaultAllow), label: String(a.label || p).slice(0, 80) };
  }
  return data;
}

/** המדיניות החדשה של מכשיר אחרי החלת פרופיל. אפליקציות שהפרופיל לא מכיר נשארות כמו שהן. */
export function merge(state, data, catalog) {
  const next = { ...state, ...common(data), apps: { ...obj(state.apps) } };
  const installed = new Set((Array.isArray(catalog) ? catalog : []).map(c => c?.p));
  for (const [p, rule] of Object.entries(obj(data.apps))) {
    const { label, ...r } = rule;
    if (installed.has(p) || next.apps[p]) {
      const had = obj(next.apps[p]);
      next.apps[p] = { ...had, ...r, pending: false };
      // כתובות שנלמדו במכשיר לא נמחקות בגלל פרופיל שאין בו כתובות: בלעדיהן חסימת הדפדפן הפנימי מפסיקה לפעול
      if (!list(r.browserAllow).length && list(had.browserAllow).length) next.apps[p].browserAllow = had.browserAllow;
    } else {
      // לא מותקנת: שומרים רק חסימות. אישור אינטרנט מראש היה מבטל את "אפליקציה חדשה חסומה עד שמאשרים"
      const strict = {};
      if (!r.net) strict.net = false;
      for (const k of ['hidden', 'suspended', 'noUninstall', 'browser']) if (r[k]) strict[k] = true;
      if (r.browser && r.browserAllow.length) strict.browserAllow = r.browserAllow;
      if (Object.keys(strict).length) next.apps[p] = strict;
    }
  }
  return next;
}

/** מה ישתנה במכשיר, לתצוגה לפני ההחלה. */
export function diff(state, next, data, catalog) {
  const a = common(state), b = common(next), out = [];
  const add = (kind, extra) => out.push({ kind, ...extra });
  for (const id of RESTRICTION_IDS) if (a.restrictions[id] !== b.restrictions[id]) add('restriction', { id, on: b.restrictions[id] });
  for (const k of ['enabled', 'filterMode', 'defaultAllow', 'blockWholeDevice']) if (a.firewall[k] !== b.firewall[k]) add('firewall', { id: k, on: b.firewall[k] });
  if (a.domains.mode !== b.domains.mode) add('mode', { id: b.domains.mode });
  const lists = [['blocked', a.domains.blocked, b.domains.blocked], ['allowed', a.domains.allowed, b.domains.allowed], ['maps', a.mapsFilter.extra, b.mapsFilter.extra]];
  for (const [id, x, y] of lists) {
    const plus = y.filter(v => !x.includes(v)), minus = x.filter(v => !y.includes(v));
    if (plus.length || minus.length) add('list', { id, plus, minus });
  }
  if (a.mapsFilter.enabled !== b.mapsFilter.enabled) add('switch', { id: 'maps', on: b.mapsFilter.enabled });
  if (a.adBlock.enabled !== b.adBlock.enabled) add('switch', { id: 'ads', on: b.adBlock.enabled });
  if (a.watermark.enabled !== b.watermark.enabled) add('switch', { id: 'watermark', on: b.watermark.enabled });
  else if (b.watermark.enabled && a.watermark.position !== b.watermark.position) add('position', { id: b.watermark.position });
  const installed = new Set((Array.isArray(catalog) ? catalog : []).map(c => c?.p));
  for (const p of Object.keys(obj(data.apps))) {
    if (!next.apps[p]) continue;
    const had = obj(state.apps)[p], x = appRule(obj(had), a.firewall.defaultAllow), y = appRule(next.apps[p], b.firewall.defaultAllow);
    const ch = {};
    for (const k of ['net', 'hidden', 'suspended', 'noUninstall', 'browser']) if (x[k] !== y[k] && (k !== 'net' || next.apps[p].net !== undefined)) ch[k] = y[k];
    if (Object.keys(ch).length) add('app', { id: p, label: data.apps[p].label || p, changes: ch, installed: installed.has(p) || !!had });
  }
  return out;
}
