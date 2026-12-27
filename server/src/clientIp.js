import { isIP } from 'net';
/**
 * כתובת הגולש להגבלת קצב. Render עומד מאחורי Cloudflare, ולכן req.ip יכול להיות כתובת של פרוקסי משותף —
 * ואז ניסיונות של מישהו אחר היו חוסמים גם את המנהל.
 */
export function clientIp(req) {
  const h = String(req.headers['cf-connecting-ip'] || '').trim();
  return isIP(h) ? h : req.ip;
}
