'use strict';
let TOKEN = localStorage.getItem('kosherride_token') || null;
let CUR = null; // מכשיר נוכחי + policy

// רשימת הגבלות — חייבת להתאים למזהים באפליקציה (RestrictionsManager)
const RESTRICTIONS = [
  ['מכשיר ורשת', [
    ['hotspot','נקודה חמה (Hotspot)'],['mobile','הגדרות נתונים סלולריים'],['net_reset','איפוס הגדרות רשת'],
    ['private_dns','Private DNS'],['vpn','הגדרות VPN (נעילת חומת האש)'],['cell_broadcast','Cell Broadcast']]],
  ['אבטחה ומערכת', [
    ['factory_reset','איפוס להגדרות יצרן'],['safe_boot','מצב בטוח (Safe Mode)'],['dev_options','אפשרויות מפתח'],
    ['unknown_sources','התקנה ממקורות לא מוכרים'],['install_apps','התקנת אפליקציות'],['uninstall_apps','הסרת אפליקציות'],
    ['apps_control','ניהול אפליקציות ע"י המשתמש'],['credentials','תעודות אבטחה'],['sys_update','עדכוני מערכת (דחייה)']]],
  ['חשבונות ומשתמשים', [
    ['add_user','הוספת משתמשים'],['user_switch','החלפת משתמשים'],['remove_user','הסרת משתמשים'],['accounts','הוספה/הסרת חשבונות'],['managed_profile','פרופיל עבודה']]],
  ['ממשק', [
    ['statusbar','שורת מצב והתראות']]],
];

async function api(path, opts = {}) {
  opts.headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {});
  if (TOKEN) opts.headers.Authorization = 'Bearer ' + TOKEN;
  let r;
  try { r = await fetch('/api' + path, opts); }
  catch { throw new Error('אין חיבור לשרת'); }
  const data = await r.json().catch(() => ({}));
  if (r.status === 401 && TOKEN && path !== '/auth/login') { logout(); throw new Error('פג תוקף הכניסה. נכנסים שוב.'); }
  if (!r.ok) { const e = new Error(data.error || 'שגיאה'); e.status = r.status; e.data = data; throw e; }
  return data;
}

function show(id) {
  ['view-login', 'view-devices', 'view-device', 'view-inbox'].forEach(v =>
    document.getElementById(v).classList.toggle('hidden', v !== id));
}

async function doLogin() {
  const u = document.getElementById('u').value, p = document.getElementById('p').value;
  try {
    const d = await api('/auth/login', { method: 'POST', body: JSON.stringify({ username: u, password: p }) });
    TOKEN = d.token; localStorage.setItem('kosherride_token', TOKEN);
    localStorage.setItem('kosherride_user', d.username || '');
    document.getElementById('loginErr').textContent = '';
    document.getElementById('p').value = '';
    renderWho();
    showDevices();
  } catch (e) { document.getElementById('loginErr').textContent = e.message; }
}

let DEVICES = [];

// רשימת המכשירים מתעדכנת כל 20 שניות, כדי שהודעה חדשה תופיע בלי לרענן את הדף
let LIST_T = null, LAST_UNREAD = null;
function unreadTotal() { return DEVICES.reduce((a, d) => a + (d.approved === false ? 0 : d.unread || 0), 0); }
function noteUnread() {
  const n = unreadTotal();
  document.title = (n ? `(${n}) ` : '') + 'נסיעה כשרה · ניהול';
  const b = document.getElementById('inboxBtn');
  if (b) b.innerHTML = 'הודעות' + (n ? ` <span class="tabbadge">${n}</span>` : '');
  if (LAST_UNREAD !== null && n > LAST_UNREAD) beep();
  LAST_UNREAD = n;
}
function beep() {
  try {
    const a = new (window.AudioContext || window.webkitAudioContext)(), o = a.createOscillator(), g = a.createGain();
    o.frequency.value = 880; g.gain.value = 0.08; o.connect(g); g.connect(a.destination);
    o.start(); o.stop(a.currentTime + 0.18);
  } catch {}
}
function pollList() {
  clearTimeout(LIST_T);
  LIST_T = setTimeout(async () => {
    if (!TOKEN) return;
    try {
      DEVICES = (await api('/devices')).devices; noteUnread();
      if (!document.getElementById('view-devices').classList.contains('hidden')) renderDeviceList();
      if (!document.getElementById('view-inbox').classList.contains('hidden')) loadInbox();
    } catch {}
    pollList();
  }, 20000);
}

async function showDevices() {
  if (!(await flushSave())) return;
  OPEN_SEQ++;
  clearTimeout(MSG_T); clearTimeout(WATCH_T);
  show('view-devices');
  try {
    const d = await api('/devices');
    DEVICES = d.devices;
    renderDeviceList(); noteUnread(); pollList(); loadUpdate();
  } catch (e) {
    document.getElementById('deviceList').innerHTML = `<div class="err">${esc(e.message)}</div>`;
    if (TOKEN) pollList(); // השרת אולי רק מתעורר: ממשיכים לנסות
  }
}

const devQuery = () => (document.getElementById('devFilter')?.value || '').trim().toLowerCase();
const shownDevices = () => {
  const f = devQuery();
  return DEVICES.filter(d => (!ONLY_ALERTS || alertsOf(d).length) && (!f || String(d.id).includes(f) || (d.name || '').toLowerCase().includes(f)));
};
/** Enter בחיפוש: נכנסים למכשיר עם המספר המדויק, או למכשיר היחיד שנשאר ברשימה. */
function openFirst() {
  const f = devQuery(), list = shownDevices();
  if (!f) return;
  const d = DEVICES.find(x => String(x.id) === f) || (list.length === 1 ? list[0] : null);
  if (d) { document.getElementById('devFilter').value = ''; goDevice(d.id); }
}

// ---------- התראות: מכשירים שדורשים טיפול ----------
let ONLY_ALERTS = false;
function alertsOf(d) {
  const a = [];
  if (d.approved === false) return a;
  if (d.alert_firewall) a.push(['חומת האש לא פועלת', 2]);
  if (d.alert_frp) a.push(['הגנת איפוס דורשת בדיקה', 5]);
  if (d.alert_offline) a.push([`לא התחבר ${Math.floor((Date.now() - new Date(d.last_seen).getTime()) / 86400000)} ימים`, 0]);
  if (d.pending_apps) a.push([d.pending_apps === 1 ? 'אפליקציה מחכה לאישור' : d.pending_apps + ' אפליקציות מחכות לאישור', 1]);
  return a;
}
function openAlert(id, tab) {
  if (tab === 1) { APPF = 'PENDING'; APPQ = ''; }
  goDevice(id, tab);
}
function renderAlertsBar() {
  const n = DEVICES.filter(d => alertsOf(d).length).length, all = n === DEVICES.length;
  // כשכל המכשירים דורשים טיפול אין מה לסנן: הכפתור היה נלחץ והרשימה נשארת אותו דבר
  if (!n || all) ONLY_ALERTS = false;
  const text = all && n > 1 ? `כל ${n} המכשירים דורשים טיפול` : n === 1 ? 'מכשיר אחד דורש טיפול' : n + ' מכשירים דורשים טיפול';
  document.getElementById('alertsBar').innerHTML = n ? `<div class="alertbar"><b>${text}</b>
    ${all ? '' : `<button class="ghost" onclick="ONLY_ALERTS=!ONLY_ALERTS;renderDeviceList()">${ONLY_ALERTS ? 'הצגת כל המכשירים' : 'הצגת רק אלה'}</button>`}</div>` : '';
}

function renderDeviceList() {
  renderAlertsBar();
  // מכשירים חדשים שעוד לא אושרו מופיעים בסוף, ולא מתערבבים עם המכשירים שלי
  const list = shownDevices().sort((a, b) => (a.approved === false) - (b.approved === false));
  {
    const el = document.getElementById('deviceList');
    el.innerHTML = list.length ? '' : '<div class="muted">' + (DEVICES.length ? 'לא נמצאו מכשירים.' : 'אין מכשירים עדיין. מכשיר נרשם לבד ברגע שמפעילים בו את ניהול המכשיר.') + '</div>';
    list.forEach(dev => {
      const div = document.createElement('div');
      div.className = 'devitem';
      div.onclick = () => goDevice(dev.id);
      div.innerHTML = `<div>${plate(dev.id)} ${dev.name ? '<b>' + esc(dev.name) + '</b>' : ''}
        <div class="muted">${esc(dev.model || '')} ${dev.android ? '· Android ' + esc(dev.android) : ''}${dev.app_version ? ' · גרסה ' + esc(dev.app_version) : ''}</div>
        ${alertsOf(dev).map(([t, tab]) => `<span class="chip alertchip" onclick="event.stopPropagation();openAlert(${dev.id},${tab})">${t}</span>`).join('')}</div>
        <span style="display:flex;gap:6px;align-items:center">${dev.approved === false ? `<span class="chip warnchip">חדש</span><button class="ghost" onclick="event.stopPropagation();approveDevice(${dev.id})">אישור</button>` : ''}${unmanagedChip(dev)}${dev.unread ? `<span class="chip msgchip" onclick="event.stopPropagation();goDevice(${dev.id},7)">${dev.unread === 1 ? 'הודעה חדשה' : dev.unread + ' הודעות חדשות'}</span>` : ''}
        <span class="chip ${dev.online ? 'on' : 'off'}">${dev.online ? 'מחובר' : 'לא מחובר'}</span></span>`;
      el.appendChild(div);
    });
  }
}


