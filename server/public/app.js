'use strict';
let TOKEN = localStorage.getItem('kosherride_token') || null;
let CUR = null; // מכשיר נוכחי + policy

// רשימת הגבלות — חייבת להתאים למזהים באפליקציה (RestrictionsManager)
const RESTRICTIONS = [
  ['מכשיר ורשת', [
    ['wifi','שינוי הגדרות Wi-Fi'],['bt_cfg','שינוי Bluetooth'],['bt','חסימת Bluetooth'],
    ['hotspot','נקודה חמה'],['roaming','נדידה'],['mobile','שינוי הגדרות רשת סלולרית'],['airplane','מצב טיסה'],
    ['net_reset','איפוס רשת'],['private_dns','Private DNS'],['vpn','הגדרות VPN (נעילת חומת אש)'],
    ['cell_broadcast','Cell Broadcast'],['nfc_beam','NFC']]],
  ['אבטחה ומערכת', [
    ['factory_reset','איפוס יצרן'],['safe_boot','מצב בטוח'],['dev_options','אפשרויות מפתח'],
    ['unknown_sources','מקורות לא מוכרים'],['install_apps','התקנת אפליקציות'],['uninstall_apps','הסרת אפליקציות'],
    ['apps_control','ניהול אפליקציות'],['credentials','תעודות אבטחה'],['physical_media','כרטיס SD'],
    ['usb','USB'],['printing','הדפסה']]],
  ['חשבונות ומשתמשים', [
    ['add_user','הוספת משתמשים'],['user_switch','החלפת משתמשים'],['accounts','חשבונות'],['managed_profile','פרופיל עבודה']]],
  ['תקשורת ומדיה', [
    ['calls','שיחות'],['sms','SMS'],['location','מיקום'],['camera','מצלמה'],['microphone','מיקרופון']]],
  ['ממשק', [
    ['screenshot','צילומי מסך'],['statusbar','שורת מצב'],['volume','עוצמת קול'],
    ['wallpaper','טפט'],['autofill','Autofill'],['keyguard','מסך נעילה']]],
];

async function api(path, opts = {}) {
  opts.headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {});
  if (TOKEN) opts.headers.Authorization = 'Bearer ' + TOKEN;
  let r;
  try { r = await fetch('/api' + path, opts); }
  catch { throw new Error('אין חיבור לשרת'); }
  const data = await r.json().catch(() => ({}));
  if (r.status === 401 && TOKEN && path !== '/auth/login') { logout(); throw new Error('פג תוקף הכניסה — היכנס שוב'); }
  if (!r.ok) { const e = new Error(data.error || 'שגיאה'); e.status = r.status; e.data = data; throw e; }
  return data;
}

