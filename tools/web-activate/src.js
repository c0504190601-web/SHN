// הפעלת ניהול המכשיר (Device Owner) בלחיצה — מהמחשב או מטלפון אחר, דרך כבל USB וכרום (WebUSB).
// עובד עם "ניפוי באגים ב-USB" רגיל. אין התקנות ואין פקודות.
// נבנה לקובץ אחד: npm run build  →  server/public/activate.js
import { Adb, AdbDaemonTransport } from "@yume-chan/adb";
import { AdbDaemonWebUsbDeviceManager } from "@yume-chan/adb-daemon-webusb";
import AdbWebCredentialStore from "@yume-chan/adb-credential-web";

const PKG = "com.kosherride.filter";
const ADMIN = `${PKG}/.admin.AdminReceiver`;

const $ = (id) => document.getElementById(id);
let adb = null;
let done = false; // המכשיר כבר מנוהל — אין מה להפעיל

function log(text, kind = "") {
  const line = document.createElement("div");
  line.className = "line " + kind;
  line.textContent = text;
  $("log").appendChild(line);
  $("log").scrollTop = $("log").scrollHeight;
}
function step(n) {
  document.querySelectorAll(".step").forEach((s) => s.classList.toggle("now", s.dataset.n === String(n)));
}
function busy(on) {
  $("connect").disabled = on;
  $("activate").disabled = on || !adb || done;
}
async function sh(cmd) {
  return (await adb.subprocess.noneProtocol.spawnWaitText(cmd)).trim();
}

async function connect() {
  $("log").innerHTML = "";
  adb = null; done = false;
  const manager = AdbDaemonWebUsbDeviceManager.BROWSER;
  if (!manager) {
    log("הדפדפן הזה לא יכול להתחבר לטלפון. פתח את הדף בגוגל כרום (במחשב, או בטלפון אחר עם כבל OTG).", "bad");
    return;
  }
  busy(true);
  try {
    log("בחר את הטלפון ברשימה שנפתחה ולחץ \"התחברות\"…");
    const device = await manager.requestDevice();
    if (!device) { log("לא נבחר מכשיר.", "warn"); return; }
    let connection;
    try {
      connection = await device.connect();
    } catch (e) {
      log("הטלפון תפוס על ידי תוכנה אחרת במחשב (למשל ADB או תוכנת ניהול טלפון).", "bad");
      log("סגור אותה (או הרץ בשורת הפקודה: adb kill-server), נתק וחבר את הכבל, ונסה שוב.", "bad");
      return;
    }
    log("מחובר. עכשיו מסתכלים על מסך הטלפון: אם מופיע חלון \"לאפשר ניפוי באגים ב-USB?\", מסמנים \"אפשר תמיד ממחשב זה\" ולוחצים \"אישור\".", "warn");
    const credentialStore = new AdbWebCredentialStore("נסיעה כשרה");
    const transport = await AdbDaemonTransport.authenticate({ serial: device.serial, connection, credentialStore });
    adb = new Adb(transport);
    const model = await sh("getprop ro.product.model");
    const sdk = await sh("getprop ro.build.version.sdk");
    log(`מחובר ל-${model} (Android API ${sdk}) ✓`, "ok");
    step(3);
    await precheck();
  } catch (e) {
    log("החיבור נכשל: " + (e?.message || e), "bad");
    log("ודא ש\"ניפוי באגים ב-USB\" דלוק, נתק וחבר את הכבל, ונסה שוב.", "bad");
  } finally {
    busy(false);
  }
}

/** בדיקות לפני ההפעלה — כדי לדעת מראש מה יחסום, ולא לגלות רק מהודעת שגיאה. */
async function precheck() {
  let ok = true;
  let soft = false; // בעיה שכמעט תמיד חוסמת, אבל נותנים לאנדרואיד להכריע
  const path = await sh(`pm path ${PKG}`);
  if (!path.includes("package:")) {
    log("✗ האפליקציה \"נסיעה כשרה\" לא מותקנת בטלפון. התקן אותה קודם.", "bad");
    ok = false;
  } else log("✓ האפליקציה מותקנת", "ok");

  const owner = await currentOwner();
  if (owner === PKG) {
    log("✓ הטלפון כבר מנוהל על ידי נסיעה כשרה. אין צורך להפעיל שוב.", "ok");
    done = true;
    step(4);
    return "done";
  }
  if (owner) {
    log(`✗ הטלפון כבר מנוהל על ידי תוכנה אחרת (${owner}). צריך להסיר אותה קודם.`, "bad");
    ok = false;
  }

  const acc = await sh("dumpsys account");
  const accTypes = [...acc.matchAll(/Account \{name=[^,]*, type=([^}]+)\}/g)].map((m) => m[1]);
  if (accTypes.length) {
    const names = [...new Set(accTypes)].map(friendlyAccount).join(", ");
    log(`✗ יש בטלפון ${accTypes.length} חשבונות (${names}). אנדרואיד מאפשר להפעיל ניהול רק כשאין חשבונות.`, "bad");
    log("  הגדרות ← חשבונות (או \"משתמשים וחשבונות\") ← הסר כל חשבון. אחרי ההפעלה אפשר להחזיר אותם.", "bad");
    soft = true; // לא חוסמים לגמרי: יש חשבונות מיוחדים שאנדרואיד כן מתיר — ההפעלה עצמה תכריע
  } else log("✓ אין חשבונות בטלפון", "ok");

  const users = (await sh("pm list users")).split("\n").filter((l) => l.includes("UserInfo{"));
  if (users.length > 1) {
    log(`✗ יש בטלפון ${users.length} משתמשים/פרופילים (למשל "תיקייה מאובטחת", פרופיל עבודה, אורח או "Dual App").`, "bad");
    log("  הסר אותם בהגדרות, ואז נסה שוב.", "bad");
    soft = true;
  } else log("✓ משתמש אחד בטלפון", "ok");

  if (ok && !soft) log("הכול מוכן. לחץ \"הפעל ניהול\".", "ok");
  else if (ok) log("מומלץ לתקן את מה שמסומן ב-✗ לפני שלוחצים \"הפעל ניהול\" (אפשר לנסות גם כך).", "warn");
  return ok;
}