async function approveDevice(id) {
  try { await api('/devices/' + id + '/approve', { method: 'POST' }); const d = DEVICES.find(x => x.id === id); if (d) d.approved = true; renderDeviceList(); noteUnread(); }
  catch (e) { document.getElementById('numErr').textContent = e.message; }
}

/** מכשיר בלי הרשאות ניהול: נמחק מהאתר אוטומטית אחרי יממה. */
function unmanagedChip(dev) {
  if (dev.device_owner !== false) return '';
  const left = dev.owner_lost_at ? Math.max(0, 24 - (Date.now() - new Date(dev.owner_lost_at).getTime()) / 3600000) : 24;
  const when = left < 1 ? 'יימחק בשעה הקרובה' : `יימחק בעוד ${Math.ceil(left)} שעות`;
  return `<span class="chip warnchip" title="המכשיר מדווח שאין לו הרשאות ניהול (MDM). אם הניהול לא יחזור, הוא יימחק מהאתר.">בלי ניהול · ${when}</span>`;
}

// ---------- עדכון האפליקציה: נשלח למכשירים רק בלחיצה כאן ----------
let UPD = null;
const verNum = (v) => String(v || '0').split('.').map(Number);
function newerVer(a, b) {
  const x = verNum(a), y = verNum(b);
  for (let i = 0; i < Math.max(x.length, y.length); i++) { const d = (x[i] || 0) - (y[i] || 0); if (d) return d > 0; }
  return false;
}
async function loadUpdate() {
  try { UPD = await api('/app-update'); } catch { return; }
  renderUpdate();
}
function renderUpdate(msg) {
  const el = document.getElementById('appUpdate');
  if (!el || !UPD) return;
  const { latest, sent } = UPD, target = sent?.version;
  let h = '<div class="card"><h3>עדכון האפליקציה</h3>';
  if (target) {
    const known = DEVICES.filter(d => d.app_version), done = known.filter(d => !newerVer(target, d.app_version)).length;
    h += `<div>גרסה <b>${esc(target)}</b> נשלחה למכשירים ב-${new Date(sent.at).toLocaleString('he-IL', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' })}.</div>
      <div class="muted">עודכנו ${done} מתוך ${DEVICES.length} מכשירים. במכשירים האחרים מופיע כפתור "עדכון" במסך הפתיחה.</div>`;
  } else h += '<div class="muted">עוד לא נשלח עדכון, ובמכשירים לא מופיע כפתור "עדכון".</div>';
  if (!latest) h += '<div class="muted" style="margin-top:6px">אי אפשר לבדוק עכשיו אם יש גרסה חדשה.</div>';
  else if (!target || newerVer(latest, target)) h += `<div style="margin-top:8px">גרסה <b>${esc(latest)}</b> מוכנה, ועוד לא נשלחה.</div>
      <button style="margin-top:6px" onclick="sendUpdate()">שליחת עדכון ${esc(latest)} לכל המכשירים</button>`;
  if (target) h += '<button class="ghost" style="margin-top:6px" onclick="cancelUpdate()">ביטול השליחה</button>';
  el.innerHTML = h + `<div class="muted" style="color:var(--red)" aria-live="polite">${esc(msg || '')}</div></div>`;
}
async function sendUpdate() {
  const v = UPD.latest;
  if (!confirm(`לשלוח את גרסה ${v} לכל המכשירים? במסך הפתיחה שלהם יופיע כפתור "עדכון".`)) return;
  try { UPD.sent = (await api('/app-update', { method: 'POST', body: JSON.stringify({ version: v }) })).sent; renderUpdate(); }
  catch (e) { await loadUpdate(); renderUpdate(e.message); }
}
async function cancelUpdate() {
  if (!confirm('לבטל את השליחה? כפתור "עדכון" ייעלם ממכשירים שעוד לא עדכנו.')) return;
  try { await api('/app-update', { method: 'DELETE' }); UPD.sent = null; renderUpdate(); } catch (e) { renderUpdate(e.message); }
}

// ===================== כל ההודעות =====================
async function showInbox() {
  if (!(await flushSave())) return;
  OPEN_SEQ++;
  clearTimeout(MSG_T); clearTimeout(WATCH_T);
  show('view-inbox');
  document.getElementById('inboxList').innerHTML = '<div class="muted">טוען…</div>';
  loadInbox();
}
async function loadInbox() {
  const el = document.getElementById('inboxList');
  try {
    const list = (await api('/messages')).messages || [];
    el.innerHTML = list.length ? list.map(m => `<div class="inrow ${!m.from_admin && !m.read_by_admin ? 'new' : ''}" onclick="goDevice(${m.device_id},7)">
        <div class="inhead">${plate(m.device_id)}${m.device_name ? ` <b>${esc(m.device_name)}</b>` : ''}
          <span class="muted">${m.from_admin ? 'התשובה שלי' : 'מהמכשיר'}${!m.from_admin && !m.read_by_admin ? ' · <b style="color:var(--ink)">חדשה</b>' : ''}</span>
          <span class="muted inttime">${fmtTime(m.created_at)}</span></div>
        <div class="inbody">${esc(m.body)}</div></div>`).join('')
      : '<div class="muted" style="margin-top:8px">עוד אין הודעות.</div>';
  } catch (e) { el.innerHTML = `<div class="err">${esc(e.message)}</div>`; }
}

// ===================== דף מכשיר — זהה לאפליקציה =====================
const TABS = ['לוח בקרה', 'אפליקציות', 'חומת אש', 'סינון', 'אבחון', 'הגבלות', 'יומן', 'הודעות'];
let TAB = 0, POL = null, REP = {}, CAT = [], EVENTS = [];
let APPQ = '', APPF = 'ALL', OPEN_APP = null, SAVE_T = null;

