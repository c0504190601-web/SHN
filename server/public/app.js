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
  ['view-login', 'view-devices', 'view-device', 'view-inbox', 'view-profile'].forEach(v =>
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
function unreadTotal() { return DEVICES.reduce((a, d) => a + (d.unread || 0), 0); }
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
  OPEN_SEQ++;
  clearTimeout(MSG_T);
  await flushSave();
  show('view-devices');
  try {
    const d = await api('/devices');
    DEVICES = d.devices;
    renderDeviceList(); noteUnread(); pollList(); loadRemovals(); loadUpdate(); loadProfiles();
  } catch (e) {
    document.getElementById('deviceList').innerHTML = `<div class="err">${esc(e.message)}</div>`;
    if (TOKEN) pollList(); // השרת אולי רק מתעורר: ממשיכים לנסות
  }
}

function openByNumber() {
  const n = document.getElementById('devNum').value.trim();
  const err = document.getElementById('numErr');
  err.textContent = '';
  if (!n) { err.textContent = 'מקלידים מספר או שם של מכשיר'; return; }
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
    err.textContent = 'נמצאו ' + hits.length + ' מכשירים. בוחרים מהרשימה למטה.';
  }
}

// ---------- התראות: מכשירים שדורשים טיפול ----------
let ONLY_ALERTS = false;
function alertsOf(d) {
  const a = [];
  if (d.alert_firewall) a.push(['חומת האש לא פועלת', 2]);
  if (d.alert_frp) a.push(['הגנת איפוס לא פועלת', 5]);
  if (d.alert_offline) a.push([`לא התחבר ${Math.floor((Date.now() - new Date(d.last_seen).getTime()) / 86400000)} ימים`, 0]);
  if (d.pending_apps) a.push([d.pending_apps === 1 ? 'אפליקציה מחכה לאישור' : d.pending_apps + ' אפליקציות מחכות לאישור', 1]);
  return a;
}
function openAlert(id, tab) {
  if (tab === 1) { APPF = 'PENDING'; APPQ = ''; }
  goDevice(id, tab);
}
function renderAlertsBar() {
  const n = DEVICES.filter(d => alertsOf(d).length).length;
  if (!n) ONLY_ALERTS = false;
  document.getElementById('alertsBar').innerHTML = n ? `<div class="alertbar"><b>${n === 1 ? 'מכשיר אחד דורש טיפול' : n + ' מכשירים דורשים טיפול'}</b>
    <button class="ghost" onclick="ONLY_ALERTS=!ONLY_ALERTS;renderDeviceList()">${ONLY_ALERTS ? 'הצגת כל המכשירים' : 'הצגת רק אלה'}</button></div>` : '';
}