/** החבילה שמנהלת כרגע את המכשיר, או null. */
async function currentOwner() {
  // Android 11+: dpm list-owners — שורה כמו "User 0: admin=com.x/.Admin,DeviceOwner"
  const lo = await sh("dpm list-owners 2>/dev/null").catch(() => "");
  const m1 = lo.match(/admin=([\w.]+)\/[^,\s]*,[^\n]*DeviceOwner/);
  if (m1) return m1[1];
  if (/no owners/i.test(lo)) return null;
  // גרסאות ישנות: הקטע "Device Owner:" ב-dumpsys
  const d = await sh("dumpsys device_policy").catch(() => "");
  const i = d.indexOf("Device Owner");
  if (i < 0) return null;
  const block = d.slice(i, i + 400);
  const m2 = block.match(/package=([\w.]+)/) || block.match(/ComponentInfo\{([\w.]+)\//);
  return m2 ? m2[1] : null;
}

function friendlyAccount(t) {
  const map = { "com.google": "גוגל", "com.whatsapp": "וואטסאפ", "com.samsung.android.mobileservice": "סמסונג",
    "com.osp.app.signin": "סמסונג", "com.xiaomi": "שיאומי", "com.microsoft.workaccount": "מיקרוסופט",
    "com.facebook.auth.login": "פייסבוק", "org.telegram.messenger": "טלגרם", "com.android.exchange": "אימייל" };
  return map[t] || t;
}

async function activate() {
  if (!adb) return;
  busy(true);
  try {
    log("בודק שוב לפני ההפעלה…");
    const pre = await precheck();
    if (pre === "done") return;
    if (!pre) { log("יש לתקן את מה שמסומן ב-✗ ואז ללחוץ שוב.", "warn"); return; }
    log("מפעיל ניהול…");
    const out = await sh(`dpm set-device-owner ${ADMIN}`);
    log(out || "(אין פלט)");
    // מאמתים מול המכשיר עצמו, לא לפי נוסח ההודעה (שונה בין גרסאות ויצרנים)
    if ((await currentOwner()) === PKG) {
      await sh(`appops set ${PKG} SYSTEM_ALERT_WINDOW allow`).catch(() => {});
      await sh(`am start -n ${PKG}/.MainActivity`).catch(() => {});
      done = true;
      log("הצליח! הטלפון מנוהל על ידי נסיעה כשרה. ✓", "ok big");
      log("האפליקציה נפתחה בטלפון. בוחרים בה קוד מנהל. אפשר לנתק את הכבל.", "ok");
      step(4);
    } else {
      explain(out);
    }
  } catch (e) {
    log("שגיאה: " + (e?.message || e), "bad");
  } finally {
    busy(false);
  }
}

/** תרגום הודעות השגיאה של אנדרואיד להוראות ברורות. */
function explain(out) {
  const o = out.toLowerCase();
  if (o.includes("account")) log("יש חשבונות בטלפון. הסר את כולם (הגדרות ← חשבונות) ונסה שוב.", "bad");
  else if (o.includes("several users") || o.includes("multiple users") || o.includes("users on the device"))
    log("יש יותר ממשתמש אחד (תיקייה מאובטחת / פרופיל עבודה / Dual App). הסר אותם ונסה שוב.", "bad");
  else if (o.includes("already set") || o.includes("already has a device owner") || o.includes("already provisioned"))
    log("הטלפון כבר מנוהל, או שכבר עבר הגדרה שאוסרת זאת. אם תוכנה אחרת מנהלת אותו, מסירים אותה. אחרת נדרש איפוס להגדרות יצרן.", "bad");
  else if (o.includes("unknown admin") || o.includes("bad admin") || o.includes("not found"))
    log("האפליקציה לא מותקנת, או שמותקנת גרסה ישנה מאוד. התקן את הגרסה העדכנית ונסה שוב.", "bad");
  else if (o.includes("manage_device_admins") || o.includes("securityexception"))
    log("בשיאומי/רדמי: בהגדרות המפתח הדלק גם \"ניפוי באגים ב-USB (הגדרות אבטחה)\" ונסה שוב.", "bad");
  else log("ההפעלה לא הושלמה. העתק את ההודעה למעלה ושלח למי שמטפל במערכת.", "bad");
}

window.addEventListener("DOMContentLoaded", () => {
  if (!("usb" in navigator)) {
    $("nousb").hidden = false;
    $("connect").disabled = true;
  }
  $("connect").addEventListener("click", connect);
  $("activate").addEventListener("click", activate);
  busy(false);
  step(1);
});