const esc = (x) => String(x ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
/** ערך שנכנס לתוך onclick='...'. מסירים גרשיים לפני esc: הדפדפן מפענח &#39; חזרה לגרש, וכך מכשיר מזויף היה יכול להריץ קוד בדף. */
const jsArg = (x) => esc(String(x ?? '').replace(/['"\\\r\n]/g, ''));
const clone = (o) => JSON.parse(JSON.stringify(o || {}));

/** מספר מכשיר בעיצוב לוחית רישוי ישראלית (size: '' / 'md' / 'lg'). */
// מגן נסיעה כשרה קטן, במקום דגל ישראל שהיה כאן
const IL_FLAG = '<svg viewBox="21 11 78 98" aria-hidden="true"><path d="M60 12 L98 25 V58 C98 83 81 100 60 108 C39 100 22 83 22 58 V25 Z" fill="#fff"/><path d="M50 98 L57 38 M70 98 L63 38" stroke="#00573F" stroke-width="5" fill="none"/><path d="M60 95 V40" stroke="#FFC72C" stroke-width="4.5" stroke-dasharray="7 7"/></svg>';
function plate(n, size) {
  return `<span class="plate ${size || ''}" title="מכשיר ${esc(n)}"><span class="il">${IL_FLAG}<span>IL</span></span><span class="num">${esc(n)}</span></span>`;
}

function defPolicy(p) {
  p = p || {};
  p.restrictions = p.restrictions || {};
  // ברירות המחדל זהות לאפליקציה (Prefs): סינון אתרים דלוק. אחרת שמירה ראשונה מהאתר העבירה את המכשיר לחסימה לפי אפליקציה.
  p.firewall = Object.assign({ enabled: false, blockWholeDevice: false, filterMode: true, defaultAllow: true }, p.firewall || {});
  delete p.kiosk; // הקיוסק הוסר
  Object.values(p.apps || {}).forEach(a => { if (a && typeof a === 'object') delete a.home; });
  p.domains = Object.assign({ mode: 'BLOCK', blocked: [], allowed: [] }, p.domains || {});
  p.domains.blocked = p.domains.blocked || []; p.domains.allowed = p.domains.allowed || [];
  p.watermark = Object.assign({ enabled: false, position: 'center' }, p.watermark || {});
  p.frp = Object.assign({ enabled: false, accounts: [] }, p.frp || {});
  p.frp.accounts = p.frp.accounts || [];
  p.mapsFilter = Object.assign({ enabled: false, extra: [] }, p.mapsFilter || {});
  p.mapsFilter.extra = p.mapsFilter.extra || [];
  p.adBlock = Object.assign({ enabled: false }, p.adBlock || {});
  p.icon = Object.assign({ hidden: false }, p.icon || {});
  p.apps = p.apps || {};
  return p;
}

/**
 * שומר שינוי שעוד לא נשלח לפני שעוזבים את דף המכשיר.
 * מחזיר false אם השמירה נכשלה והמנהל בחר להישאר בדף, כדי ששינוי לא ילך לאיבוד בשקט.
 */
async function flushSave() {
  clearTimeout(SAVE_T); SAVE_T = null;
  while (SAVING) await new Promise(r => setTimeout(r, 50));
  if (DIRTY && CUR && POL) await savePolicy();
  if (!DIRTY || !TOKEN) return true;
  if (!confirm('השינוי האחרון לא נשמר, כי השרת לא זמין.\nלצאת מהדף ולוותר על השינוי?')) return false;
  clearTimeout(SAVE_T); SAVE_T = null; DIRTY = false;
  return true;
}

/** פתיחת מכשיר מרשימה: אם נכשלה (למשל המכשיר נמחק) חוזרים לרשימה עם הסבר, ולא נתקעים על "טוען…". */
function goDevice(id, tab) {
  document.getElementById('numErr').textContent = '';
  openDevice(id, tab).catch(async (e) => {
    if (!TOKEN) return;
    await showDevices();
    document.getElementById('numErr').textContent = 'מכשיר ' + id + ': ' + e.message;
  });
}

let OPEN_SEQ = 0;
async function openDevice(id, tab) {
  if (!(await flushSave())) return;
  clearTimeout(WATCH_T);
  const seq = ++OPEN_SEQ;
  show('view-device');
  document.getElementById('deviceBody').innerHTML = '<div class="card muted">טוען…</div>';
  const d = await api('/devices/' + id);
  if (seq !== OPEN_SEQ) return; // בינתיים נפתח מכשיר אחר, והתשובה הזו הגיעה באיחור
  CUR = d.device;
  REP = CUR.reported || {};
  CAT = Array.isArray(CUR.apps) ? CUR.apps : [];
  // אם המכשיר כבר החיל את הגרסה האחרונה — מציגים את המצב שהוא דיווח (כולל שינויים שנעשו באפליקציה).
  // אחרת — מציגים את השינויים מהאתר שעדיין ממתינים לסנכרון.
  const synced = (CUR.applied_version || 0) >= (CUR.policy_version || 0) && REP.state;
  POL = defPolicy(clone(synced ? REP.state : CUR.policy));
  CUR.policy = POL; BASE = clone(POL); DIRTY = false; LOADED_AT = Date.now();
  TAB = Number.isInteger(tab) ? tab : 0; OPEN_APP = null;
  if (tab === undefined) { APPF = 'ALL'; APPQ = ''; }
  renderDevice();
  loadEvents(CUR.id);
}

function sw(on, onclick) {
  return `<span class="sw ${on ? 'swon' : ''}" onclick="${onclick}"><span class="k"></span></span>`;
}
function toggleRow(title, sub, on, onclick) {
  // לחיצה על כל השורה מחליפה את המתג (כמו באפליקציה)
  return `<div class="row clickrow" onclick="${onclick}"><div><div>${title}</div>${sub ? `<div class="muted">${sub}</div>` : ''}</div>${sw(on, '')}</div>`;
}

function renderDevice() {
  const d = CUR;
  const seen = d.last_seen ? new Date(d.last_seen) : null;
  const online = seen && (Date.now() - seen.getTime() < 3 * 60000);
  let h = `<div class="dev-head"><div class="dev-head-in">
      <div class="dev-plate">${plate(d.id, 'lg')}</div>
      <div style="flex:1;min-width:180px"><div class="dev-title">${esc(d.name || 'מכשיר ' + d.id)}</div>
        <div style="font-size:14px;opacity:.9">${esc(d.model || '')}${d.android ? ' · אנדרואיד ' + esc(d.android) : ''}</div></div>
    </div></div>
    <div class="savebar-top"><span class="chip ${online ? 'on' : 'off'}">${online ? 'מחובר' : 'לא מחובר'}</span>
      <span class="muted" id="saveMsg">${pendingText()}</span></div>
    <div class="tabs">${TABS.map((t, i) => `<span class="tab ${i === TAB ? 'sel' : ''}" onclick="setTab(${i})">${t}${i === 7 && devUnread() ? ` <span class="tabbadge">${devUnread()}</span>` : ''}</span>`).join('')}</div>
    <div id="tabBody"></div>`;
  document.getElementById('deviceBody').innerHTML = h;
  renderTab();
}

/** מה שהמכשיר לא הצליח להחיל מהשינוי האחרון. */
function failText() {
  const f = Array.isArray(REP.failures) ? REP.failures : [];
  return f.length ? 'לא הכול הוחל במכשיר: ' + f.slice(0, 5).join(' · ') + (f.length > 5 ? ` ועוד ${f.length - 5}` : '') : '';
}
function pendingText() {
  if ((CUR.policy_version || 0) > (CUR.applied_version || 0))
    return 'שינויים ממתינים. הם יוחלו במכשיר תוך פחות מדקה, כשהוא מחובר לאינטרנט.';
  if (failText()) return failText();
  return REP.at ? 'מעודכן לפי דיווח המכשיר מ-' + new Date(REP.at).toLocaleString('he-IL') : 'המכשיר עוד לא דיווח מצב מלא';
}

function setTab(i) { TAB = i; renderDevice(); window.scrollTo(0, 0); }

function renderTab() {
  const el = document.getElementById('tabBody');
  if (!el) return;
  el.innerHTML = [tabDashboard, tabApps, tabFirewall, tabFiltering, tabDiag, tabRestrictions, tabLog, tabMessages][TAB]();
  if (TAB === 6) renderEvents();
  if (TAB === 7) loadMessages(true); else clearTimeout(MSG_T);
}

// ---------- הודעות ----------
let MSGS = [], MSG_T = null;
function devUnread() { const d = DEVICES.find(x => x.id === CUR?.id); return d ? d.unread || 0 : 0; }
function tabMessages() {
  return `<div class="card"><h3>הודעות</h3>
    <div class="muted" style="margin-bottom:8px">הודעות שנשלחו מהמכשיר, דרך "הודעה למנהל" במסך הפתיחה. תשובה מגיעה למכשיר תוך חצי דקה, כשהוא מחובר לאינטרנט.</div>
    <div id="msgBox" class="msgbox"></div>
    <div class="msgform"><textarea id="msgText" rows="2" maxlength="1000" placeholder="כתיבת תשובה" onkeydown="if(event.key==='Enter'&&!event.shiftKey){event.preventDefault();sendMessage()}"></textarea>
      <button onclick="sendMessage()">שליחה</button></div>
    <div id="msgErr" class="muted" style="color:var(--red)" aria-live="polite"></div></div>`;
}
function fmtTime(t) {
  const d = new Date(t), today = new Date().toDateString() === d.toDateString();
  return today ? d.toLocaleTimeString('he-IL', { hour: '2-digit', minute: '2-digit' }) : d.toLocaleString('he-IL', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' });
}
function renderMessages() {
  const box = document.getElementById('msgBox');
  if (!box) return;
  const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 40;
  box.innerHTML = MSGS.length ? MSGS.map(m => `<div class="msg ${m.from_admin ? 'me' : 'them'}">
      <div class="mtext">${esc(m.body)}</div>
      <div class="mtime">${m.from_admin ? 'אני' : 'המכשיר'} · ${fmtTime(m.created_at)}${m.from_admin ? (m.read_by_device ? ' · התקבל' : ' · ממתין') : ''}</div></div>`).join('')
    : '<div class="muted">עוד אין הודעות.</div>';
  if (atBottom || !box.dataset.init) { box.scrollTop = box.scrollHeight; box.dataset.init = '1'; }
}
async function loadMessages(first) {
  clearTimeout(MSG_T);
  // רק כשהשיחה באמת פתוחה על המסך (אחרת היינו מסמנים הודעות כנקראו בלי שראו אותן)
  if (!CUR || TAB !== 7 || document.getElementById('view-device').classList.contains('hidden')) return;
  const id = CUR.id;
  try {
    // כשהלשונית ברקע אף אחד לא רואה את ההודעות, ולכן לא מסמנים אותן כנקראו
    const seen = !document.hidden;
    const r = await api('/devices/' + id + '/messages' + (seen ? '' : '?peek=1'));
    if (!CUR || CUR.id !== id) return;
    MSGS = r.messages || [];
    const d = DEVICES.find(x => x.id === id);
    if (seen && d && d.unread) { d.unread = 0; noteUnread(); if (first) renderDevice(); }
    renderMessages();
  } catch {}
  if (TAB === 7) MSG_T = setTimeout(() => loadMessages(false), 8000);
}
let SENDING = false;
async function sendMessage() {
  if (SENDING) return;
  const t = document.getElementById('msgText'), err = document.getElementById('msgErr');
  const body = t.value.trim();
  if (!body) { err.textContent = 'כותבים הודעה לפני השליחה'; return; }
  err.textContent = '';
  SENDING = true;
  const id = CUR.id;
  try {
    const r = await api('/devices/' + id + '/messages', { method: 'POST', body: JSON.stringify({ body }) });
    t.value = '';
    if (!CUR || CUR.id !== id) return;
    if (!MSGS.some(m => m.id === r.message.id)) MSGS.push(r.message);
    renderMessages();
    const box = document.getElementById('msgBox'); if (box) box.scrollTop = box.scrollHeight;
  } catch (e) { err.textContent = e.message; }
  finally { SENDING = false; }
}

// ---------- לוח בקרה ----------
function tabDashboard() {
  const d = CUR, pol = POL;
  let h = `<div class="card"><h3>מספר מכשיר ושליטה מרחוק</h3>
    <div class="big-num">${plate(d.id, 'lg')}</div>
    <div class="muted">זה מספר המכשיר באתר הניהול. כדי לשנות הגדרות מרחוק, נכנסים באתר למכשיר לפי המספר הזה.</div>
    <div class="row"><span>סנכרון אחרון</span><span class="muted">${d.last_seen ? new Date(d.last_seen).toLocaleString('he-IL') : '—'}</span></div>
    <div class="row"><span>גרסת מדיניות</span><span class="muted">${d.policy_version} (הוחל במכשיר: ${d.applied_version})</span></div>
    <div class="grid2" style="margin-top:6px"><input type="text" id="devName" placeholder="שם למכשיר (לא חובה)" value="${esc(d.name || '')}">
      <button class="ghost" onclick="saveName()">שמירת השם</button></div>
  </div>`;

  const perm = REP.overlayPermission;
  h += `<div class="card"><h3>סמל כשרות על המסך</h3>
    ${toggleRow('הצג סמל קבוע על המסך',
      !pol.watermark.enabled ? 'כבוי' : (perm === false ? '<span style="color:var(--amber)">ממתין להרשאה במכשיר</span>' : '<span style="color:var(--green)">מוצג</span>'),
      pol.watermark.enabled, "tgl('watermark.enabled')")}
    <div class="muted">סמל מגן שקוף למחצה עם הכיתוב "נסיעה כשרה". הוא לא חוסם לחיצות ולא מפריע לשימוש.</div>
    <div class="fchips" style="align-items:center"><span>מיקום:</span>
      <span class="fchip ${pol.watermark.position !== 'left' ? 'sel' : ''}" onclick="POL.watermark.position='center';changed();renderTab()">במרכז, גדול</span>
      <span class="fchip ${pol.watermark.position === 'left' ? 'sel' : ''}" onclick="POL.watermark.position='left';changed();renderTab()">בפינה למטה, קטן</span></div>
    ${pol.watermark.enabled && perm === false ? '<div class="muted" style="color:var(--amber)">צריך לאשר במכשיר פעם אחת את ההרשאה "הצגה מעל אפליקציות אחרות".</div>' : ''}
  </div>`;

  h += `<div class="card"><h3>מצב הגנה</h3>
    <div style="color:${d.device_owner ? 'var(--green)' : 'var(--amber)'};font-weight:600">
      ${d.device_owner ? 'המכשיר מנוהל, וההגבלות פעילות.' : 'ניהול המכשיר לא מופעל, ולכן רוב ההגבלות לא יחולו.'}</div>
    <div class="row"><span>חומת אש</span><span class="chip ${d.firewall_on ? 'on' : 'off'}">${d.firewall_on ? 'פעילה' : 'כבויה'}</span></div>
    ${fwNotice()}
  </div>`;

  const info = Array.isArray(REP.info) ? REP.info : [];
  h += `<div class="card"><h3>פרטי מכשיר</h3>${info.length
    ? info.map(([k, v]) => `<div class="row"><span>${esc(k)}</span><span class="muted">${esc(v)}</span></div>`).join('')
    : `<div class="row"><span>דגם</span><span class="muted">${esc(d.model || '—')}</span></div>
       <div class="row"><span>גרסת אנדרואיד</span><span class="muted">${esc(d.android || '—')}</span></div>`}</div>`;
  h += `<div class="card"><h3>קוד מנהל במכשיר</h3>
    <div class="muted">מחליף את הקוד שמקלידים במכשיר ב"כניסה כמנהל", למשל אם הוא נשכח. חל בסנכרון הבא, במכשיר עם גרסה 3.68 ומעלה.</div>
    <div class="grid2" style="margin-top:6px"><input type="password" id="newPin" inputmode="numeric" maxlength="16" autocomplete="new-password" placeholder="קוד חדש, 4 ספרות לפחות" onkeydown="if(event.key==='Enter')setDevicePin()">
      <button class="ghost" onclick="setDevicePin()">החלפת הקוד</button></div>
    <div id="pinMsg" class="muted" aria-live="polite">${POL.pin && (CUR.policy_version || 0) > (CUR.applied_version || 0) ? 'קוד חדש ממתין למכשיר.' : ''}</div></div>`;
  h += `<div class="card"><h3>מחיקה מהאתר</h3>
    <div class="muted">מוחק את המכשיר ואת ההודעות שלו מהאתר. במכשיר עצמו שום דבר לא משתנה.</div>
    <button class="danger" id="delBtn" style="margin-top:8px" onclick="deleteDevice()">מחיקת המכשיר מהאתר</button>
    <div id="delErr" class="err" aria-live="polite"></div></div>`;
  return h;
}

// ---------- אפליקציות ----------
function appList() {
  const byPkg = {};
  // x = יש לאפליקציה אייקון במסך (משמש את המסנן "על המסך")
  CAT.forEach(a => { byPkg[a.p] = { p: a.p, l: a.l || a.p, s: !!a.s, x: !!a.x, i: a.i || null }; });
  Object.keys(POL.apps).forEach(p => { if (!byPkg[p]) byPkg[p] = { p, l: p, s: false, x: false, i: null }; });
  return Object.values(byPkg).sort((a, b) => a.l.localeCompare(b.l, 'he'));
}
function appState(p) {
  return Object.assign({ net: !!POL.firewall.defaultAllow, browser: false, hidden: false, suspended: false, noUninstall: false, pending: false }, POL.apps[p] || {});
}
/** מסנן אחד לרשימה ולחיפוש. כל המסננים כוללים גם אפליקציות מערכת ("הכל" = באמת הכול), כמו באפליקציה. */
function filterApps(all, q) {
  return all.filter(a => {
    const st = appState(a.p);
    if (q && !a.l.toLowerCase().includes(q) && !a.p.toLowerCase().includes(q)) return false;
    if (APPF === 'MANAGED') return isManaged(st);
    if (APPF === 'SCREEN') return a.x;
    if (APPF === 'PENDING') return st.pending;
    return true;
  });
}
function isManaged(st) { return st.hidden || st.suspended || st.noUninstall || !st.net || st.browser; }

function tabApps() {
  const all = appList();
  const q = APPQ.trim().toLowerCase();
  const list = filterApps(all, q);
  const chip = (k, label) => `<span class="fchip ${APPF === k ? 'sel' : ''}" onclick="APPF='${k}';renderTab()">${label}</span>`;
  let h = `<div id="fwNote">${fwNotice()}</div><input type="text" id="appQ" placeholder="חיפוש לפי שם או חבילה" value="${esc(APPQ)}" oninput="APPQ=this.value;renderAppRows()">
    <div class="fchips">${chip('ALL', 'הכל')}${chip('MANAGED', 'מנוהלות')}${chip('SCREEN', 'במסך הבית')}${chip('PENDING', 'ממתינות לאישור')}</div>`;
  if (!CUR.device_owner) h += '<div class="muted" style="color:var(--amber)">ניהול המכשיר לא מופעל, ולכן הסתרה, השעיה ומניעת הסרה לא יחולו.</div>';
  if (!all.length) h += '<div class="card muted">רשימת האפליקציות תופיע אחרי הסנכרון הראשון של המכשיר עם הגרסה החדשה של האפליקציה.</div>';
  h += `<div class="muted" id="appCount">${list.length} אפליקציות. לוחצים על אפליקציה כדי לשנות אותה.</div><div id="appRows">${list.map(appRow).join('')}</div>`;
  return h;
}
function renderAppRows() {
  // חיפוש בלי לאבד את הפוקוס בשדה
  const all = appList(), q = APPQ.trim().toLowerCase();
  const list = filterApps(all, q);
  document.getElementById('appRows').innerHTML = list.map(appRow).join('');
  document.getElementById('fwNote').innerHTML = fwNotice();
  document.getElementById('appCount').textContent = list.length + ' אפליקציות. לוחצים על אפליקציה כדי לשנות אותה.';
}
function mini(text, cls) { return `<span class="mini ${cls}">${text}</span>`; }
function appRow(a) {
  const st = appState(a.p), open = OPEN_APP === a.p, P = jsArg(a.p);
  let chips = '';
  if (st.pending) chips += mini('ממתינה לאישור', 'm-amber');
  chips += mini(st.net ? 'רשת: מותר' : 'רשת: חסום', st.net ? 'm-green' : 'm-red');
  if (st.hidden) chips += mini('מוסתרת', 'm-amber');
  if (st.suspended) chips += mini('מושעית', 'm-amber');
  if (st.noUninstall) chips += mini('חסומה להסרה', 'm-cyan');
  if (st.browser) chips += mini('דפדפן פנימי חסום', 'm-purple');
  const icon = a.i ? `<img class="app-ic" src="data:image/png;base64,${esc(a.i)}" alt="">` : '<span class="app-ic ph"></span>';
  let h = `<div class="app-row" onclick="OPEN_APP=OPEN_APP==='${P}'?null:'${P}';renderAppRows()">
    <div class="app-top">${icon}<div><div class="app-l">${esc(a.l)}</div><div class="app-p">${esc(a.p)}</div></div></div>
    <div class="minis">${chips}</div>`;
  if (open) {
    const t = (label, key) => `<div class="row clickrow" onclick="event.stopPropagation();appTgl('${P}','${key}')"><span>${label}</span>${sw(st[key], '')}</div>`;
    h += `<div class="app-acts">${t('אינטרנט', 'net')}${t('חסימת דפדפן פנימי', 'browser')}
      ${t('הסתרה מהמסך', 'hidden')}${t('השעיה (לא נפתחת)', 'suspended')}${t('מניעת הסרה', 'noUninstall')}
      ${st.browser ? learnBox(a.p, st) : ''}
      ${st.pending ? '<div class="muted" style="color:var(--amber)">אפליקציה חדשה. היא חסומה לאינטרנט עד שמדליקים לה "אינטרנט".</div>' : ''}</div>`;
  }
  return h + '</div>';
}
function learnBox(p, st) {
  const P = jsArg(p);
  const list = st.browserAllow || [];
  const learning = (st.learnUntil || 0) > Date.now();
  const requested = st.learnRequest && st.learnRequest > (st.learnUntil || 0) - 5 * 60000 && !learning;
  let status;
  if (learning) status = `<span style="color:var(--amber)">מצב למידה פעיל במכשיר עד ${new Date(st.learnUntil).toLocaleTimeString('he-IL', { hour: '2-digit', minute: '2-digit' })}</span>`;
  else if (requested) status = '<span style="color:var(--amber)">בקשת הלמידה נשלחה. היא תתחיל במכשיר בסנכרון הבא.</span>';
  else if (!list.length) status = '<span style="color:var(--amber)">עוד לא נלמדו כתובות, ולכן הדפדפן הפנימי עדיין לא חסום.</span>';
  else status = `נלמדו ${list.length} כתובות. כל אתר אחר שייפתח מתוך האפליקציה ייחסם.`;
  return `<div class="learn-box" onclick="event.stopPropagation()">
    <div>${status}</div>
    <div class="muted">מצב למידה: 5 דקות שבהן משתמשים באפליקציה כרגיל, וכל כתובת שהיא צריכה נרשמת כמותרת. פועל במצב "סינון אתרים", אנדרואיד 10 ומעלה.</div>
    <div>${list.map((d, i) => `<span class="tag"><b onclick="rmLearned('${P}',${i})">✕</b>${esc(d)}</span>`).join('')}</div>
    <button class="ghost" style="margin-top:6px" onclick="startLearn('${P}')">${list.length ? 'למידה נוספת (5 דקות)' : 'התחלת למידה (5 דקות)'}</button>
  </div>`;
}
/** אחרי שינוי ברירת המחדל לא ידוע באתר אם אפליקציה אושרה קודם. שינוי אחר בה לא קובע לה אינטרנט, אחרת אישור קודם היה מתבטל. */
function putApp(p, st, key) { const old = POL.apps[p]; if (key !== 'net' && old && !('net' in old)) delete st.net; POL.apps[p] = st; }
function startLearn(p) { const st = appState(p); st.learnRequest = Date.now(); putApp(p, st); changed(); renderAppRows(); }
function rmLearned(p, i) { const st = appState(p); st.browserAllow = (st.browserAllow || []).slice(); st.browserAllow.splice(i, 1); st.browserAllowRev = Date.now(); putApp(p, st); changed(); renderAppRows(); }

function appTgl(p, key) {
  const st = appState(p);
  st[key] = !st[key];
  if (key === 'net' && st.net) st.pending = false;
  putApp(p, st, key);
  if (key === 'net') fwEnsure(st.net);
  if (key === 'browser') fwEnsure(!st.browser);
  changed();
  renderAppRows();
}

// ---------- חומת אש ----------
/** ניתוק מלא עובד רק במצב "חסימה לפי אפליקציה", ולכן המצב משתנה יחד איתו (כמו באפליקציה). */
function toggleCut() {
  const f = POL.firewall, cut = !wholeCut();
  f.blockWholeDevice = cut;
  if (cut) { f.filterMode = false; if (!f.enabled) fwLocks(); f.enabled = true; fwEnsure(); }
  else if (fwNeeds().some(n => n.filter)) f.filterMode = true;
  changed(); renderTab();
}
const wholeCut = () => POL.firewall.enabled && POL.firewall.blockWholeDevice && !POL.firewall.filterMode;
function tabFirewall() {
  const f = POL.firewall;
  const allowed = REP.allowedCount ?? Object.values(POL.apps).filter(a => a.net).length;
  const blocked = REP.blockedCount ?? '—';
  return `<div class="card"><h3>חומת אש</h3>
      ${toggleRow('הגנת רשת', !f.enabled ? 'כבויה' : POL.restrictions.vpn ? '<span style="color:var(--green)">פעילה ונעולה. אי אפשר לנתק או להחליף אותה מהגדרות המכשיר.</span>' : '<span style="color:var(--amber)">פעילה, אבל לא נעולה. הנעילה היא "הגדרות VPN" בלשונית "הגבלות".</span>', f.enabled, "tgl('firewall.enabled')")}
      <div class="muted">נדלקת וננעלת לבד כשחוסמים אפליקציה, אתר, פרסומות או דפדפן פנימי. אין צורך להדליק אותה מראש.</div>${fwNotice()}</div>
    <div class="card"><h3>מצב פעולה</h3>
      <div><b>${f.filterMode ? 'סינון אתרים' : 'חסימה לפי אפליקציה'}</b></div>
      <div class="muted">${f.filterMode
        ? 'מסנן אתרים, פרסומות, גוגל מפות ודפדפן פנימי. אפליקציה חסומה לא מקבלת כתובות של אתרים, אבל אם היא מתחברת ישירות לכתובת מספרית היא עדיין יכולה לגלוש.'
        : 'אפליקציה חסומה מנותקת לגמרי מהאינטרנט. אין כרגע סינון אתרים, פרסומות או מפות.'}</div>
      <div class="muted" style="margin-top:6px">המצב נבחר לבד: "סינון אתרים" כשמוגדר משהו לסנן, ואחרת "חסימה לפי אפליקציה".</div>
      ${f.filterMode ? toggleRow('ניתוק מלא של אפליקציות חסומות (ניסיוני)', 'חוסם אותן גם בזמן סינון אתרים. דורש אנדרואיד 10 ומעלה. מדליקים קודם במכשיר אחד, ובודקים שאפליקציות מורשות ממשיכות לגלוש.', !!f.strictApps, "tgl('firewall.strictApps')") : ''}</div>
    <div class="card"><h3>ברירת מחדל לאפליקציות</h3>
      ${toggleRow(f.defaultAllow ? 'הכול מותר, חוץ ממה שחסמתי' : 'הכול חסום, חוץ ממה שאישרתי',
        f.defaultAllow ? 'חוסמים אפליקציה בלשונית "אפליקציות". אפליקציה חדשה חסומה עד שמאשרים אותה.' : 'גולשות רק אפליקציות שהודלק להן "אינטרנט" בלשונית "אפליקציות".',
        f.defaultAllow, "tgl('firewall.defaultAllow')")}</div>
    <div class="card"><h3>חסימת אינטרנט לכל המכשיר</h3>
      ${toggleRow('ניתוק האינטרנט לכל האפליקציות', 'האפליקציה הזו נשארת מחוברת לאתר הניהול. כשמכבים, החסימות האחרות חוזרות לפעול.', wholeCut(), 'toggleCut()')}</div>
    <div class="card"><h3>סיכום</h3>
      <div class="row"><span>מורשות לאינטרנט</span><span style="color:var(--green)">${esc(allowed)}</span></div>
      <div class="row"><span>חסומות</span><span style="color:var(--red)">${esc(blocked)}</span></div>
      <div class="muted">אנדרואיד מריץ VPN אחד בכל רגע, ולכן אפליקציית VPN אחרת לא תפעל כשחומת האש דלוקה.</div></div>`;
}

// ---------- סינון ----------
function tabFiltering() {
  const pol = POL;
  const mode = (m, label) => `<span class="fchip ${pol.domains.mode === m ? 'sel' : ''}" onclick="setMode('${m}')">${label}</span>`;
  const ready = pol.firewall.enabled && pol.firewall.filterMode;
  let h = `<div class="card"><h3>מצב סינון</h3>
      <div class="muted">חומת האש נדלקת וננעלת לבד כשיש מה לסנן.</div>
      <div class="fchips">${mode('BLOCK', 'הכול פתוח חוץ מהחסומים')}${mode('ALLOW', 'הכול חסום חוץ מהמותרים')}</div>
      ${fwNotice(true)}</div>`;
  h += `<div class="card"><h3>חסימת פרסומות</h3>
      ${toggleRow('חסימת פרסומות בתוך אפליקציות',
        !pol.adBlock.enabled ? 'כבוי' : (ready ? '<span style="color:var(--green)">פעיל: שרתי פרסום חסומים בכל האפליקציות</span>' : '<span style="color:var(--amber)">מופעל, אבל עוד לא פועל</span>'),
        pol.adBlock.enabled, "toggleAds()")}
      <div class="muted">חל על כל האפליקציות. מקום הפרסומת יכול להישאר ריק. אם אפליקציה מפסיקה לעבוד, מוסיפים את הכתובת שלה ל"אתרים מותרים". פרסומות בתוך סרטונים לא נחסמות.</div>
    </div>`;
  h += `<div class="card"><h3>סינון גוגל מפות</h3>
      ${toggleRow('חסימת תמונות וסרטונים',
        !pol.mapsFilter.enabled ? 'כבוי' : (ready ? '<span style="color:var(--green)">פעיל: תמונות, סרטונים ו-Street View חסומים</span>' : '<span style="color:var(--amber)">מופעל, אבל עוד לא פועל</span>'),
        pol.mapsFilter.enabled, "toggleMaps()")}
      <div class="muted">המפה, החיפוש והניווט ממשיכים לעבוד. באנדרואיד מתחת ל-10 החסימה חלה על כל המכשיר.</div>
    </div>`;
  h += domEditor('גוגל מפות: כתובות נוספות לחסימה', 'maps', pol.mapsFilter.extra);
  h += domEditor('אתרים חסומים', 'blocked', pol.domains.blocked);
  h += domEditor('אתרים מותרים', 'allowed', pol.domains.allowed);
  h += `<div class="card"><div class="muted">סינון האתרים לא תופס אפליקציה שמתחברת ישירות לכתובת מספרית. כשסינון האתרים פועל, גם אפליקציה חסומה כזו יכולה לגלוש. כדי לנתק אותה לגמרי מדליקים בלשונית "חומת אש" את "ניתוק מלא של אפליקציות חסומות", או משעים אותה.</div></div>`;
  return h;
}
function domEditor(title, which, items) {
  return `<div class="card"><h3>${title}</h3>
    <div class="grid2"><input type="text" id="add_${which}" placeholder="כתובת, למשל example.com" onkeydown="if(event.key==='Enter')addDom('${which}')"><button onclick="addDom('${which}')">הוספה</button></div>
    <div>${items.map((d, i) => `<span class="tag"><b onclick="rmDom('${which}',${i})">✕</b>${esc(d)}</span>`).join('') || '<span class="muted">הרשימה ריקה.</span>'}</div></div>`;
}
function domArr(which) { return which === 'maps' ? POL.mapsFilter.extra : POL.domains[which]; }
function addDom(which) {
  const inp = document.getElementById('add_' + which);
  // כמו באפליקציה: בלי http://, נתיב, פורט, *. ו-www. כתובת בעברית נשמרת בצורה שבה היא נשלחת ל-DNS (xn--)
  let v = inp.value.trim().toLowerCase().replace(/^https?:\/\//, '').replace(/[\/?#].*$/, '').replace(/:\d+$/, '')
    .replace(/^\*?\./, '').replace(/^www\./, '').replace(/\.+$/, '');
  try { v = new URL('http://' + v).hostname; } catch { v = ''; }
  if (!v.includes('.') || !/^[a-z0-9.-]+$/.test(v)) { inp.select(); return; }
  const arr = domArr(which);
  if (!arr.includes(v)) arr.push(v);
  if (which === 'blocked') fwEnsure();
  changed(); renderTab();
}
function rmDom(which, i) { domArr(which).splice(i, 1); fwEnsure(true); changed(); renderTab(); }
function setMode(m) { POL.domains.mode = m; fwEnsure(m !== 'ALLOW'); changed(); renderTab(); }

// ---------- אבחון ----------
// אותן תוויות כמו באפליקציה (Components.statusLabel)
const DIAG_LABEL = { SUPPORTED: ['פועל', 'on'], FAILED: ['נכשל', 'm-red'], NEEDS_DEVICE_OWNER: ['נדרש ניהול מכשיר', 'm-amber'],
  NEEDS_ROOT: ['נדרש רוט', 'm-amber'], NEEDS_PERMISSION: ['נדרשת הרשאה', 'm-amber'], DISABLED: ['כבוי', 'off'], UNSUPPORTED: ['לא נתמך', 'off'], UNKNOWN: ['דורש בדיקה', 'off'] };
function tabDiag() {
  const diag = Array.isArray(REP.diag) ? REP.diag : [];
  let h = `<div class="card"><h3>אבחון</h3><div class="muted">המצב בפועל של רכיבי ההגנה, כפי שהמכשיר מדווח.</div>${diag.length ? diag.map(r => {
    const [label, cls] = DIAG_LABEL[r.status] || [r.status, 'off'];
    return `<div class="row"><div><div>${esc(r.title)}</div>${r.detail ? `<div class="muted">${esc(r.detail)}</div>` : ''}</div><span class="chip ${cls}">${esc(label)}</span></div>`;
  }).join('') : '<div class="muted">האבחון יופיע אחרי הסנכרון הבא של המכשיר.</div>'}</div>`;
  h += `<div class="card"><h3>אייקון האפליקציה</h3>
    ${toggleRow('הסתר את אייקון האפליקציה במכשיר', POL.icon.hidden ? 'מוסתר' : 'מוצג', POL.icon.hidden, "tgl('icon.hidden')")}
    <div class="muted">כשהאייקון מוסתר נכנסים לאפליקציה בחייגן: *#*#5374#*#*</div></div>`;
  return h;
}

// ---------- הגבלות ----------
function tabRestrictions() {
  let h = CUR.device_owner
    ? '<div class="card muted">מתג דלוק = הפעולה חסומה במכשיר.</div>'
    : '<div class="card muted" style="color:var(--amber)">ההגבלות פועלות רק כשניהול המכשיר מופעל.</div>';
  RESTRICTIONS.forEach(([group, items]) => {
    h += `<div class="card"><h3>${group}</h3>${items.map(([key, title]) =>
      `<div class="row clickrow" onclick="tgl('restrictions.${key}')"><span>${title}</span>${sw(!!POL.restrictions[key], '')}</div>`).join('')}</div>`;
  });
  h += frpCard();
  return h;
}

// ---------- הגנת איפוס (FRP) ----------
function frpCard() {
  const f = POL.frp, supported = REP.frpSupported !== false;
  const devAccts = Array.isArray(REP.googleAccounts) ? REP.googleAccounts : [];
  const picks = devAccts.map(a => `<span class="fchip" onclick="addFrpEmail('${jsArg(a)}')">${esc(a)}</span>`).join('');
  return `<div class="card"><h3>הגנת איפוס (FRP)</h3>
    <div class="muted">אחרי איפוס להגדרות יצרן, גם דרך Recovery, המכשיר יבקש את חשבון Google שלך. בלי החשבון אי אפשר להשתמש במכשיר, כך שאיפוס לא עוקף את הסינון.</div>
    ${!supported ? '<div class="muted" style="color:var(--amber)">במכשיר הזה אין שירותי Google, ולכן הגנת איפוס לא נתמכת. במקומה מדליקים בהגבלות את "איפוס להגדרות יצרן".</div>' : ''}
    ${toggleRow('הגנת איפוס', REP.frpStatus ? 'במכשיר: ' + esc(REP.frpStatus) : '', f.enabled, "tgl('frp.enabled')")}
    <div class="grid2"><input type="text" id="frpEmail" placeholder="כתובת חשבון Google (name@gmail.com)" value="${esc(f.accounts.join(', '))}">
      <button class="ghost" onclick="saveFrp()">שמירת החשבון</button></div>
    ${devAccts.length ? `<div class="muted" style="margin-top:4px">חשבונות במכשיר (לוחצים כדי לבחור):</div><div class="fchips">${picks}</div>`
      : '<div class="muted">מקלידים את כתובת ה-Gmail. החשבון חייב להיות מחובר במכשיר (הגדרות ← חשבונות).</div>'}
  </div>`;
}
function addFrpEmail(a) {
  const inp = document.getElementById('frpEmail');
  const cur = inp.value.split(',').map(s => s.trim()).filter(s => s.includes('@'));
  if (!cur.includes(a)) cur.push(a);
  inp.value = cur.join(', ');
}
function saveFrp() {
  POL.frp.accounts = document.getElementById('frpEmail').value.split(',').map(s => s.trim()).filter(s => s.includes('@'));
  changed(); renderTab();
}


// ---------- יומן ----------
function tabLog() {
  const lines = Array.isArray(REP.log) ? REP.log : [];
  return `<div class="card"><h3>יומן אירועים ושגיאות</h3>
      ${lines.length ? lines.map(l => `<div class="log">${esc(l)}</div>`).join('') : '<div class="muted">אין רשומות עדיין.</div>'}</div>
    <div class="card"><h3>אירועי שרת</h3><div id="eventsBox" class="muted">טוען…</div></div>`;
}
function renderEvents() {
  const box = document.getElementById('eventsBox');
  if (!box) return;
  box.innerHTML = EVENTS.length ? EVENTS.map(e =>
    `<div class="log">${new Date(e.created_at).toLocaleString('he-IL')} [${esc(e.level)}] ${esc(e.message)}</div>`).join('') : 'אין אירועים.';
}

// ---------- שינוי ושמירה אוטומטית ----------
/**
 * כשחומת האש נדלקת המכשיר נועל לבד את "הגדרות VPN" ו-"Private DNS". מסמנים את זה גם כאן,
 * אחרת השמירה הבאה מאותו דף הייתה שולחת אותם ככבויים ופותחת דרך לנתק את הסינון.
 */
const FW_LOCKS = ['vpn', 'private_dns', 'safe_boot', 'add_user']; // זהה ל-FirewallController
function fwLocks() { FW_LOCKS.forEach(k => { POL.restrictions[k] = true; }); }

/** מה מההגדרות תלוי בחומת האש. filter = רק במצב "סינון אתרים". זהה ל-FirewallNeeds באפליקציה. */
function fwNeeds() {
  const out = [], n = (c, one, many) => c === 1 ? one : c + ' ' + many, add = (text, filter) => out.push({ text, filter: !!filter });
  const apps = Object.entries(POL.apps).filter(([p]) => p !== 'com.kosherride.filter').map(([, a]) => a || {});
  if (!POL.firewall.defaultAllow) add('כל אפליקציה שלא אושרה חסומה לאינטרנט');
  else { const c = apps.filter(a => a.net === false && !a.pending).length; if (c) add(n(c, 'אפליקציה אחת חסומה לאינטרנט', 'אפליקציות חסומות לאינטרנט')); }
  const wait = apps.filter(a => a.pending && !a.net).length;
  if (wait) add(n(wait, 'אפליקציה חדשה אחת חסומה עד אישור', 'אפליקציות חדשות חסומות עד אישור'));
  if (wholeCut()) add('האינטרנט מנותק לכל האפליקציות');
  const b = apps.filter(a => a.browser).length;
  if (b) add(n(b, 'דפדפן פנימי חסום באפליקציה אחת', 'אפליקציות עם דפדפן פנימי חסום'), true);
  if (POL.adBlock.enabled) add('חסימת פרסומות', true);
  if (POL.mapsFilter.enabled) add('סינון גוגל מפות', true);
  if (POL.domains.mode === 'ALLOW') add('רק אתרים מותרים פתוחים', true);
  else if (POL.domains.blocked.length) add(n(POL.domains.blocked.length, 'אתר אחד חסום', 'אתרים חסומים'), true);
  return out;
}
/**
 * אחרי כל פעולה שתלויה בחומת האש: מעביר למצב הנכון, מדליק ונועל. ניתוק מלא לא נפתח בגלל סינון.
 * modeOnly: אחרי ביטול של חסימה, רק מתאימים את המצב למה שנשאר ולא מדליקים.
 */
function fwEnsure(modeOnly) {
  const f = POL.firewall;
  if (!f.enabled) f.blockWholeDevice = false; // ניתוק מלא ישן לא חוזר בגלל חסימה אחרת
  const needs = fwNeeds();
  if (!needs.length) return;
  const hasFilter = needs.some(n => n.filter);
  // יש מה לסנן → "סינון אתרים"; כשכל מה שצריך זה חסימת אפליקציות → "חסימה לפי אפליקציה" (שם החסימה אמינה)
  if (hasFilter && !wholeCut() && !f.filterMode) { f.filterMode = true; f.blockWholeDevice = false; }
  else if (!hasFilter && !wholeCut() && f.filterMode) { f.filterMode = false; f.blockWholeDevice = false; }
  if (modeOnly) return;
  if (!f.enabled) { f.enabled = true; fwLocks(); }
  else { POL.restrictions.vpn = true; POL.restrictions.private_dns = true; }
}
function fwFix() { fwEnsure(); changed(); renderTab(); }
/** יש חסימות מוגדרות שלא פועלות: הסבר וכפתור אחד שמתקן. */
function fwNotice(filterOnly) {
  const f = POL.firewall, needs = fwNeeds().filter(n => !filterOnly || n.filter);
  if (!needs.length || (f.enabled && (f.filterMode || !needs.some(n => n.filter)))) return '';
  const line = t => `<div class="muted" style="color:var(--amber);margin-top:6px">${t}</div>`;
  if (wholeCut()) return line('האינטרנט מנותק עכשיו לכל האפליקציות. הסינון יחזור לפעול כשהניתוק יכובה.');
  return line(f.enabled ? 'חומת האש במצב "חסימה לפי אפליקציה", ולכן הסינון לא פועל.' : 'חומת האש כבויה, ולכן לא פועל: ' + needs.map(n => n.text).join(', ') + '.') +
    `<button class="ghost" style="margin:6px 0" onclick="fwFix()">${f.enabled ? 'מעבר למצב סינון אתרים' : 'הדלקה ונעילה'}</button>`;
}
function toggleAds() {
  POL.adBlock.enabled = !POL.adBlock.enabled;
  fwEnsure(!POL.adBlock.enabled);
  changed();
  renderTab();
}

function toggleMaps() {
  POL.mapsFilter.enabled = !POL.mapsFilter.enabled;
  fwEnsure(!POL.mapsFilter.enabled);
  changed();
  renderTab();
}

function tgl(pathStr) {
  const parts = pathStr.split('.');
  let o = POL;
  for (let i = 0; i < parts.length - 1; i++) o = o[parts[i]] = o[parts[i]] || {};
  const last = parts[parts.length - 1];
  if (pathStr === 'firewall.enabled' && o[last]) {
    const stops = fwNeeds().map(n => n.text);
    if (stops.length && !confirm('לכבות את חומת האש? יפסיק לפעול:\n\n• ' + stops.join('\n• '))) return;
  }
  if ((last === 'vpn' || last === 'private_dns') && o[last] && POL.firewall.enabled &&
      !confirm('לבטל את הנעילה? בלי ההגבלה הזו אפשר לנתק או לעקוף את הסינון מהגדרות המכשיר.')) return;
  o[last] = !o[last];
  if (pathStr === 'firewall.enabled') {
    if (o[last]) { if (fwNeeds().some(x => x.filter)) o.filterMode = true; fwLocks(); }
    // כיבוי (וגם הדלקה אחריו) מסיים ניתוק מלא, אחרת כל המכשיר היה מתנתק בלי שביקשו
    if (o.blockWholeDevice) { o.blockWholeDevice = false; o.filterMode = true; }
  }
  if (pathStr === 'firewall.defaultAllow') {
    // המכשיר מדווח מצב לכל אפליקציה. מי שרק הלכה לפי ברירת המחדל הקודמת עוברת לחדשה; בחירה שונה ממנה נשארת
    const old = !o[last];
    Object.values(POL.apps).forEach(a => { if (a && a.net === old && !a.pending) delete a.net; });
    if (!o[last]) fwEnsure();
    // רק המכשיר יודע אילו אפליקציות אושרו או נחסמו קודם: אחרי שהוא מחיל, watchApplied מציג את המצב ממנו
  }
  changed();
  renderTab();
}

// DIRTY = יש שינוי שעוד לא נשמר בשרת. BASE = המצב שהדף ראה בשמירה או בטעינה האחרונה; השרת ממזג לפיו
let DIRTY = false, EDIT_N = 0, BASE = {}, RETRIES = 0;
function changed() {
  DIRTY = true; EDIT_N++; RETRIES = 0;
  const m = document.getElementById('saveMsg');
  if (m) m.textContent = 'שומר…';
  clearTimeout(SAVE_T);
  SAVE_T = setTimeout(() => { SAVE_T = null; savePolicy(); }, 700);
}

let SAVING = false, SAVE_AGAIN = false;
async function savePolicy() {
  // שמירה אחת בכל פעם: שתי שמירות במקביל היו נשלחות עם אותו בסיס
  if (SAVING) { SAVE_AGAIN = true; return; }
  SAVING = true;
  const msg = (t) => { const m = document.getElementById('saveMsg'); if (m) m.textContent = t; };
  const id = CUR.id, n = EDIT_N, sent = clone(POL);
  try {
    const r = await api('/devices/' + id + '/policy', {
      method: 'PUT', body: JSON.stringify({ policy: sent, base: BASE, summary: 'עדכון מהאתר' })
    });
    if (!CUR || CUR.id !== id) return;
    CUR.policy_version = r.version; CUR.approved = true; RETRIES = 0; BASE = sent;
    if (EDIT_N === n) {
      DIRTY = false;
      if (r.policy) adopt(r.policy); // המיזוג צירף שינויים שנעשו בינתיים במכשיר או בחלון אחר
      msg('נשמר · נשלח למכשיר…');
    }
    watchApplied(r.version);
  } catch (e) {
    if (!CUR || CUR.id !== id || !TOKEN) return;
    // השינוי נשאר מסומן כלא שמור. כשהשרת לא זמין מנסים שוב לבד
    if (e.status >= 400 && e.status < 500 && e.status !== 409 && e.status !== 429) msg('לא נשמר: ' + e.message);
    else {
      msg('לא נשמר: ' + e.message + ' מנסים שוב לבד. לא סוגרים את הדף.');
      if (!SAVE_T) SAVE_T = setTimeout(() => { SAVE_T = null; if (DIRTY && CUR && CUR.id === id) savePolicy(); }, Math.min(5000 * 2 ** RETRIES++, 60000));
    }
  } finally {
    SAVING = false;
    if (SAVE_AGAIN) { SAVE_AGAIN = false; if (CUR && CUR.id === id && !SAVE_T) savePolicy(); }
  }
}

/** מציג מצב שהגיע מהשרת במקום מה שבדף. לא מצייר מחדש באמצע הקלדה. */
function adopt(policy) {
  POL = defPolicy(clone(policy)); CUR.policy = POL; BASE = clone(POL);
  if (TAB !== 7 && !typing()) renderTab();
}
const typing = () => [...document.querySelectorAll('#deviceBody input[type=text], #deviceBody input[type=password]')]
  .some(i => i.id !== 'appQ' && i.value !== i.defaultValue) || document.activeElement?.id === 'appQ';

// אחרי שמירה: בודקים כל 10 שניות (עד 3 דקות) אם המכשיר כבר החיל את השינוי
let WATCH_T = null;
function watchApplied(version) {
  clearTimeout(WATCH_T);
  const id = CUR.id, started = Date.now();
  const tick = async () => {
    if (!CUR || CUR.id !== id) return;
    try {
      const d = (await api('/devices/' + id)).device;
      CUR.applied_version = d.applied_version; CUR.last_seen = d.last_seen;
      const m = document.getElementById('saveMsg');
      if (d.applied_version >= version) {
        // המצב שהמכשיר דיווח בפועל: כולל שינויים שנעשו בו, ומה שלא הצליח לחול
        if (d.reported?.state) { REP = d.reported; if (!DIRTY && !SAVING) adopt(REP.state); }
        if (m) m.textContent = failText() || 'הוחל במכשיר ✓';
        return;
      }
      if (Date.now() - started > 180000) { if (m) m.textContent = 'נשמר. המכשיר לא מחובר כרגע, והשינוי יוחל כשיתחבר לאינטרנט.'; return; }
    } catch {}
    WATCH_T = setTimeout(tick, 10000);
  };
  WATCH_T = setTimeout(tick, 8000);
}

async function deleteDevice() {
  const id = CUR.id, name = CUR.name ? ` (${CUR.name})` : '';
  const more = CUR.device_owner
    ? 'המכשיר רשום כמנוהל. ההגבלות יישארו בו, אבל לא תהיה שליטה עליו מהאתר. אם הוא יתחבר שוב, הוא אמור להירשם מחדש עם מספר חדש.'
    : 'המכשיר רשום בלי ניהול.';
  if (!confirm(`למחוק מהאתר את מכשיר ${id}${name}?\n\n${more}\n\nאי אפשר לבטל את המחיקה.`)) return;
  const b = document.getElementById('delBtn'); b.disabled = true;
  try {
    clearTimeout(SAVE_T); SAVE_T = null; DIRTY = false; // המכשיר נמחק, אין מה לשמור
    while (SAVING) await new Promise(r => setTimeout(r, 50));
    clearTimeout(WATCH_T); clearTimeout(MSG_T);
    await api('/devices/' + id, { method: 'DELETE' });
    if (CUR && CUR.id === id) { CUR = null; await showDevices(); }
  } catch (e) {
    if (CUR && CUR.id === id && document.getElementById('delErr')) { b.disabled = false; document.getElementById('delErr').textContent = e.message; }
  }
}

/** הקוד עצמו לא נשלח לשרת: הדפדפן מחשב את אותו גיבוב שהאפליקציה שומרת (PinManager). */
async function setDevicePin() {
  const inp = document.getElementById('newPin'), out = document.getElementById('pinMsg'), pin = inp.value;
  if (!/^\d{4,16}$/.test(pin)) { out.textContent = 'הקוד צריך להיות 4 עד 16 ספרות.'; return; }
  if (!confirm('להחליף את קוד המנהל במכשיר ' + CUR.id + '? הקוד הקודם יפסיק לעבוד.')) return;
  const id = CUR.id, b64 = (u) => btoa(String.fromCharCode(...u)), salt = crypto.getRandomValues(new Uint8Array(16)), iter = 120000;
  const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(pin), 'PBKDF2', false, ['deriveBits']);
  const hash = new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: iter }, key, 256));
  if (!CUR || CUR.id !== id) return;
  POL.pin = { salt: b64(salt), hash: b64(hash), iter, rev: Date.now() };
  inp.value = ''; out.textContent = 'הקוד החדש נשלח. הוא יחליף את הקודם כשהמכשיר יסתנכרן.';
  changed();
}

async function saveName() {
  const name = document.getElementById('devName').value.trim();
  try { await api('/devices/' + CUR.id + '/name', { method: 'PUT', body: JSON.stringify({ name }) }); CUR.name = name; renderDevice(); }
  catch (e) { const m = document.getElementById('saveMsg'); if (m) m.textContent = e.message; }
}

async function loadEvents(id) {
  let ev = [];
  try { ev = (await api('/devices/' + id + '/events')).events || []; } catch {}
  if (!CUR || CUR.id !== id) return;
  EVENTS = ev;
  renderEvents();
}

function logout() {
  clearTimeout(SAVE_T); clearTimeout(WATCH_T); clearTimeout(LIST_T); clearTimeout(MSG_T);
  TOKEN = null; CUR = null; DIRTY = false; SAVE_T = null;
  localStorage.removeItem('kosherride_token'); localStorage.removeItem('kosherride_user');
  renderWho(); show('view-login');
}

/** שם המנהל וכפתור יציאה בכותרת (נשמר גם אחרי רענון הדף). */
function renderWho() {
  const el = document.getElementById('who');
  if (!el) return;
  const u = TOKEN ? (localStorage.getItem('kosherride_user') || 'מנהל') : '';
  el.innerHTML = u ? `${esc(u)} · <a href="#" onclick="logout();return false">יציאה</a>` : '';
}

/**
 * חזרה לדף מכשיר שהיה פתוח ברקע: טוענים את המצב העדכני. אחרת שינוי שנעשה בינתיים באפליקציה היה נמחק בשמירה הבאה מהדף.
 * לא נוגעים בדף באמצע שמירה, בשיחה, או כשיש טקסט שהוקלד ועוד לא נשמר.
 */
let LOADED_AT = 0;
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && CUR?.id && TAB === 7) { loadMessages(false); return; }
  if (document.hidden || !CUR?.id || DIRTY || SAVING || Date.now() - LOADED_AT < 60000) return;
  if (document.getElementById('view-device').classList.contains('hidden')) return;
  if (typing()) return;
  goDevice(CUR.id, TAB);
});

// סגירת הלשונית לפני שהשמירה האחרונה נשלחה
window.addEventListener('beforeunload', (e) => { if (DIRTY || SAVING) { e.preventDefault(); e.returnValue = ''; } });

// אתחול
renderWho();
if (TOKEN) showDevices(); else show('view-login');
