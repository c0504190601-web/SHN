import express from 'express';
import helmet from 'helmet';
import cors from 'cors';
import path from 'path';
import { fileURLToPath } from 'url';
import dotenv from 'dotenv';
import { adminRouter } from './routes/admin.js';
import { deviceRouter } from './routes/device.js';
import { appUpdateRouter, appUpdateAdminRouter, downloadRouter, downloadFileRouter } from './routes/appUpdate.js';
import { ensureSchema } from './initSchema.js';
import { pool } from './db.js';
import { scheduleCleanup } from './cleanup.js';

dotenv.config();
const __dirname = path.dirname(fileURLToPath(import.meta.url));

const app = express();
app.set('trust proxy', 1);
app.use(helmet({ contentSecurityPolicy: false }));
app.use(cors({ origin: process.env.CORS_ORIGIN || '*' }));
app.use(express.json({ limit: '8mb' })); // רשימת אפליקציות עם אייקונים

// בדיקת תקינות: גם השרת וגם החיבור למסד הנתונים
app.get('/api/health', async (_req, res) => {
  let db = false;
  try { await pool.query('SELECT 1'); db = true; } catch {}
  res.json({ ok: true, db, adminConfigured: !!process.env.ADMIN_PASSWORD });
});

app.use('/api/app-update', appUpdateAdminRouter);
app.use('/api', adminRouter);
app.use('/api/device', deviceRouter);
app.use('/api/device/app', appUpdateRouter);
app.use('/d', downloadRouter);
app.use('/download', downloadFileRouter);

// אתר הניהול (סטטי)
// אייקון הלשונית בדפדפן (מגן נסיעה כשרה)
app.get('/favicon.ico', (_req, res) => res.redirect(301, '/favicon.svg'));
// הפעלת ניהול המכשיר בלחיצה (WebUSB) — כתובת קצרה לכתוב בכרום
app.get(['/activate', '/a'], (_req, res) => res.sendFile(path.join(__dirname, '..', 'public', 'activate.html')));
app.get(['/guide', '/g'], (_req, res) => res.sendFile(path.join(__dirname, '..', 'public', 'guide.html')));
app.use('/', express.static(path.join(__dirname, '..', 'public')));

app.use((err, _req, res, _next) => {
  if (res.headersSent) return res.destroy();
  // בקשה פגומה (JSON שבור, גדולה מדי) היא לא תקלה בשרת
  if (err.status >= 400 && err.status < 500) return res.status(err.status).json({ error: 'בקשה לא תקינה' });
  console.error(err);
  res.status(500).json({ error: 'שגיאת שרת' });
});

// לא מפילים את השרת על שגיאה שלא נתפסה — רק רושמים ביומן
process.on('unhandledRejection', (e) => console.error('unhandledRejection:', e));

const port = process.env.PORT || 8080;

// יצירת סכמה ומנהל ראשוני בעלייה (אידמפוטנטי), ואז הרצת השרת.
// מסד הנתונים לפעמים לא עונה מיד. האתר עולה בכל מקרה, והאתחול ממשיך לנסות עד שמצליח.
async function init(tries = 1) {
  try { await ensureSchema(); if (tries > 1) console.log('אתחול הסכמה הצליח'); return true; } catch (e) {
    console.error(`אתחול סכמה נכשל (ניסיון ${tries}):`, e.message);
    setTimeout(() => init(tries + 1), Math.min(tries * 5000, 60_000));
    return false;
  }
}
init().finally(() => {
  app.listen(port, () => console.log(`נסיעה כשרה server על פורט ${port}`));
  scheduleCleanup();
});