function renderDeviceList() {
  renderAlertsBar();
  const f = (document.getElementById('devFilter')?.value || '').trim().toLowerCase();
  const list = DEVICES.filter(dev => (!ONLY_ALERTS || alertsOf(dev).length) && (!f || String(dev.id).includes(f) || (dev.name || '').toLowerCase().includes(f)));
  {
    const el = document.getElementById('deviceList');
    el.innerHTML = list.length ? '' : '<div class="muted">' + (DEVICES.length ? 'לא נמצאו מכשירים.' : 'אין מכשירים עדיין. מכשיר נרשם לבד ברגע שמפעילים בו את ניהול המכשיר.') + '</div>';
    list.forEach(dev => {
      const div = document.createElement('div');
      div.className = 'devitem';
      div.onclick = () => goDevice(dev.id);
      div.innerHTML = `<div>${plate(dev.id)} ${dev.name ? '<b>' + esc(dev.name) + '</b>' : ''}
        <div class="muted">${esc(dev.model || '')} ${dev.android ? '· Android ' + esc(dev.android) : ''}${dev.app_version ? ' · גרסה ' + esc(dev.app_version) : ''}${dev.profile_name ? ' · פרופיל ' + esc(dev.profile_name) : ''}</div>
        ${alertsOf(dev).map(([t, tab]) => `<span class="chip alertchip" onclick="event.stopPropagation();openAlert(${dev.id},${tab})">${t}</span>`).join('')}</div>
        <span style="display:flex;gap:6px;align-items:center">${unmanagedChip(dev)}${dev.unread ? `<span class="chip msgchip" onclick="event.stopPropagation();goDevice(${dev.id},7)">${dev.unread === 1 ? 'הודעה חדשה' : dev.unread + ' הודעות חדשות'}</span>` : ''}
        <span class="chip ${dev.online ? 'on' : 'off'}">${dev.online ? 'מחובר' : 'לא מחובר'}</span></span>`;
      el.appendChild(div);
    });
  }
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

// ---------- פרופילים: שום דבר לא מוחל לבד, רק בלחיצה ----------
let PROFILES = [], PBOX = null; // PBOX = החלונית הפתוחה: { id, picked, preview }
async function loadProfiles() {
  try { PROFILES = (await api('/profiles')).profiles || []; } catch { return; }
  renderProfiles();
}
// נשמר במשתנה, כי הרשימה מצוירת מחדש אחרי כל טעינה וההודעה הייתה נעלמת
let PNOTE = ['', false];
function profileMsg(t, ok) { PNOTE = [t || '', !!ok]; const m = document.getElementById('pMsg'); if (m) { m.textContent = t || ''; m.style.color = ok ? 'var(--green)' : 'var(--red)'; } }
function renderProfiles() {
  const el = document.getElementById('profiles');
  if (!el) return;
  if (PBOX && !PROFILES.some(p => p.id === PBOX.id)) PBOX = null;
  let h = '<div class="card"><h3>פרופילים</h3>';
  if (!PROFILES.length) h += '<div class="muted">פרופיל הוא הגדרות מוכנות, בשם שבוחרים, שמחילים על מכשירים בלחיצה. אפשר לבנות אותו כאן, או לשמור מכשיר קיים כפרופיל מתוך הדף שלו.</div>';
  h += PROFILES.map(p => `<div class="prow"><div><b>${esc(p.name)}</b> <span class="muted">${p.devices === 1 ? 'מכשיר אחד' : p.devices + ' מכשירים'} · עודכן ${new Date(p.updated_at).toLocaleDateString('he-IL')}</span>
      ${p.outdated ? `<div class="muted" style="color:var(--amber)">הפרופיל השתנה, ו${p.outdated === 1 ? 'מכשיר אחד עוד לא קיבל' : '-' + p.outdated + ' מכשירים עוד לא קיבלו'} את השינוי.</div>` : ''}</div>
      <div class="pbtns"><button onclick="openProfile(${p.id})">החלה על מכשירים</button>
        <button class="ghost" onclick="editProfile(${p.id})">עריכה</button><button class="ghost" onclick="deleteProfile(${p.id})">מחיקה</button></div></div>
      ${PBOX?.id === p.id ? profileBox(p) : ''}`).join('');
  h += `<button class="${PROFILES.length ? 'ghost' : ''}" style="margin-top:10px" onclick="editProfile(null)">בניית פרופיל חדש</button>`;
  el.innerHTML = h + '<div id="pMsg" class="muted" style="margin-top:6px" aria-live="polite"></div></div>';
  profileMsg(...PNOTE);
}
function profileBox() {
  if (PBOX.preview) {
    const n = PBOX.preview.filter(d => d.changes.length).length;
    return `<div class="pbox">${PBOX.preview.map(d => `<div style="margin-bottom:8px">${plate(d.id)} ${esc(d.name || '')}${changesHtml(d.changes)}</div>`).join('')}
      ${n ? `<button onclick="applyProfile()">החלה על ${n === 1 ? 'מכשיר אחד' : n + ' מכשירים'}</button>` : '<div>אין מה לשנות במכשירים האלה.</div>'}
      <button class="ghost" onclick="PBOX.preview=null;renderProfiles()">חזרה לבחירה</button></div>`;
  }
  return `<div class="pbox"><div class="muted">על אילו מכשירים להחיל?</div>
    ${DEVICES.map(d => `<label class="pick"><input type="checkbox" ${PBOX.picked.has(d.id) ? 'checked' : ''} onchange="pickDev(${d.id},this.checked)"> ${plate(d.id)} ${esc(d.name || d.model || '')}</label>`).join('')}
    <button onclick="previewProfile()">בדיקה מה ישתנה</button> <button class="ghost" onclick="PBOX=null;renderProfiles()">סגירה</button></div>`;
}
function pickDev(id, on) { if (on) PBOX.picked.add(id); else PBOX.picked.delete(id); }
function openProfile(id) {
  PNOTE = ['', false];
  // מסומנים מראש המכשירים שכבר קיבלו את הפרופיל
  PBOX = PBOX?.id === id ? null : { id, picked: new Set(PROFILES.find(p => p.id === id).device_ids), preview: null };
  renderProfiles();
}
async function previewProfile() {
  if (!PBOX.picked.size) return profileMsg('מסמנים לפחות מכשיר אחד');
  const box = PBOX;
  try {
    const r = await api(`/profiles/${box.id}/preview`, { method: 'POST', body: JSON.stringify({ deviceIds: [...box.picked] }) });
    if (PBOX !== box) return;
    PNOTE = ['', false]; box.preview = r.devices; renderProfiles();
  } catch (e) { profileMsg(e.message); }
}
async function applyProfile() {
  const { id, preview } = PBOX, target = preview.filter(d => d.changes.length).map(d => d.id);
  try {
    const r = await api(`/profiles/${id}/apply`, { method: 'POST', body: JSON.stringify({ deviceIds: target }) });
    PBOX = null;
    await showDevices(); await loadProfiles();
    profileMsg(r.failed.length ? 'לא הוחל על: ' + r.failed.join(', ') + '. מנסים שוב.' : '');
  } catch (e) { profileMsg(e.message); }
}
async function deleteProfile(id) {
  if (!confirm(`למחוק את הפרופיל "${PROFILES.find(p => p.id === id).name}"? ההגדרות במכשירים לא ישתנו.`)) return;
  try { await api('/profiles/' + id, { method: 'DELETE' }); await showDevices(); } catch (e) { profileMsg(e.message); }
}

// ---------- בניית פרופיל: אותן לשוניות כמו בדף מכשיר, אבל POL הוא הפרופיל ונשמר רק בלחיצה ----------
let PED = null; // העורך הפתוח: { id, name, from, dirty, saving }. id=null בפרופיל חדש
const PTABS = [[5, 'הגבלות'], [2, 'חומת אש'], [3, 'סינון'], [1, 'אפליקציות'], [0, 'סמל כשרות']];

async function editProfile(id, from) {
  const seq = ++OPEN_SEQ, name = PED ? PED.name : '';
  PNOTE = ['', false];
  await flushSave();
  try {
    const src = id ?? from;
    const [cat, p] = await Promise.all([api('/profiles/catalog'), src ? api('/profiles/' + src) : null]);
    if (seq !== OPEN_SEQ) return;
    PED = { id, name: id ? p.profile.name : name, from: from || '', dirty: !!name && !id, saving: false };
    CUR = { device_owner: true }; REP = {}; CAT = cat.apps; EVENTS = [];
    POL = defPolicy(clone(p?.profile.data));
    // פרופיל חדש מתחיל עם חומת אש דלוקה ונעולה: בלעדיה שום סינון לא פועל
    if (!src) { POL.firewall.enabled = true; fwLocks(); }
    TAB = PTABS[0][0]; OPEN_APP = null; APPQ = ''; APPF = 'SCREEN';
    document.getElementById('deviceBody').innerHTML = '';
    show('view-profile'); renderEditor(); window.scrollTo(0, 0);
    if (!id && !from) document.getElementById('pName').focus();
  } catch (e) { (PED ? pedMsg : profileMsg)(e.message); }
}
function renderEditor() {
  const copy = !PED.id && PROFILES.length ? `<div class="grid2" style="margin-top:8px"><label for="pFrom">להתחיל מ:</label>
      <select id="pFrom" style="flex:1;min-width:180px" onchange="pedFrom(this)"><option value="">פרופיל ריק, עם חומת אש דלוקה</option>${PROFILES.map(p => `<option value="${p.id}" ${String(p.id) === String(PED.from) ? 'selected' : ''}>העתק של ${esc(p.name)}</option>`).join('')}</select></div>` : '';
  document.getElementById('profileBody').innerHTML = `<div class="card" style="margin-top:12px"><h3>${PED.id ? 'עריכת פרופיל' : 'פרופיל חדש'}</h3>
      <label for="pName">שם הפרופיל</label>
      <input type="text" id="pName" maxlength="60" placeholder="כל שם שרוצים" value="${esc(PED.name)}" oninput="PED.name=this.value;pedDirty()">${copy}
      <div class="grid2" style="margin-top:8px"><button id="pSave" onclick="saveEditor()">שמירת הפרופיל</button><span id="pedMsg" class="muted" aria-live="polite">${PED.dirty ? 'יש שינויים שלא נשמרו.' : ''}</span></div>
      <div class="muted" style="margin-top:6px">השמירה לא משנה שום מכשיר. מחילים את הפרופיל מהרשימה.</div></div>
    <div class="tabs">${PTABS.map(([i, t]) => `<span class="tab ${i === TAB ? 'sel' : ''}" onclick="setTab(${i})">${t}</span>`).join('')}</div>
    <div id="tabBody"></div>`;
  renderTab();
}
function pedMsg(t) { const m = document.getElementById('pedMsg'); if (m) { m.textContent = t; m.style.color = 'var(--red)'; } }
function pedDirty() {
  PED.dirty = true;
  const m = document.getElementById('pedMsg');
  if (m) { m.textContent = 'יש שינויים שלא נשמרו.'; m.style.color = ''; }
}
function pedFrom(sel) {
  if (PED.touched && !confirm('להחליף את ההגדרות שכבר בחרת?')) { sel.value = PED.from; return; }
  editProfile(null, sel.value ? Number(sel.value) : undefined);
}
/** הכנסה או הוצאה של אפליקציה. אפליקציה שבחוץ לא משתנה במכשירים. */
function pedApp(p) {
  if (POL.apps[p]) delete POL.apps[p]; else POL.apps[p] = appState(p);
  changed(); renderAppRows();
}
async function saveEditor() {
  const ed = PED;
  if (ed.saving) return;
  if (!ed.name.trim()) { pedMsg('נותנים שם לפרופיל'); document.getElementById('pName').focus(); return; }
  const data = clone(POL), names = Object.fromEntries(CAT.map(a => [a.p, a.l]));
  for (const [p, a] of Object.entries(data.apps)) a.label = names[p] || a.label || p;
  ed.saving = true; ed.dirty = false; document.getElementById('pSave').disabled = true;
  try {
    await api('/profiles' + (ed.id ? '/' + ed.id : ''), { method: ed.id ? 'PUT' : 'POST', body: JSON.stringify({ name: ed.name, data }) });
    if (PED !== ed) return;
    await leaveEditor(); await loadProfiles();
    profileMsg(`הפרופיל "${ed.name.trim()}" נשמר.`, true);
  } catch (e) {
    ed.saving = false; ed.dirty = true;
    if (PED === ed) { document.getElementById('pSave').disabled = false; pedMsg(e.message); }
  }
}
async function leaveEditor() {
  PED = null; CUR = null; POL = null;
  document.getElementById('profileBody').innerHTML = '';
  await showDevices();
}
function closeEditor() {
  if (PED?.dirty && !confirm('לצאת בלי לשמור את השינויים בפרופיל?')) return;
  leaveEditor();
}

/** רשימת השינויים במילים. */
function changesHtml(list) {
  if (!list.length) return '<div class="muted">כבר תואם לפרופיל. לא ישתנה כלום.</div>';
  const rn = Object.fromEntries(RESTRICTIONS.flatMap(([, items]) => items));
  const L = [], on = list.filter(c => c.kind === 'restriction' && c.on), off = list.filter(c => c.kind === 'restriction' && !c.on);
  if (on.length) L.push(`${on.length === 1 ? 'תידלק הגבלה' : `יידלקו ${on.length} הגבלות`}: ${on.map(c => esc(rn[c.id])).join(', ')}`);
  if (off.length) L.push(`<b style="color:var(--red)">${off.length === 1 ? 'תיכבה הגבלה' : `ייכבו ${off.length} הגבלות`}: ${off.map(c => esc(rn[c.id])).join(', ')}</b>`);
  const fw = { enabled: ['חומת האש תידלק', '!חומת האש תיכבה'], filterMode: ['חומת האש תעבור לסינון אתרים', 'חומת האש תעבור לחסימה לפי אפליקציה'],
    defaultAllow: ['!ברירת המחדל: כל אפליקציה מותרת', 'ברירת המחדל: כל אפליקציה חסומה'], blockWholeDevice: ['האינטרנט ינותק לכל האפליקציות', 'האינטרנט לא יהיה מנותק לכל המכשיר'] };
  const sw = { maps: 'סינון תמונות במפות', ads: 'חסימת פרסומות', watermark: 'סמל הכשרות' }, ln = { blocked: 'אתרים חסומים', allowed: 'אתרים מותרים', maps: 'כתובות חסומות במפות' };
  const red = (t) => t[0] === '!' ? `<b style="color:var(--red)">${t.slice(1)}</b>` : t;
  for (const c of list) {
    if (c.kind === 'firewall') L.push(red(fw[c.id][c.on ? 0 : 1]));
    if (c.kind === 'mode') L.push(c.id === 'ALLOW' ? 'אתרים: הכול חסום חוץ מהמותרים' : red('!אתרים: הכול פתוח חוץ מהחסומים'));
    if (c.kind === 'switch') L.push(c.on ? 'הדלקה: ' + sw[c.id] : red('!כיבוי: ' + sw[c.id]));
    if (c.kind === 'position') L.push('סמל הכשרות יעבור ' + (c.id === 'left' ? 'לצד שמאל' : 'למרכז'));
    if (c.kind === 'list') L.push(ln[c.id] + ': ' + [c.plus.length ? 'יתווספו ' + c.plus.map(esc).join(', ') : '', c.minus.length ? 'יוסרו ' + c.minus.map(esc).join(', ') : ''].filter(Boolean).join(' · '));
  }
  const apps = list.filter(c => c.kind === 'app'), an = { net: ['אינטרנט מותר', 'אינטרנט חסום'], hidden: ['תוסתר', 'תוצג'], suspended: ['תושעה', 'השעיה תבוטל'], noUninstall: ['הסרה תיחסם', 'הסרה תתאפשר'], browser: ['דפדפן פנימי ייחסם', 'דפדפן פנימי ייפתח'] };
  if (apps.length) L.push(`<details><summary>${apps.length === 1 ? 'אפליקציה אחת תשתנה' : apps.length + ' אפליקציות ישתנו'}</summary>${apps.map(c =>
    `<div>${esc(c.label)}: ${Object.entries(c.changes).map(([k, v]) => an[k][v ? 0 : 1]).join(', ')}${c.installed ? '' : ' <span class="muted">(לא מותקנת, יחול אם יתקינו)</span>'}</div>`).join('')}</details>`);
  return '<ul class="chg">' + L.map(x => `<li>${x}</li>`).join('') + '</ul>';
}

// כרטיס הפרופיל בדף המכשיר
let DEVP = null; // תצוגה מקדימה במכשיר הפתוח: { id, changes }
function profileCard() {
  const cur = PROFILES.find(p => p.id === CUR.profile_id), u = CUR.undo_info;
  let h = `<div class="card"><h3>פרופיל</h3><div class="muted">${cur ? 'הפרופיל האחרון שהוחל כאן: <b>' + esc(cur.name) + '</b>. שינויים שעושים אחר כך במכשיר לא משנים את הפרופיל.' : 'על המכשיר הזה עוד לא הוחל פרופיל.'}</div>`;
  if (PROFILES.length) h += `<div class="grid2" style="margin-top:8px"><select id="pSel" onchange="DEVP=null;document.getElementById('pPrev').innerHTML=''">${PROFILES.map(p => `<option value="${p.id}" ${p.id === (DEVP?.id ?? CUR.profile_id) ? 'selected' : ''}>${esc(p.name)}</option>`).join('')}</select>
      <button onclick="devPreview()">בדיקה מה ישתנה</button></div><div id="pPrev">${DEVP ? devPrevHtml() : ''}</div>`;
  h += `<div class="pbtns" style="margin-top:8px"><button class="ghost" onclick="saveAsProfile()">שמירה כפרופיל חדש</button>
    ${cur ? `<button class="ghost" onclick="updateProfileFrom(${cur.id})">עדכון "${esc(cur.name)}" לפי המכשיר הזה</button>` : ''}
    ${u ? '<button class="ghost" onclick="undoProfile()">חזרה למצב שלפני הפרופיל</button>' : ''}</div>`;
  return h + '<div id="dpMsg" class="muted" style="color:var(--red)" aria-live="polite"></div></div>';
}
function devMsg(t) { const m = document.getElementById('dpMsg'); if (m) m.textContent = t || ''; }
function devPrevHtml() {
  return `<div class="pbox">${changesHtml(DEVP.changes)}${DEVP.changes.length ? '<button onclick="devApply()">החלת הפרופיל</button>' : ''}</div>`;
}
async function devPreview() {
  const id = Number(document.getElementById('pSel').value), dev = CUR.id;
  try {
    await flushSave(); // שינוי שעוד לא נשמר נכנס לחשבון
    const r = await api(`/profiles/${id}/preview`, { method: 'POST', body: JSON.stringify({ deviceIds: [dev] }) });
    if (!CUR || CUR.id !== dev || !document.getElementById('pPrev')) return;
    DEVP = { id, changes: r.devices[0]?.changes || [] };
    document.getElementById('pPrev').innerHTML = devPrevHtml();
  } catch (e) { devMsg(e.message); }
}
async function devAction(run) {
  const dev = CUR.id;
  try { await flushSave(); await run(dev); await loadProfiles(); DEVP = null; if (CUR && CUR.id === dev) goDevice(dev); } catch (e) { devMsg(e.message); }
}
function devApply() {
  const id = DEVP.id;
  devAction(async (dev) => {
    const r = await api(`/profiles/${id}/apply`, { method: 'POST', body: JSON.stringify({ deviceIds: [dev] }) });
    if (r.failed.length) throw new Error('המכשיר שמר שינוי בדיוק עכשיו. מנסים שוב.');
  });
}
function undoProfile() {
  const u = CUR.undo_info;
  if (!confirm(`לחזור להגדרות שהיו לפני הפרופיל "${u.name}" (${new Date(u.at).toLocaleString('he-IL')})? גם שינויים שנעשו מאז יתבטלו.`)) return;
  devAction((dev) => api('/profiles/undo/' + dev, { method: 'POST' }));
}
function saveAsProfile() {
  const name = prompt('שם לפרופיל, למשל "רגיל" או "מחמיר"');
  if (name === null) return;
  devAction((dev) => api('/profiles', { method: 'POST', body: JSON.stringify({ name, deviceId: dev }) }));
}
function updateProfileFrom(id) {
  if (!confirm('להחליף את תוכן הפרופיל בהגדרות של המכשיר הזה? מכשירים אחרים לא ישתנו עד שתחיל עליהם שוב.')) return;
  devAction((dev) => api('/profiles/' + id, { method: 'PUT', body: JSON.stringify({ deviceId: dev }) }));
}

async function loadRemovals() {
  const el = document.getElementById('removals');
  if (!el) return;
  try {
    const r = (await api('/removals')).removals || [];
    el.innerHTML = r.length ? `<div class="card"><h3>נמחקו אוטומטית</h3>
      <div class="muted">מכשירים שדיווחו יותר מיממה שאין להם הרשאות ניהול (MDM). מכשיר שהניהול יחזור אליו יירשם מחדש עם מספר חדש.</div>
      ${r.slice(0, 10).map(x => `<div class="row"><span>${plate(x.device_id)} ${x.name ? esc(x.name) : ''} <span class="muted">${esc(x.model || '')}</span></span>
        <span class="muted">${new Date(x.removed_at).toLocaleString('he-IL')}</span></div>`).join('')}</div>` : '';
  } catch { el.innerHTML = ''; }
}

// ===================== כל ההודעות =====================
async function showInbox() {
  OPEN_SEQ++;
  await flushSave();
  clearTimeout(MSG_T);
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
const IL_FLAG = '<svg viewBox="0 0 22 16" aria-hidden="true"><rect width="22" height="16" fill="#fff"/><rect y="1.6" width="22" height="2.2" fill="#0038B8"/><rect y="12.2" width="22" height="2.2" fill="#0038B8"/><path d="M11 4.6l2.4 4.2h-4.8z M11 11.4l-2.4-4.2h4.8z" fill="none" stroke="#0038B8" stroke-width=".9"/></svg>';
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

/** שינוי שעוד ממתין לשמירה (700ms) נשמר מיד לפני מעבר למכשיר אחר/לרשימה — אחרת הוא אבד או נשמר למכשיר הלא נכון. */
async function flushSave() {
  // שמירה שכבר בדרך: מחכים לה, אחרת השמירה שאחריה הייתה הולכת לאיבוד כשעוברים מכשיר
  const pending = !!SAVE_T;
  clearTimeout(SAVE_T); SAVE_T = null;
  while (SAVING) await new Promise(r => setTimeout(r, 50));
  if (pending && CUR && POL) await savePolicy();
}

/** פתיחת מכשיר מרשימה: אם נכשלה (למשל המכשיר נמחק) חוזרים לרשימה עם הסבר, ולא נתקעים על "טוען…". */
function goDevice(id, tab) {
  openDevice(id, tab).catch(async (e) => {
    if (!TOKEN) return;
    await showDevices();
    document.getElementById('numErr').textContent = 'מכשיר ' + id + ': ' + e.message;
  });
}

let OPEN_SEQ = 0;
async function openDevice(id, tab) {
  const seq = ++OPEN_SEQ;
  await flushSave();
  PED = null;
  document.getElementById('profileBody').innerHTML = '';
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
  CUR.policy = POL;
  TAB = Number.isInteger(tab) ? tab : 0; OPEN_APP = null; DEVP = null;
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
  if (PED) return renderEditor();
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

function pendingText() {
  if ((CUR.policy_version || 0) > (CUR.applied_version || 0))
    return 'שינויים ממתינים. הם יוחלו במכשיר תוך פחות מדקה, כשהוא מחובר לאינטרנט.';
  return REP.at ? 'מעודכן לפי דיווח המכשיר מ-' + new Date(REP.at).toLocaleString('he-IL') : 'המכשיר עוד לא דיווח מצב מלא';
}

function setTab(i) { TAB = i; renderDevice(); window.scrollTo(0, 0); }

function renderTab() {
  const el = document.getElementById('tabBody');
  if (!el) return;
  el.innerHTML = [PED ? watermarkCard : tabDashboard, tabApps, tabFirewall, tabFiltering, tabDiag, tabRestrictions, tabLog, tabMessages][TAB]();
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
    const r = await api('/devices/' + id + '/messages');
    if (!CUR || CUR.id !== id) return;
    MSGS = r.messages || [];
    const d = DEVICES.find(x => x.id === id);
    if (d && d.unread) { d.unread = 0; noteUnread(); if (first) renderDevice(); }
    renderMessages();
  } catch {}
  if (TAB === 7) MSG_T = setTimeout(() => loadMessages(false), 8000);
}
async function sendMessage() {
  const t = document.getElementById('msgText'), err = document.getElementById('msgErr');
  const body = t.value.trim();
  if (!body) { err.textContent = 'כותבים הודעה לפני השליחה'; return; }
  err.textContent = '';
  try {
    const r = await api('/devices/' + CUR.id + '/messages', { method: 'POST', body: JSON.stringify({ body }) });
    MSGS.push(r.message); t.value = ''; renderMessages();
    const box = document.getElementById('msgBox'); if (box) box.scrollTop = box.scrollHeight;
  } catch (e) { err.textContent = e.message; }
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

  h += profileCard();

  h += watermarkCard();

  h += `<div class="card"><h3>מצב הגנה</h3>
    <div style="color:${d.device_owner ? 'var(--green)' : 'var(--amber)'};font-weight:600">
      ${d.device_owner ? 'המכשיר מנוהל. ההגבלות והחסימות פעילות.' : 'ניהול המכשיר לא מופעל, ולכן רוב ההגבלות לא יחולו.'}</div>
    <div class="row"><span>חומת אש</span><span class="chip ${d.firewall_on ? 'on' : 'off'}">${d.firewall_on ? 'פעילה' : 'כבויה'}</span></div>
  </div>`;

  const info = Array.isArray(REP.info) ? REP.info : [];
  h += `<div class="card"><h3>פרטי מכשיר</h3>${info.length
    ? info.map(([k, v]) => `<div class="row"><span>${esc(k)}</span><span class="muted">${esc(v)}</span></div>`).join('')
    : `<div class="row"><span>דגם</span><span class="muted">${esc(d.model || '—')}</span></div>
       <div class="row"><span>גרסת אנדרואיד</span><span class="muted">${esc(d.android || '—')}</span></div>`}</div>`;
  return h;
}

function watermarkCard() {
  const pol = POL;
  const perm = REP.overlayPermission;
  return `<div class="card"><h3>סמל כשרות על המסך</h3>
    ${toggleRow('הצג סמל קבוע על המסך',
      !pol.watermark.enabled ? 'כבוי' : (perm === false ? '<span style="color:var(--amber)">ממתין להרשאה במכשיר</span>' : '<span style="color:var(--green)">מוצג</span>'),
      pol.watermark.enabled, "tgl('watermark.enabled')")}
    <div class="muted">סמל מגן שקוף למחצה עם הכיתוב "נסיעה כשרה". הוא לא חוסם לחיצות ולא מפריע לשימוש.</div>
    <div class="fchips" style="align-items:center"><span>מיקום:</span>
      <span class="fchip ${pol.watermark.position !== 'left' ? 'sel' : ''}" onclick="POL.watermark.position='center';changed();renderTab()">במרכז, גדול</span>
      <span class="fchip ${pol.watermark.position === 'left' ? 'sel' : ''}" onclick="POL.watermark.position='left';changed();renderTab()">בצד שמאל, קטן</span></div>
    ${pol.watermark.enabled && perm === false ? '<div class="muted" style="color:var(--amber)">צריך לאשר במכשיר פעם אחת את ההרשאה "הצגה מעל אפליקציות אחרות".</div>' : ''}
  </div>`;
}

// ---------- אפליקציות ----------
function appList() {
  const byPkg = {};
  // x = יש לאפליקציה אייקון במסך (משמש את המסנן "על המסך")
  CAT.forEach(a => { byPkg[a.p] = { p: a.p, l: a.l || a.p, s: !!a.s, x: !!a.x, i: a.i || null }; });
  Object.keys(POL.apps).forEach(p => { if (!byPkg[p]) byPkg[p] = { p, l: POL.apps[p]?.label || p, s: false, x: false, i: null }; });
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
    if (APPF === 'MANAGED') return PED ? !!POL.apps[a.p] : isManaged(st);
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
  let h = `<input type="text" id="appQ" placeholder="חיפוש לפי שם או חבילה" value="${esc(APPQ)}" oninput="APPQ=this.value;renderAppRows()">
    <div class="fchips">${chip('ALL', 'הכל')}${chip('MANAGED', PED ? 'בפרופיל' : 'מנוהלות')}${chip('SCREEN', 'במסך הבית')}${PED ? '' : chip('PENDING', 'ממתינות לאישור')}</div>`;
  if (PED) h += '<div class="card muted">הרשימה כוללת את האפליקציות מכל המכשירים. הפרופיל קובע רק לאפליקציות שנכנסו אליו, והאחרות נשארות בכל מכשיר כמו שהן.</div>';
  if (!CUR.device_owner) h += '<div class="muted" style="color:var(--amber)">ניהול המכשיר לא מופעל, ולכן הסתרה, השעיה ומניעת הסרה לא יחולו.</div>';
  if (!all.length) h += '<div class="card muted">' + (PED ? 'האפליקציות יופיעו כאן אחרי שמכשיר אחד לפחות יתחבר לאתר.' : 'רשימת האפליקציות תופיע אחרי הסנכרון הראשון של המכשיר עם הגרסה החדשה של האפליקציה.') + '</div>';
  h += `<div class="muted" id="appCount">${list.length} אפליקציות. לוחצים על אפליקציה כדי לשנות אותה.</div><div id="appRows">${list.map(appRow).join('')}</div>`;
  return h;
}
function renderAppRows() {
  // חיפוש בלי לאבד את הפוקוס בשדה
  const all = appList(), q = APPQ.trim().toLowerCase();
  const list = filterApps(all, q);
  document.getElementById('appRows').innerHTML = list.map(appRow).join('');
  document.getElementById('appCount').textContent = list.length + ' אפליקציות. לוחצים על אפליקציה כדי לשנות אותה.';
}
function mini(text, cls) { return `<span class="mini ${cls}">${text}</span>`; }
function appRow(a) {
  const st = appState(a.p), open = OPEN_APP === a.p, P = jsArg(a.p), out = PED && !POL.apps[a.p];
  let chips = '';
  if (st.pending) chips += mini('ממתינה לאישור', 'm-amber');
  chips += mini(st.net ? 'רשת: מותר' : 'רשת: חסום', st.net ? 'm-green' : 'm-red');
  if (st.hidden) chips += mini('מוסתרת', 'm-amber');
  if (st.suspended) chips += mini('מושעית', 'm-amber');
  if (st.noUninstall) chips += mini('חסומה להסרה', 'm-cyan');
  if (st.browser) chips += mini('דפדפן פנימי חסום', 'm-purple');
  if (out) chips = mini('לא בפרופיל', 'm-none');
  const icon = a.i ? `<img class="app-ic" src="data:image/png;base64,${esc(a.i)}" alt="">` : '<span class="app-ic ph"></span>';
  let h = `<div class="app-row" onclick="OPEN_APP=OPEN_APP==='${P}'?null:'${P}';renderAppRows()">
    <div class="app-top">${icon}<div><div class="app-l">${esc(a.l)}</div><div class="app-p">${esc(a.p)}</div></div></div>
    <div class="minis">${chips}</div>`;
  if (open) {
    const t = (label, key) => `<div class="row clickrow" onclick="event.stopPropagation();appTgl('${P}','${key}')"><span>${label}</span>${sw(st[key], '')}</div>`;
    h += `<div class="app-acts">${t('אינטרנט', 'net')}${t('חסימת דפדפן פנימי', 'browser')}
      ${t('הסתרה מהמסך', 'hidden')}${t('השעיה (לא נפתחת)', 'suspended')}${t('מניעת הסרה', 'noUninstall')}
      ${st.browser ? learnBox(a.p, st) : ''}
      ${PED ? `<div onclick="event.stopPropagation()" style="margin-top:8px"><button class="ghost" onclick="pedApp('${P}')">${out ? 'הכנסה לפרופיל' : 'הוצאה מהפרופיל'}</button></div>` : ''}
      ${st.pending ? '<div class="muted" style="color:var(--amber)">אפליקציה חדשה. היא חסומה לאינטרנט עד שמדליקים לה "אינטרנט".</div>' : ''}</div>`;
  }
  return h + '</div>';
}
function learnBox(p, st) {
  const P = jsArg(p);
  const list = st.browserAllow || [];
  if (PED) return `<div class="learn-box" onclick="event.stopPropagation()">
    <div>${list.length ? `${list.length} כתובות מותרות יעברו עם הפרופיל.` : 'אין בפרופיל כתובות מותרות. כל מכשיר ישתמש בכתובות שנלמדו בו.'}</div>
    <div class="muted">הלמידה נעשית בדף של מכשיר. במכשיר שעוד לא למד כתובות, הדפדפן הפנימי לא נחסם.</div>
    <div>${list.map((d, i) => `<span class="tag"><b onclick="rmLearned('${P}',${i})">✕</b>${esc(d)}</span>`).join('')}</div></div>`;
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
function setFwMode(filter) { POL.firewall.filterMode = filter; changed(); renderTab(); }
function tabFirewall() {
  const f = POL.firewall;
  const allowed = REP.allowedCount ?? Object.values(POL.apps).filter(a => a.net).length;
  const blocked = REP.blockedCount ?? '—';
  const mode = (on, label, val) => `<span class="fchip ${on ? 'sel' : ''}" onclick="setFwMode(${val})">${label}</span>`;
  return `<div class="card"><h3>חומת אש</h3>
      ${toggleRow('הגנת רשת', f.enabled ? '<span style="color:var(--green)">פעילה. אפליקציות לא מורשות חסומות.</span>' : 'כבויה', f.enabled, "tgl('firewall.enabled')")}
      <div class="muted">חומת האש פועלת בתוך הטלפון, בלי רוט. אילו אפליקציות גולשות קובעים בלשונית "אפליקציות".</div></div>
    <div class="card"><h3>מצב פעולה</h3>
      <div class="fchips">${mode(f.filterMode, 'סינון אתרים (מומלץ)', true)}${mode(!f.filterMode, 'חסימה לפי אפליקציה', false)}</div>
      <div class="muted">${f.filterMode
        ? 'חוסם אפליקציות לא מורשות, וגם מסנן אתרים, פרסומות, גוגל מפות ודפדפן פנימי.'
        : 'חוסם את האינטרנט לאפליקציות לא מורשות בלבד. סינון אתרים, פרסומות ומפות לא פועלים במצב הזה.'}</div></div>
    <div class="card"><h3>ברירת מחדל לאפליקציות</h3>
      ${toggleRow(f.defaultAllow ? 'הכול מותר, חוץ ממה שחסמתי' : 'הכול חסום, חוץ ממה שאישרתי',
        f.defaultAllow ? 'חוסמים אפליקציה בלשונית "אפליקציות". אפליקציה חדשה חסומה עד שמאשרים אותה.' : 'גולשות רק אפליקציות שהודלק להן "אינטרנט" בלשונית "אפליקציות".',
        f.defaultAllow, "tgl('firewall.defaultAllow')")}</div>
    <div class="card"><h3>חסימת אינטרנט לכל המכשיר</h3>
      ${f.filterMode && !f.blockWholeDevice
        ? `<div class="row"><div><div>ניתוק האינטרנט לכל האפליקציות</div><div class="muted">רק במצב "חסימה לפי אפליקציה". האפליקציה נשארת מחוברת לאתר הניהול.</div></div><span class="sw" style="opacity:.4;cursor:not-allowed"><span class="k"></span></span></div>`
        : toggleRow('ניתוק האינטרנט לכל האפליקציות', 'רק במצב "חסימה לפי אפליקציה". האפליקציה נשארת מחוברת לאתר הניהול.', f.blockWholeDevice, "tgl('firewall.blockWholeDevice')")}</div>
    ${PED ? '' : `<div class="card"><h3>סיכום</h3>
      <div class="row"><span>מורשות לאינטרנט</span><span style="color:var(--green)">${esc(allowed)}</span></div>
      <div class="row"><span>חסומות</span><span style="color:var(--red)">${esc(blocked)}</span></div>
      <div class="muted">אנדרואיד מריץ VPN אחד בכל רגע, ולכן אפליקציית VPN אחרת תנתק את חומת האש.</div></div>`}`;
}

// ---------- סינון ----------
/** כשחומת האש כבויה או לא במצב סינון: הסבר וכפתור שמתקן (כמו באפליקציה). */
function filterFix() {
  const f = POL.firewall;
  if (f.enabled && f.filterMode) return '';
  return `<div class="muted" style="color:var(--amber);margin-top:6px">${!f.enabled ? 'חומת האש כבויה, ולכן הסינון לא פועל.' : 'חומת האש במצב "חסימה לפי אפליקציה", ולכן הסינון לא פועל.'}</div>
    <button class="ghost" style="margin-top:6px" onclick="if(!POL.firewall.enabled)fwLocks();POL.firewall.filterMode=true;POL.firewall.enabled=true;changed();renderTab()">הדלקת חומת האש במצב סינון אתרים</button>`;
}
function tabFiltering() {
  const pol = POL;
  const mode = (m, label) => `<span class="fchip ${pol.domains.mode === m ? 'sel' : ''}" onclick="setMode('${m}')">${label}</span>`;
  const ready = pol.firewall.enabled && pol.firewall.filterMode;
  let h = `<div class="card"><h3>מצב סינון</h3>
      <div class="muted">פועל כשחומת האש דלוקה במצב "סינון אתרים".</div>
      <div class="fchips">${mode('BLOCK', 'הכול פתוח חוץ מהחסומים')}${mode('ALLOW', 'הכול חסום חוץ מהמותרים')}</div>
      ${filterFix()}</div>`;
  h += `<div class="card"><h3>חסימת פרסומות</h3>
      ${toggleRow('חסימת פרסומות בתוך אפליקציות',
        !pol.adBlock.enabled ? 'כבוי' : (ready ? '<span style="color:var(--green)">פעיל: שרתי פרסום חסומים בכל האפליקציות</span>' : '<span style="color:var(--amber)">מופעל, אבל חומת האש לא במצב "סינון אתרים"</span>'),
        pol.adBlock.enabled, "toggleAds()")}
      <div class="muted">חל על כל האפליקציות. מקום הפרסומת יכול להישאר ריק. אם אפליקציה מפסיקה לעבוד, מוסיפים את הכתובת שלה ל"אתרים מותרים". פרסומות בתוך סרטונים לא נחסמות.</div>
      ${pol.adBlock.enabled ? filterFix() : ''}
    </div>`;
  h += `<div class="card"><h3>סינון גוגל מפות</h3>
      ${toggleRow('חסימת תמונות וסרטונים',
        !pol.mapsFilter.enabled ? 'כבוי' : (ready ? '<span style="color:var(--green)">פעיל: תמונות, סרטונים ו-Street View חסומים</span>' : '<span style="color:var(--amber)">מופעל, אבל חומת האש לא במצב "סינון אתרים"</span>'),
        pol.mapsFilter.enabled, "toggleMaps()")}
      <div class="muted">המפה, החיפוש והניווט ממשיכים לעבוד. באנדרואיד מתחת ל-10 החסימה חלה על כל המכשיר.</div>
      ${pol.mapsFilter.enabled ? filterFix() : ''}
    </div>`;
  h += domEditor('גוגל מפות: כתובות נוספות לחסימה', 'maps', pol.mapsFilter.extra);
  h += domEditor('אתרים חסומים', 'blocked', pol.domains.blocked);
  h += domEditor('אתרים מותרים', 'allowed', pol.domains.allowed);
  h += `<div class="card"><div class="muted">סינון האתרים לא תופס אפליקציה שמתחברת ישירות לכתובת מספרית. כדי לחסום אפליקציה כזו לגמרי, מכבים לה את האינטרנט בלשונית "אפליקציות".</div></div>`;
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
  // כמו באפליקציה: בלי http://, בלי נתיב, בלי פורט ובלי www.
  const v = inp.value.trim().toLowerCase().replace(/^https?:\/\//, '').replace(/[\/?#].*$/, '').replace(/:\d+$/, '')
    .replace(/^\*?\./, '').replace(/^www\./, '').replace(/\.+$/, '');
  if (!v || !v.includes('.') || !/^[\p{L}\p{N}.-]+$/u.test(v)) { inp.select(); return; }
  const arr = domArr(which);
  if (!arr.includes(v)) arr.push(v);
  changed(); renderTab();
}
function rmDom(which, i) { domArr(which).splice(i, 1); changed(); renderTab(); }
function setMode(m) { POL.domains.mode = m; changed(); renderTab(); }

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
  h += PED ? '<div class="card muted">הגנת איפוס (FRP) וחשבון Google נקבעים בכל מכשיר בנפרד.</div>' : frpCard();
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
function fwLocks() { POL.restrictions.vpn = true; POL.restrictions.private_dns = true; }
/** חסימת פרסומות עובדת דרך חומת האש במצב סינון — הדלקה שלה מדליקה גם אותה. */
function toggleAds() {
  POL.adBlock.enabled = !POL.adBlock.enabled;
  if (POL.adBlock.enabled) { if (!POL.firewall.enabled) fwLocks(); POL.firewall.enabled = true; POL.firewall.filterMode = true; }
  changed();
  renderTab();
}

/** סינון מפות עובד רק דרך חומת האש במצב סינון — הדלקה שלו מדליקה גם אותה. */
function toggleMaps() {
  POL.mapsFilter.enabled = !POL.mapsFilter.enabled;
  if (POL.mapsFilter.enabled) { if (!POL.firewall.enabled) fwLocks(); POL.firewall.enabled = true; POL.firewall.filterMode = true; }
  changed();
  renderTab();
}

function tgl(pathStr) {
  const parts = pathStr.split('.');
  let o = POL;
  for (let i = 0; i < parts.length - 1; i++) o = o[parts[i]] = o[parts[i]] || {};
  const last = parts[parts.length - 1];
  o[last] = !o[last];
  if (pathStr === 'firewall.enabled' && o[last]) fwLocks();
  changed();
  renderTab();
}

function changed() {
  if (PED) { PED.touched = true; return pedDirty(); }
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
      alert('בזמן שהדף היה פתוח נשמרו שינויים מהמכשיר או מחלון אחר.\nהדף ייטען מחדש עם המצב העדכני. אחר כך עושים שוב את השינוי האחרון.');
      SAVING = false;
      goDevice(id, TAB);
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
      if (Date.now() - started > 180000) { if (m) m.textContent = 'נשמר. המכשיר לא מחובר כרגע, והשינוי יוחל כשיתחבר לאינטרנט.'; return; }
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
  let ev = [];
  try { ev = (await api('/devices/' + id + '/events')).events || []; } catch {}
  if (!CUR || CUR.id !== id) return;
  EVENTS = ev;
  renderEvents();
}

function logout() {
  clearTimeout(SAVE_T); clearTimeout(WATCH_T); clearTimeout(LIST_T); clearTimeout(MSG_T);
  TOKEN = null; CUR = null; PED = null;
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
window.addEventListener('beforeunload', (e) => { if (SAVE_T || SAVING || PED?.dirty) { e.preventDefault(); e.returnValue = ''; } });

// אתחול
renderWho();
if (TOKEN) showDevices(); else show('view-login');