function show(id) {
  ['view-login', 'view-devices', 'view-device'].forEach(v =>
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

async function showDevices() {
  await flushSave();
  show('view-devices');
  try {
    const d = await api('/devices');
    DEVICES = d.devices;
    renderDeviceList();
  } catch (e) {
    document.getElementById('deviceList').innerHTML = `<div class="err">${esc(e.message)}</div>`;
  }
}

function openByNumber() {
  const n = document.getElementById('devNum').value.trim();
  const err = document.getElementById('numErr');
  err.textContent = '';
  if (!n) { err.textContent = 'הזן מספר או שם מכשיר'; return; }
  if (/^\d+$/.test(n)) {
    openDevice(n).catch(() => { show('view-devices'); err.textContent = 'מכשיר ' + n + ' לא נמצא'; });
    return;
  }
  // חיפוש לפי שם
  const q = n.toLowerCase();
  const hits = DEVICES.filter(d => (d.name || '').toLowerCase().includes(q));
  if (hits.length === 1) {
    openDevice(hits[0].id).catch(e => { show('view-devices'); err.textContent = e.message; });
  } else if (hits.length === 0) {
    err.textContent = 'לא נמצא מכשיר בשם "' + n + '"';
  } else {
    // כמה מכשירים מתאימים — מציגים אותם ברשימה למטה
    document.getElementById('devFilter').value = n;
    renderDeviceList();
    err.textContent = 'נמצאו ' + hits.length + ' מכשירים — בחר מהרשימה למטה';
  }
}

function renderDeviceList() {
  const f = (document.getElementById('devFilter')?.value || '').trim().toLowerCase();
  const list = DEVICES.filter(dev => !f || String(dev.id).includes(f) || (dev.name || '').toLowerCase().includes(f));
  {
    const el = document.getElementById('deviceList');
    el.innerHTML = list.length ? '' : '<div class="muted">' + (DEVICES.length ? 'לא נמצאו מכשירים.' : 'אין מכשירים עדיין. מכשיר נרשם לבד ברגע שמפעילים בו הרשאת ניהול.') + '</div>';
    list.forEach(dev => {
      const div = document.createElement('div');
      div.className = 'devitem';
      div.onclick = () => openDevice(dev.id);
      div.innerHTML = `<div><b>#${esc(dev.id)}</b> ${dev.name ? '· ' + esc(dev.name) : ''}
        <div class="muted">${esc(dev.model || '')} ${dev.android ? '· Android ' + esc(dev.android) : ''}</div></div>
        <span class="chip ${dev.online ? 'on' : 'off'}">${dev.online ? 'מחובר' : 'לא מחובר'}</span>`;
      el.appendChild(div);
    });
  }
}


// ===================== דף מכשיר — זהה לאפליקציה =====================
const TABS = ['לוח בקרה', 'אפליקציות', 'חומת אש', 'סינון', 'אבחון', 'הגבלות', 'יומן'];
let TAB = 0, POL = null, REP = {}, CAT = [], EVENTS = [];
let APPQ = '', APPF = 'ALL', APPSYS = false, OPEN_APP = null, SAVE_T = null;

const esc = (x) => String(x ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const clone = (o) => JSON.parse(JSON.stringify(o || {}));

function defPolicy(p) {
  p = p || {};
  p.restrictions = p.restrictions || {};
  p.firewall = Object.assign({ enabled: false, blockWholeDevice: false, filterMode: false, defaultAllow: true }, p.firewall || {});
  p.kiosk = Object.assign({ enabled: false }, p.kiosk || {});
  p.domains = Object.assign({ mode: 'BLOCK', blocked: [], allowed: [] }, p.domains || {});
  p.domains.blocked = p.domains.blocked || []; p.domains.allowed = p.domains.allowed || [];
  p.watermark = Object.assign({ enabled: false, position: 'center' }, p.watermark || {});
  p.frp = Object.assign({ enabled: false, accounts: [] }, p.frp || {});
  p.frp.accounts = p.frp.accounts || [];
  p.mapsFilter = Object.assign({ enabled: false, extra: [] }, p.mapsFilter || {});
  p.mapsFilter.extra = p.mapsFilter.extra || [];
  p.icon = Object.assign({ hidden: false }, p.icon || {});
  p.apps = p.apps || {};
  return p;
}

/** שינוי שעוד ממתין לשמירה (700ms) נשמר מיד לפני מעבר למכשיר אחר/לרשימה — אחרת הוא אבד או נשמר למכשיר הלא נכון. */
async function flushSave() {
  if (!SAVE_T) return;
  clearTimeout(SAVE_T); SAVE_T = null;
  if (CUR && POL) await savePolicy();
}

async function openDevice(id) {
  await flushSave();
  show('view-device');
  document.getElementById('deviceBody').innerHTML = '<div class="card muted">טוען…</div>';
  const d = await api('/devices/' + id);
  CUR = d.device;
  REP = CUR.reported || {};
  CAT = Array.isArray(CUR.apps) ? CUR.apps : [];
  // אם המכשיר כבר החיל את הגרסה האחרונה — מציגים את המצב שהוא דיווח (כולל שינויים שנעשו באפליקציה).
  // אחרת — מציגים את השינויים מהאתר שעדיין ממתינים לסנכרון.
  const synced = (CUR.applied_version || 0) >= (CUR.policy_version || 0) && REP.state;
  POL = defPolicy(clone(synced ? REP.state : CUR.policy));
  CUR.policy = POL;
  TAB = 0; OPEN_APP = null; MENU_SEL = 0;
  closePicker();
  renderDevice();
  loadEvents(id);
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
  let h = `<div class="dev-head">
      <div><span class="brand">נסיעה כשרה</span> <span class="muted">· ניהול</span></div>
      <div class="dev-num">מכשיר מס' ${d.id}</div>
    </div>
    <div class="savebar-top"><span class="chip ${online ? 'on' : 'off'}">${online ? 'מחובר' : 'לא מחובר'}</span>
      <span class="muted" id="saveMsg">${pendingText()}</span></div>
    <div class="tabs">${TABS.map((t, i) => `<span class="tab ${i === TAB ? 'sel' : ''}" onclick="setTab(${i})">${t}</span>`).join('')}</div>
    <div id="tabBody"></div>`;
  document.getElementById('deviceBody').innerHTML = h;
  renderTab();
}

function pendingText() {
  if ((CUR.policy_version || 0) > (CUR.applied_version || 0))
    return 'שינויים ממתינים — יוחלו במכשיר תוך פחות מדקה (כשהוא מחובר לאינטרנט)';
  return REP.at ? 'מעודכן לפי דיווח המכשיר מ-' + new Date(REP.at).toLocaleString('he-IL') : 'המכשיר עוד לא דיווח מצב מלא';
}

function setTab(i) { closePicker(); TAB = i; renderDevice(); window.scrollTo(0, 0); }

function renderTab() {
  const el = document.getElementById('tabBody');
  if (!el) return;
  el.innerHTML = [tabDashboard, tabApps, tabFirewall, tabFiltering, tabDiag, tabRestrictions, tabLog][TAB]();
  if (TAB === 6) renderEvents();
}

// ---------- לוח בקרה ----------
function tabDashboard() {
  const d = CUR, pol = POL;
  let h = `<div class="card"><h3>מספר מכשיר ושליטה מרחוק</h3>
    <div class="big-num">${d.id}</div>
    <div class="muted">זה מספר המכשיר. כדי לשנות הגדרות מרחוק — נכנסים לאתר למכשיר לפי המספר הזה.</div>
    <div class="row"><span>סנכרון אחרון</span><span class="muted">${d.last_seen ? new Date(d.last_seen).toLocaleString('he-IL') : '—'}</span></div>
    <div class="row"><span>גרסת מדיניות</span><span class="muted">${d.policy_version} (הוחל במכשיר: ${d.applied_version})</span></div>
    <div class="grid2" style="margin-top:6px"><input type="text" id="devName" placeholder="שם למכשיר (לא חובה)" value="${esc(d.name || '')}">
      <button class="ghost" onclick="saveName()">שמור שם</button></div>
  </div>`;

  const perm = REP.overlayPermission;
  h += `<div class="card"><h3>סמל כשרות על המסך</h3>
    ${toggleRow('הצג סמל קבוע במרכז המסך',
      !pol.watermark.enabled ? 'כבוי' : (perm === false ? '<span style="color:var(--amber)">ממתין להרשאה במכשיר</span>' : '<span style="color:var(--green)">מוצג</span>'),
      pol.watermark.enabled, "tgl('watermark.enabled')")}
    <div class="muted">סמל מגן חצי-שקוף עם הכיתוב "נסיעה כשרה". לחיצות עוברות דרכו, כך שהוא לא מפריע לשימוש.</div>
    <div class="fchips" style="align-items:center"><span>מיקום:</span>
      <span class="fchip ${pol.watermark.position !== 'left' ? 'sel' : ''}" onclick="POL.watermark.position='center';changed();renderTab()">במרכז (גדול)</span>
      <span class="fchip ${pol.watermark.position === 'left' ? 'sel' : ''}" onclick="POL.watermark.position='left';changed();renderTab()">בצד שמאל (קטן)</span></div>
    ${pol.watermark.enabled && perm === false ? '<div class="muted" style="color:var(--amber)">נדרשת במכשיר הרשאה חד-פעמית: "הצגה מעל אפליקציות אחרות".</div>' : ''}
  </div>`;

  h += `<div class="card"><h3>מצב הגנה</h3>
    <div style="color:${d.device_owner ? 'var(--green)' : 'var(--amber)'};font-weight:600">
      ${d.device_owner ? 'המכשיר מנוהל כ-Device Owner.' : 'המכשיר אינו Device Owner — חלק מההגבלות לא יחולו.'}</div>
    <div class="row"><span>חומת אש</span><span class="chip ${d.firewall_on ? 'on' : 'off'}">${d.firewall_on ? 'פעילה' : 'כבויה'}</span></div>
  </div>`;

  const info = Array.isArray(REP.info) ? REP.info : [];
  h += `<div class="card"><h3>פרטי מכשיר</h3>${info.length
    ? info.map(([k, v]) => `<div class="row"><span>${esc(k)}</span><span class="muted">${esc(v)}</span></div>`).join('')
    : `<div class="row"><span>דגם</span><span class="muted">${esc(d.model || '—')}</span></div>
       <div class="row"><span>גרסת Android</span><span class="muted">${esc(d.android || '—')}</span></div>`}</div>`;
  return h;
}

// ---------- אפליקציות ----------
function appList() {
  const byPkg = {};
  CAT.forEach(a => { byPkg[a.p] = { p: a.p, l: a.l || a.p, s: !!a.s, i: a.i || null }; });
  Object.keys(POL.apps).forEach(p => { if (!byPkg[p]) byPkg[p] = { p, l: p, s: false, i: null }; });
  return Object.values(byPkg).sort((a, b) => a.l.localeCompare(b.l, 'he'));
}
function appState(p) {
  return Object.assign({ net: !!POL.firewall.defaultAllow, browser: false, home: false, hidden: false, suspended: false, noUninstall: false, pending: false }, POL.apps[p] || {});
}
function isManaged(st) { return st.hidden || st.suspended || st.noUninstall || !st.net || st.browser; }

function tabApps() {
  const all = appList();
  const q = APPQ.trim().toLowerCase();
  const list = all.filter(a => {
    const st = appState(a.p);
    if (!APPSYS && a.s && APPF !== 'SCREEN' && APPF !== 'KIOSK' && APPF !== 'PENDING') return false;
    if (q && !a.l.toLowerCase().includes(q) && !a.p.toLowerCase().includes(q)) return false;
    if (APPF === 'MANAGED') return isManaged(st);
    if (APPF === 'SCREEN') return a.x;
    if (APPF === 'KIOSK') return st.home;
    if (APPF === 'PENDING') return st.pending;
    return true;
  });
  const chip = (k, label) => `<span class="fchip ${APPF === k ? 'sel' : ''}" onclick="APPF='${k}';renderTab()">${label}</span>`;
  let h = `<input type="text" id="appQ" placeholder="חיפוש לפי שם או חבילה" value="${esc(APPQ)}" oninput="APPQ=this.value;renderAppRows()">
    <div class="fchips">${chip('ALL', 'הכל')}${chip('MANAGED', 'מנוהלות')}${chip('SCREEN', 'על המסך')}${chip('KIOSK', 'קיוסק')}${chip('PENDING', 'ממתינות לאישור')}
      <span class="fchip ${APPSYS ? 'sel' : ''}" onclick="APPSYS=!APPSYS;renderTab()">${APPSYS ? 'כולל מערכת ✓' : 'אפליקציות מערכת'}</span></div>`;
  if (!CUR.device_owner) h += '<div class="muted" style="color:var(--amber)">שים לב: ללא Device Owner פעיל, פעולות הסתרה/השעיה/מניעת הסרה לא יחולו.</div>';
  if (!all.length) h += '<div class="card muted">רשימת האפליקציות תופיע אחרי הסנכרון הראשון של המכשיר עם הגרסה החדשה של האפליקציה.</div>';
  if (APPF === 'KIOSK' && !list.length && !APPQ.trim()) h += '<div class="muted" style="color:var(--amber)">עוד לא סומנו אפליקציות למסך הבית של הקיוסק. לחץ על אפליקציה והפעל "מותר להפעלה בקיוסק".</div>';
  h += `<div class="muted" id="appCount">${list.length} אפליקציות · לחץ על שורה לפעולות</div><div id="appRows">${list.map(appRow).join('')}</div>`;
  return h;
}
function renderAppRows() {
  // חיפוש בלי לאבד את הפוקוס בשדה
  const all = appList(), q = APPQ.trim().toLowerCase();
  const list = all.filter(a => {
    const st = appState(a.p);
    if (!APPSYS && a.s && APPF !== 'SCREEN' && APPF !== 'KIOSK' && APPF !== 'PENDING') return false;
    if (q && !a.l.toLowerCase().includes(q) && !a.p.toLowerCase().includes(q)) return false;
    if (APPF === 'MANAGED') return isManaged(st);
    if (APPF === 'SCREEN') return a.x;
    if (APPF === 'KIOSK') return st.home;
    if (APPF === 'PENDING') return st.pending;
    return true;
  });
  document.getElementById('appRows').innerHTML = list.map(appRow).join('');
  document.getElementById('appCount').textContent = list.length + ' אפליקציות · לחץ על שורה לפעולות';
}
function mini(text, cls) { return `<span class="mini ${cls}">${text}</span>`; }
function appRow(a) {
  const st = appState(a.p), open = OPEN_APP === a.p, P = esc(a.p).replace(/'/g, '');
  let chips = '';
  if (st.pending) chips += mini('ממתינה לאישור', 'm-amber');
  chips += mini(st.net ? 'רשת: מותר' : 'רשת: חסום', st.net ? 'm-green' : 'm-red');
  if (st.hidden) chips += mini('מוסתרת', 'm-amber');
  if (st.suspended) chips += mini('מושעית', 'm-amber');
  if (st.noUninstall) chips += mini('חסומה להסרה', 'm-cyan');
  if (st.browser) chips += mini('דפדפן פנימי חסום', 'm-purple');
  if (st.home) chips += mini('במסך הבית', 'm-cyan');
  const icon = a.i ? `<img class="app-ic" src="data:image/png;base64,${esc(a.i)}" alt="">` : '<span class="app-ic ph"></span>';
  let h = `<div class="app-row" onclick="OPEN_APP=OPEN_APP==='${P}'?null:'${P}';renderAppRows()">
    <div class="app-top">${icon}<div><div class="app-l">${esc(a.l)}</div><div class="app-p">${esc(a.p)}</div></div></div>
    <div class="minis">${chips}</div>`;
  if (open) {
    const t = (label, key) => `<div class="row clickrow" onclick="event.stopPropagation();appTgl('${P}','${key}')"><span>${label}</span>${sw(st[key], '')}</div>`;
    h += `<div class="app-acts">${t('אפשר אינטרנט', 'net')}${t('חסום דפדפן פנימי', 'browser')}${t('מותר להפעלה בקיוסק', 'home')}
      ${t('הסתר אפליקציה', 'hidden')}${t('השעה אפליקציה', 'suspended')}${t('מנע הסרה', 'noUninstall')}
      ${st.browser ? learnBox(a.p, st) : ''}
      ${st.pending ? '<div class="muted" style="color:var(--amber)">אפליקציה חדשה — חסומה לרשת עד אישור. הפעלת "אפשר אינטרנט" מאשרת אותה.</div>' : ''}</div>`;
  }
  return h + '</div>';
}
function learnBox(p, st) {
  const P = esc(p).replace(/'/g, '');
  const list = st.browserAllow || [];
  const learning = (st.learnUntil || 0) > Date.now();
  const requested = st.learnRequest && st.learnRequest > (st.learnUntil || 0) - 5 * 60000 && !learning;
  let status;
  if (learning) status = `<span style="color:var(--amber)">מצב למידה פעיל במכשיר עד ${new Date(st.learnUntil).toLocaleTimeString('he-IL', { hour: '2-digit', minute: '2-digit' })}</span>`;
  else if (requested) status = '<span style="color:var(--amber)">בקשת למידה נשלחה — תתחיל במכשיר בסנכרון הבא</span>';
  else if (!list.length) status = '<span style="color:var(--amber)">עוד לא נלמדו כתובות — הדפדפן הפנימי עדיין לא חסום</span>';
  else status = `נלמדו ${list.length} כתובות. כל אתר אחר שייפתח מתוך האפליקציה ייחסם.`;
  return `<div class="learn-box" onclick="event.stopPropagation()">
    <div>${status}</div>
    <div class="muted">מצב למידה: 5 דקות שבהן משתמשים באפליקציה כרגיל, וכל כתובת שהיא צריכה נרשמת כמותרת. פועל במצב "סינון דומיינים", אנדרואיד 10 ומעלה.</div>
    <div>${list.map((d, i) => `<span class="tag"><b onclick="rmLearned('${P}',${i})">✕</b>${esc(d)}</span>`).join('')}</div>
    <button class="ghost" style="margin-top:6px" onclick="startLearn('${P}')">${list.length ? 'למד עוד (5 דקות)' : 'התחל למידה (5 דקות)'}</button>
  </div>`;
}
function startLearn(p) { const st = appState(p); st.learnRequest = Date.now(); POL.apps[p] = st; changed(); renderAppRows(); }
function rmLearned(p, i) { const st = appState(p); st.browserAllow = (st.browserAllow || []).slice(); st.browserAllow.splice(i, 1); POL.apps[p] = st; changed(); renderAppRows(); }

function appTgl(p, key) {
  const st = appState(p);
  st[key] = !st[key];
  if (key === 'net' && st.net) st.pending = false;
  POL.apps[p] = st;
  changed();
  renderAppRows();
}

// ---------- חומת אש ----------
function tabFirewall() {
  const f = POL.firewall;
  const allowed = REP.allowedCount ?? Object.values(POL.apps).filter(a => a.net).length;
  const blocked = REP.blockedCount ?? '—';
  return `<div class="card"><h3>חומת אש</h3>
      ${toggleRow('הגנת רשת', f.enabled ? '<span style="color:var(--green)">פעילה</span>' : 'כבויה', f.enabled, "tgl('firewall.enabled')")}
      <div class="muted">חוסמת אינטרנט לכל אפליקציה שלא אושרה. ללא Root (VPN מקומי).</div></div>
    <div class="card"><h3>מצב פעולה</h3>
      ${toggleRow(f.filterMode ? 'סינון דומיינים (DNS)' : 'חסימה לפי אפליקציה',
        f.filterMode ? 'כל האפליקציות עוברות דרך סינון הדומיינים' : 'אפליקציות לא מאושרות מנותקות לגמרי', f.filterMode, "tgl('firewall.filterMode')")}</div>
    <div class="card"><h3>ברירת מחדל לאפליקציות</h3>
      ${toggleRow(f.defaultAllow ? 'הכול מותר, חוץ ממה שחסמתי' : 'הכול חסום, חוץ ממה שאישרתי',
        f.defaultAllow ? 'חוסמים אפליקציה בלשונית "אפליקציות" ← כיבוי "אפשר אינטרנט". אפליקציות חדשות ממתינות לאישור.' : 'רק אפליקציות שהופעל להן "אפשר אינטרנט" גולשות.',
        f.defaultAllow, "tgl('firewall.defaultAllow')")}</div>
    <div class="card"><h3>חסימת אינטרנט לכל המכשיר</h3>
      ${toggleRow('נתק אינטרנט לכל האפליקציות (מצב חסימה)', '', f.blockWholeDevice, "tgl('firewall.blockWholeDevice')")}</div>
    <div class="card"><h3>סיכום</h3>
      <div class="row"><span>אפליקציות מורשות לאינטרנט</span><span style="color:var(--green)">${allowed}</span></div>
      <div class="row"><span>אפליקציות חסומות</span><span style="color:var(--red)">${blocked}</span></div></div>`;
}

// ---------- סינון ----------
function tabFiltering() {
  const pol = POL;
  const mode = (m, label) => `<span class="fchip ${pol.domains.mode === m ? 'sel' : ''}" onclick="setMode('${m}')">${label}</span>`;
  const ready = pol.firewall.enabled && pol.firewall.filterMode;
  let h = `<div class="card"><h3>מצב סינון</h3>
      <div class="fchips">${mode('BLOCK', 'רשימה שחורה (הכול מותר חוץ מ-)')}${mode('ALLOW', 'רשימה לבנה (הכול חסום חוץ מ-)')}</div>
      ${REP.upstreamDns ? `<div class="muted">שרת DNS במעלה הזרם: ${esc(REP.upstreamDns)}</div>` : ''}</div>`;
  h += `<div class="card"><h3>סינון גוגל מפות</h3>
      ${toggleRow('חסימת תמונות וסרטונים',
        !pol.mapsFilter.enabled ? 'כבוי' : (ready ? '<span style="color:var(--green)">פעיל — תמונות, סרטונים ו-Street View חסומים</span>' : '<span style="color:var(--amber)">מופעל, אך ממתין למצב \'סינון דומיינים\'</span>'),
        pol.mapsFilter.enabled, "tgl('mapsFilter.enabled')")}
      <div class="muted">המפה, החיפוש והניווט ממשיכים לעבוד. ללא Root. באנדרואיד מתחת ל-10 החסימה חלה על כל המכשיר.</div>
      ${pol.mapsFilter.enabled && !ready ? `<div class="muted" style="color:var(--amber)">הסינון עובד דרך חומת האש במצב 'סינון דומיינים'.</div>
        <button class="ghost" style="margin-top:6px" onclick="POL.firewall.filterMode=true;POL.firewall.enabled=true;changed();renderTab()">עבור למצב סינון דומיינים והפעל</button>` : ''}
    </div>`;
  h += domEditor('גוגל מפות — כתובות נוספות לחסימה', 'maps', pol.mapsFilter.extra);
  h += domEditor('דומיינים חסומים', 'blocked', pol.domains.blocked);
  h += domEditor('דומיינים מותרים', 'allowed', pol.domains.allowed);
  return h;
}
function domEditor(title, which, items) {
  return `<div class="card"><h3>${title}</h3>
    <div class="grid2"><input type="text" id="add_${which}" placeholder="example.com" onkeydown="if(event.key==='Enter')addDom('${which}')"><button onclick="addDom('${which}')">הוסף</button></div>
    <div>${items.map((d, i) => `<span class="tag"><b onclick="rmDom('${which}',${i})">✕</b>${esc(d)}</span>`).join('') || '<span class="muted">אין</span>'}</div></div>`;
}
function domArr(which) { return which === 'maps' ? POL.mapsFilter.extra : POL.domains[which]; }
function addDom(which) {
  const inp = document.getElementById('add_' + which);
  const v = inp.value.trim().toLowerCase().replace(/^https?:\/\//, '').replace(/\/.*$/, '').replace(/^\*?\./, '').replace(/^www\./, '');
  if (!v) return;
  const arr = domArr(which);
  if (!arr.includes(v)) arr.push(v);
  changed(); renderTab();
}
function rmDom(which, i) { domArr(which).splice(i, 1); changed(); renderTab(); }
function setMode(m) { POL.domains.mode = m; changed(); renderTab(); }

// ---------- אבחון ----------
const DIAG_LABEL = { SUPPORTED: ['פועל', 'on'], FAILED: ['נכשל', 'm-red'], NEEDS_DEVICE_OWNER: ['דורש Device Owner', 'm-amber'],
  NEEDS_ROOT: ['דורש Root', 'm-amber'], NEEDS_PERMISSION: ['דורש הרשאה', 'm-amber'], UNSUPPORTED: ['לא נתמך', 'off'], UNKNOWN: ['לא ידוע', 'off'] };
function tabDiag() {
  const diag = Array.isArray(REP.diag) ? REP.diag : [];
  let h = `<div class="card"><h3>אבחון יכולות</h3>${diag.length ? diag.map(r => {
    const [label, cls] = DIAG_LABEL[r.status] || [r.status, 'off'];
    return `<div class="row"><div><div>${esc(r.title)}</div>${r.detail ? `<div class="muted">${esc(r.detail)}</div>` : ''}</div><span class="chip ${cls}">${label}</span></div>`;
  }).join('') : '<div class="muted">האבחון יופיע אחרי הסנכרון הבא של המכשיר.</div>'}</div>`;
  h += `<div class="card"><h3>אייקון האפליקציה</h3>
    ${toggleRow('הסתר את אייקון האפליקציה במכשיר', POL.icon.hidden ? 'מוסתר' : 'מוצג', POL.icon.hidden, "tgl('icon.hidden')")}
    <div class="muted">כשהאייקון מוסתר, נכנסים לאפליקציה דרך הגדרות המכשיר ← אפליקציות ← נסיעה כשרה, או בקוד החייגן *#*#5374#*#*.</div></div>`;
  return h;
}

// ---------- הגבלות ----------
function tabRestrictions() {
  let h = CUR.device_owner ? '' : '<div class="card muted" style="color:var(--amber)">ההגבלות דורשות Device Owner פעיל במכשיר.</div>';
  RESTRICTIONS.forEach(([group, items]) => {
    h += `<div class="card"><h3>${group}</h3>${items.map(([key, title]) =>
      `<div class="row clickrow" onclick="tgl('restrictions.${key}')"><span>${title}</span>${sw(!!POL.restrictions[key], '')}</div>`).join('')}</div>`;
  });
  h += frpCard();
  h += `<div class="card"><h3>קיוסק ו-Launcher</h3>
    ${toggleRow('מצב קיוסק', 'מסך הבית הוא תפריט האייקונים, ורק אפליקציות מותרות ייפתחו', POL.kiosk.enabled, "tgl('kiosk.enabled')")}
    <div class="muted">מה כל אייקון פותח — בכרטיס "תפריט הקיוסק" למטה. אפליקציות עזר נוספות אפשר להתיר בלשונית "אפליקציות".</div></div>`;
  h += menuCard();
  return h;
}

// ---------- הגנת איפוס (FRP) ----------
function frpCard() {
  const f = POL.frp, supported = REP.frpSupported !== false;
  const devAccts = Array.isArray(REP.googleAccounts) ? REP.googleAccounts : [];
  const picks = devAccts.map(a => `<span class="fchip" onclick="addFrpEmail('${esc(a).replace(/'/g, '')}')">${esc(a)}</span>`).join('');
  return `<div class="card"><h3>הגנת איפוס (FRP)</h3>
    <div class="muted">אחרי איפוס להגדרות יצרן — גם דרך Recovery — המכשיר יבקש את חשבון Google שלך, כך שאיפוס לא עוקף את הסינון.</div>
    ${!supported ? '<div class="muted" style="color:var(--amber)">במכשיר הזה אין שירותי Google, ולכן FRP לא נתמך. ההגנה היא "מניעת איפוס להגדרות יצרן" בהגבלות.</div>' : ''}
    ${toggleRow('הפעל הגנת איפוס', REP.frpStatus ? 'במכשיר: ' + esc(REP.frpStatus) : '', f.enabled, "tgl('frp.enabled')")}
    <div class="grid2"><input type="text" id="frpEmail" placeholder="כתובת חשבון Google (name@gmail.com)" value="${esc(f.accounts.join(', '))}">
      <button class="ghost" onclick="saveFrp()">שמור</button></div>
    ${devAccts.length ? `<div class="muted" style="margin-top:4px">חשבונות במכשיר — הקש לבחירה:</div><div class="fchips">${picks}</div>`
      : '<div class="muted">הזן את כתובת ה-Gmail שלך. החשבון חייב להיות מחובר במכשיר (הגדרות ← חשבונות).</div>'}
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

// ---------- תפריט הקיוסק ----------
let MENU_SEL = 0, PICK_SLOT = null;
const SHORTCUT_SLOTS = [
  { id: 'home_up', title: 'קיצור: חץ למעלה' }, { id: 'home_down', title: 'קיצור: חץ למטה' },
  { id: 'home_left', title: 'קיצור: חץ שמאלה' }, { id: 'home_right', title: 'קיצור: חץ ימינה' },
];

/** השיוך הנוכחי, או null אם המכשיר עוד לא דיווח שהוא תומך בתפריט (אפליקציה ישנה). */
function menuState() {
  return POL.kiosk.menu || (REP.state && REP.state.kiosk && REP.state.kiosk.menu) || null;
}

function menuCard() {
  const menu = menuState();
  if (!menu) return `<div class="card"><h3>תפריט הקיוסק</h3>
    <div class="muted">הבחירה תופיע אחרי שהאפליקציה במכשיר תעודכן לגרסה 3.6 ומעלה ותסתנכרן.</div></div>`;
  const apps = {};
  CAT.forEach(a => { apps[a.p] = a; });
  const icons = MENU_SLOTS.map((s, i) => {
    // אותן מידות כמו באפליקציה: מסך 240x320
    const x = [10, 90, 169][i % 3] / 240 * 100, y = (50 + 61 * Math.floor(i / 3)) / 320 * 100;
    return `<img src="${i === MENU_SEL ? s.sel : s.icon}" alt="${s.title}" title="${s.title}" style="left:${x}%;top:${y}%" onclick="openPicker(${i})">`;
  }).join('');
  const rows = MENU_SLOTS.map((s, i) => {
    const pkg = menu[s.id];
    let text = '<span class="muted">לא הוגדר</span>';
    if (pkg) text = apps[pkg]
      ? `<span class="menu-app">פותח: ${esc(apps[pkg].l || pkg)}</span>`
      : `<span class="muted" style="color:var(--amber)">האפליקציה אינה זמינה (${esc(pkg)})</span>`;
    return `<div class="row clickrow menu-row" onclick="openPicker(${i})"><img src="${s.sel}" alt=""><div><div>${s.title}</div>${text}</div></div>`;
  }).join('');
  const shortcutRows = SHORTCUT_SLOTS.map((s, i) => {
    const pkg = menu[s.id];
    let text = '<span class="muted">לא הוגדר</span>';
    if (pkg) text = apps[pkg]
      ? `<span class="menu-app">פותח: ${esc(apps[pkg].l || pkg)}</span>`
      : `<span class="muted" style="color:var(--amber)">האפליקציה אינה זמינה (${esc(pkg)})</span>`;
    return `<div class="row clickrow menu-row" onclick="openShortcutPicker(${i})"><div><div>${s.title}</div>${text}</div></div>`;
  }).join('');
  const opt = (key, title, onSub, offSub) => {
    const on = POL.kiosk[key] !== false;
    return toggleRow(title, on ? onSub : offSub, on, `kioskOpt('${key}')`);
  };
  return `<div class="card"><h3>תפריט הקיוסק</h3>
    ${opt('touch', 'מגע במסך התפריט', 'פעיל — אפשר ללחוץ על האייקונים', 'כבוי — רק מקשים (בטל רק אם יש למכשיר מקשים)')}
    ${opt('noShade', 'בלי תריס התראות', 'חסום תמיד, גם מחוץ לקיוסק', 'התריס חוזר מחוץ לקיוסק')}
    <div class="muted">לחץ על אייקון (בתמונה או ברשימה) ובחר מה ייפתח ממנו.</div>
    <div class="menu-screen" style="background-image:url('${MENU_BG}')">
      <div class="menu-title">${MENU_SLOTS[MENU_SEL].title}</div>${icons}</div>
    <div class="muted" style="margin-top:10px">קיצורי מסך הבית: מה ייפתח בלחיצה על כל חץ כשהמכשיר על מסך השעון (לפני התפריט).</div>
    ${shortcutRows}
    ${rows}</div>`;
}

function openShortcutPicker(i) { openPickerFor(SHORTCUT_SLOTS[i]); }
function openPicker(i) { MENU_SEL = i; openPickerFor(MENU_SLOTS[i]); }
function openPickerFor(slot) {
  PICK_SLOT = slot;
  renderTab();
  const box = document.createElement('div');
  box.id = 'picker';
  box.className = 'picker';
  box.onclick = (e) => { if (e.target === box) closePicker(); };
  box.innerHTML = `<div class="picker-box">
    <h3>מה ייפתח מ'${PICK_SLOT.title}'?</h3>
    <input type="text" id="pickQ" placeholder="חיפוש" oninput="renderPickRows()">
    <div id="pickRows"></div>
    <div class="picker-acts"><button class="ghost" onclick="pickApp(-1)">ללא אפליקציה</button>
      <button class="ghost" onclick="closePicker()">ביטול</button></div></div>`;
  closePicker();
  document.body.appendChild(box);
  renderPickRows();
}

function pickable() {
  return CAT.filter(a => a.x && a.p !== 'com.kosherride.filter')
    .sort((a, b) => (a.l || a.p).localeCompare(b.l || b.p, 'he'));
}

function renderPickRows() {
  const el = document.getElementById('pickRows');
  if (!el) return;
  const all = pickable(), q = document.getElementById('pickQ').value.trim().toLowerCase();
  const rows = all.map((a, i) => [a, i])
    .filter(([a]) => !q || (a.l || '').toLowerCase().includes(q) || a.p.toLowerCase().includes(q))
    .map(([a, i]) => `<div class="row clickrow menu-row" onclick="pickApp(${i})">
      ${a.i ? `<img src="data:image/png;base64,${esc(a.i)}" alt="">` : '<span class="app-ic ph"></span>'}
      <div>${esc(a.l || a.p)}</div></div>`).join('');
  el.innerHTML = rows || `<div class="muted">${all.length ? 'לא נמצאו אפליקציות.' : 'רשימת האפליקציות תופיע אחרי הסנכרון הבא של המכשיר.'}</div>`;
}

function pickApp(i) {
  const app = i < 0 ? null : pickable()[i];
  POL.kiosk.menu = Object.assign({}, menuState(), { [PICK_SLOT.id]: app ? app.p : '' });
  closePicker();
  changed();
  renderTab();
}

function kioskOpt(key) { POL.kiosk[key] = POL.kiosk[key] === false; changed(); renderTab(); }

function closePicker() { document.getElementById('picker')?.remove(); }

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
function tgl(pathStr) {
  const parts = pathStr.split('.');
  let o = POL;
  for (let i = 0; i < parts.length - 1; i++) o = o[parts[i]] = o[parts[i]] || {};
  const last = parts[parts.length - 1];
  o[last] = !o[last];
  changed();
  renderTab();
}

function changed() {
  const m = document.getElementById('saveMsg');
  if (m) m.textContent = 'שומר…';
  clearTimeout(SAVE_T);
  SAVE_T = setTimeout(() => { SAVE_T = null; savePolicy(); }, 700);
}

let SAVING = false, SAVE_AGAIN = false;
async function savePolicy() {
  // שמירה אחת בכל פעם: שתי שמירות במקביל היו נשלחות עם אותה גרסת בסיס
  if (SAVING) { SAVE_AGAIN = true; return; }
  SAVING = true;
  const m = document.getElementById('saveMsg');
  const id = CUR.id;
  try {
    const r = await api('/devices/' + id + '/policy', {
      method: 'PUT', body: JSON.stringify({ policy: POL, summary: 'עדכון מהאתר', baseVersion: CUR.policy_version })
    });
    if (!CUR || CUR.id !== id) return;
    CUR.policy_version = r.version;
    if (m) m.textContent = 'נשמר · נשלח למכשיר…';
    watchApplied(r.version);
  } catch (e) {
    if (e.status === 409) {
      // בינתיים נשמר שינוי מהמכשיר: טוענים את המצב העדכני במקום לדרוס אותו
      SAVE_AGAIN = false;
      alert('בזמן שהדף היה פתוח נשמרו שינויים מהמכשיר או מחלון אחר.\nהדף ייטען מחדש עם המצב העדכני — בצע שוב את השינוי האחרון.');
      SAVING = false;
      openDevice(id).catch(() => {});
      return;
    }
    if (m) m.textContent = 'השמירה נכשלה: ' + e.message;
  } finally {
    SAVING = false;
    if (SAVE_AGAIN) { SAVE_AGAIN = false; if (CUR && CUR.id === id) savePolicy(); }
  }
}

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
      if (d.applied_version >= version) { if (m) m.textContent = 'הוחל במכשיר ✓'; return; }
      if (Date.now() - started > 180000) { if (m) m.textContent = 'נשמר · המכשיר לא מחובר כרגע — יוחל כשיתחבר לאינטרנט'; return; }
    } catch {}
    WATCH_T = setTimeout(tick, 10000);
  };
  WATCH_T = setTimeout(tick, 8000);
}

async function saveName() {
  const name = document.getElementById('devName').value.trim();
  try { await api('/devices/' + CUR.id + '/name', { method: 'PUT', body: JSON.stringify({ name }) }); CUR.name = name; renderDevice(); }
  catch (e) { const m = document.getElementById('saveMsg'); if (m) m.textContent = e.message; }
}

async function loadEvents(id) {
  try { EVENTS = (await api('/devices/' + id + '/events')).events || []; } catch { EVENTS = []; }
  renderEvents();
}

function logout() {
  closePicker(); clearTimeout(SAVE_T); clearTimeout(WATCH_T);
  TOKEN = null; CUR = null;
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

// סגירת הלשונית לפני שהשמירה האחרונה נשלחה
window.addEventListener('beforeunload', (e) => { if (SAVE_T || SAVING) { e.preventDefault(); e.returnValue = ''; } });

// אתחול
renderWho();
if (TOKEN) showDevices(); else show('view-login');
