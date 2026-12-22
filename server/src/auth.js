import jwt from 'jsonwebtoken';
import crypto from 'crypto';
import { q } from './db.js';

// בלי JWT_SECRET אסור ליפול לסוד קבוע וידוע (כל אחד היה יכול לזייף כניסת מנהל).
// מפתח אקראי לכל הרצה: בטוח, רק שהכניסה לאתר תתבקש מחדש אחרי הפעלה מחדש של השרת.
const SECRET = process.env.JWT_SECRET || (() => {
  console.warn('JWT_SECRET לא הוגדר — נוצר מפתח זמני אקראי. הגדר JWT_SECRET ב-Render.');
  return crypto.randomBytes(48).toString('hex');
})();

export function signAdmin(admin) {
  return jwt.sign({ id: admin.id, username: admin.username }, SECRET, { expiresIn: '30d' });
}

/** מידלוור לאימות מנהל (אתר). */
export function requireAdmin(req, res, next) {
  const h = req.headers.authorization || '';
  const token = h.startsWith('Bearer ') ? h.slice(7) : null;
  if (!token) return res.status(401).json({ error: 'נדרש אימות' });
  try {
    req.admin = jwt.verify(token, SECRET);
    next();
  } catch {
    res.status(401).json({ error: 'אסימון לא תקף' });
  }
}

/** מידלוור לאימות מכשיר לפי אסימון המכשיר. */
export async function requireDevice(req, res, next) {
  const h = req.headers.authorization || '';
  const token = h.startsWith('Bearer ') ? h.slice(7) : null;
  if (!token) return res.status(401).json({ error: 'נדרש אסימון מכשיר' });
  if (token.length > 200) return res.status(401).json({ error: 'מכשיר לא מוכר' });
  const r = await q('SELECT id FROM devices WHERE token=$1', [token]);
  if (r.rowCount === 0) return res.status(401).json({ error: 'מכשיר לא מוכר' });
  req.device = r.rows[0];
  next();
}
