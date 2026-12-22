-- סכמת מסד הנתונים של נסיעה כשרה

CREATE TABLE IF NOT EXISTS admins (
    id          SERIAL PRIMARY KEY,
    username    TEXT UNIQUE NOT NULL,
    password    TEXT NOT NULL,          -- גיבוב bcrypt
    created_at  TIMESTAMPTZ DEFAULT now()
);

-- רצף מספרי מכשירים החל מ-100
CREATE SEQUENCE IF NOT EXISTS device_number_seq START 100 MINVALUE 100;

CREATE TABLE IF NOT EXISTS devices (
    id            INTEGER PRIMARY KEY DEFAULT nextval('device_number_seq'),
    name          TEXT,
    token         TEXT UNIQUE NOT NULL,     -- אסימון מכשיר (סודי)
    link_code     TEXT,                     -- קוד קישור חד-פעמי
    admin_id      INTEGER REFERENCES admins(id),
    model         TEXT,
    android       TEXT,
    device_owner  BOOLEAN DEFAULT false,
    firewall_on   BOOLEAN DEFAULT false,
    policy        JSONB DEFAULT '{}'::jsonb,
    policy_version INTEGER DEFAULT 1,
    applied_version INTEGER DEFAULT 0,
    last_seen     TIMESTAMPTZ,
    created_at    TIMESTAMPTZ DEFAULT now()
);

CREATE TABLE IF NOT EXISTS events (
    id          BIGSERIAL PRIMARY KEY,
    device_id   INTEGER REFERENCES devices(id) ON DELETE CASCADE,
    source      TEXT,            -- 'device' | 'web'
    level       TEXT,            -- INFO | WARN | ERROR
    message     TEXT,
    created_at  TIMESTAMPTZ DEFAULT now()
);

-- יומן שינויי מדיניות (מי שינה, מה, מתי)
CREATE TABLE IF NOT EXISTS change_log (
    id          BIGSERIAL PRIMARY KEY,
    device_id   INTEGER REFERENCES devices(id) ON DELETE CASCADE,
    actor       TEXT,            -- 'web:<admin>' | 'device'
    summary     TEXT,
    version     INTEGER,
    created_at  TIMESTAMPTZ DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_events_device ON events(device_id, id DESC);
CREATE INDEX IF NOT EXISTS idx_changelog_device ON change_log(device_id, id DESC);

-- תמונת מצב מלאה שהמכשיר מדווח (כדי שהאתר יציג בדיוק את מה שבאפליקציה)
ALTER TABLE devices ADD COLUMN IF NOT EXISTS reported JSONB;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS reported_at TIMESTAMPTZ;
-- רשימת האפליקציות במכשיר: שם, חבילה, מערכת, אייקון
ALTER TABLE devices ADD COLUMN IF NOT EXISTS apps JSONB;

-- הודעות בין המכשיר למנהל (טקסט בלבד)
CREATE TABLE IF NOT EXISTS messages (
    id              BIGSERIAL PRIMARY KEY,
    device_id       INTEGER REFERENCES devices(id) ON DELETE CASCADE,
    from_admin      BOOLEAN NOT NULL,
    body            TEXT NOT NULL,
    read_by_admin   BOOLEAN DEFAULT false,
    read_by_device  BOOLEAN DEFAULT false,
    created_at      TIMESTAMPTZ DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_messages_device ON messages(device_id, id);

-- מתי המכשיר דיווח לראשונה שאין לו ניהול (Device Owner). מתאפס כשהניהול חוזר.
ALTER TABLE devices ADD COLUMN IF NOT EXISTS owner_lost_at TIMESTAMPTZ;
-- תיעוד מכשירים שנמחקו אוטומטית מהאתר
CREATE TABLE IF NOT EXISTS device_removals (
    id          BIGSERIAL PRIMARY KEY,
    device_id   INTEGER,
    name        TEXT,
    model       TEXT,
    reason      TEXT,
    removed_at  TIMESTAMPTZ DEFAULT now()
);

-- הגדרות כלליות לכל המכשירים (למשל הגרסה שהמנהל שלח לעדכון)
CREATE TABLE IF NOT EXISTS settings (
    key         TEXT PRIMARY KEY,
    value       JSONB,
    updated_at  TIMESTAMPTZ DEFAULT now()
);

-- פרופילים: הגדרות מוכנות שנשמרו ממכשיר, ומוחלות על מכשירים אחרים רק בלחיצה
CREATE TABLE IF NOT EXISTS profiles (
    id          SERIAL PRIMARY KEY,
    admin_id    INTEGER REFERENCES admins(id),
    name        TEXT NOT NULL,
    data        JSONB NOT NULL,
    created_at  TIMESTAMPTZ DEFAULT now(),
    updated_at  TIMESTAMPTZ DEFAULT now()
);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS profile_id INTEGER REFERENCES profiles(id) ON DELETE SET NULL;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS profile_applied_at TIMESTAMPTZ;
-- המצב שלפני החלת הפרופיל האחרונה, בשביל "חזרה למצב הקודם"
ALTER TABLE devices ADD COLUMN IF NOT EXISTS profile_undo JSONB;
