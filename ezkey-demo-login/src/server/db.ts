// Demo Login — SQLite database (built-in node:sqlite): the application's users and sessions.

import { DatabaseSync } from 'node:sqlite';
import { mkdirSync } from 'node:fs';
import { dirname } from 'node:path';

export interface User {
  id: number;
  username: string;
  displayName: string | null;
  ezkeyUserIdentifier: string;
  active: boolean;
  createdAt: string;
  lastLoginAt: string | null;
}

export interface Session {
  userId: number;
  createdAt: string;
  expiresAt: string;
}

const SCHEMA = `
CREATE TABLE IF NOT EXISTS users (
  id INTEGER PRIMARY KEY,
  username TEXT NOT NULL UNIQUE COLLATE NOCASE,
  display_name TEXT,
  ezkey_user_identifier TEXT NOT NULL,
  active INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL,
  last_login_at TEXT
);
CREATE TABLE IF NOT EXISTS sessions (
  token_hash TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at TEXT NOT NULL,
  expires_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_expires_at ON sessions(expires_at);
CREATE TABLE IF NOT EXISTS known_browsers (
  browser_hash TEXT NOT NULL,
  username TEXT NOT NULL COLLATE NOCASE,
  created_at INTEGER NOT NULL,
  last_used_at INTEGER NOT NULL,
  PRIMARY KEY (browser_hash, username)
);
CREATE INDEX IF NOT EXISTS idx_known_browsers_username ON known_browsers(username);
CREATE TABLE IF NOT EXISTS login_generations (
  user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  generation TEXT NOT NULL
);
INSERT OR IGNORE INTO login_generations SELECT id, hex(randomblob(16)) FROM users;
CREATE TRIGGER IF NOT EXISTS initialize_login_generation AFTER INSERT ON users BEGIN
  INSERT INTO login_generations VALUES (NEW.id, hex(randomblob(16)));
END;
CREATE TRIGGER IF NOT EXISTS forget_removed_user AFTER DELETE ON users BEGIN
  DELETE FROM known_browsers WHERE username = OLD.username;
END;
CREATE TRIGGER IF NOT EXISTS revoke_inactive_user AFTER UPDATE OF active ON users WHEN NEW.active = 0 BEGIN
  DELETE FROM known_browsers WHERE username = OLD.username;
  DELETE FROM sessions WHERE user_id = OLD.id;
  UPDATE login_generations SET generation = hex(randomblob(16)) WHERE user_id = OLD.id;
END;
`;

interface UserRow {
  id: number;
  username: string;
  display_name: string | null;
  ezkey_user_identifier: string;
  active: number;
  created_at: string;
  last_login_at: string | null;
}

function toUser(row: UserRow): User {
  return {
    id: row.id,
    username: row.username,
    displayName: row.display_name,
    ezkeyUserIdentifier: row.ezkey_user_identifier,
    active: row.active === 1,
    createdAt: row.created_at,
    lastLoginAt: row.last_login_at,
  };
}

export class DemoLoginDb {
  private readonly db: DatabaseSync;

  constructor(path: string) {
    if (path !== ':memory:') mkdirSync(dirname(path), { recursive: true });
    this.db = new DatabaseSync(path);
    this.db.exec('PRAGMA journal_mode = WAL; PRAGMA foreign_keys = ON; PRAGMA busy_timeout = 5000;');
    this.transaction(() => {
      this.db.exec(SCHEMA);
      if (this.db.prepare('PRAGMA user_version').get()?.user_version === 0) {
        // Pre-generation rows identified accounts by reusable usernames alone. Require one
        // explicit approval after upgrade, preserving users and active sessions.
        this.db.exec(`
          DELETE FROM known_browsers;
          DELETE FROM sessions WHERE user_id IN (SELECT id FROM users WHERE active = 0);
          PRAGMA user_version = 1;
        `);
      }
    });
  }

  /** No await inside this write lock. Failed trust or session writes roll back together. */
  transaction<T>(work: () => T): T {
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const result = work();
      this.db.exec('COMMIT');
      return result;
    } catch (error) {
      this.db.exec('ROLLBACK');
      throw error;
    }
  }

  loginGeneration(username: string): string {
    const row = this.db.prepare(
      'SELECT generation FROM login_generations JOIN users ON users.id = user_id WHERE users.username = ? AND users.active = 1',
    ).get(username);
    return String(row?.generation ?? '');
  }

  close(): void {
    this.db.close();
  }

  /** Read the Ezkey identity and its account lifetime in one SQLite snapshot, even with a concurrent CLI. */
  findLoginAccount(username: string): { user: User; generation: string } | null {
    const row = this.db.prepare(
      'SELECT users.*, generation FROM users JOIN login_generations ON user_id = users.id WHERE username = ?',
    ).get(username) as (UserRow & { generation: string }) | undefined;
    return row ? { user: toUser(row), generation: row.generation } : null;
  }

  findUser(username: string): User | null {
    const row = this.db.prepare('SELECT * FROM users WHERE username = ?').get(username) as UserRow | undefined;
    return row ? toUser(row) : null;
  }

  findUserById(id: number): User | null {
    const row = this.db.prepare('SELECT * FROM users WHERE id = ?').get(id) as UserRow | undefined;
    return row ? toUser(row) : null;
  }

  listUsers(): User[] {
    return (this.db.prepare('SELECT * FROM users ORDER BY username').all() as unknown as UserRow[]).map(toUser);
  }

  addUser(username: string, displayName: string | null, ezkeyUserIdentifier: string): User {
    this.db
      .prepare('INSERT INTO users (username, display_name, ezkey_user_identifier, created_at) VALUES (?, ?, ?, ?)')
      .run(username, displayName, ezkeyUserIdentifier, new Date().toISOString());
    return this.findUser(username)!;
  }

  removeUser(username: string): boolean {
    return Number(this.db.prepare('DELETE FROM users WHERE username = ?').run(username).changes) > 0;
  }

  setUserActive(username: string, active: boolean): boolean {
    return Number(this.db.prepare('UPDATE users SET active = ? WHERE username = ?').run(active ? 1 : 0, username).changes) > 0;
  }

  recordLogin(userId: number): void {
    this.db.prepare('UPDATE users SET last_login_at = ? WHERE id = ?').run(new Date().toISOString(), userId);
  }

  createSession(tokenHash: string, userId: number, expiresAt: Date): Session {
    const createdAt = new Date().toISOString();
    this.db
      .prepare('INSERT INTO sessions (token_hash, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)')
      .run(tokenHash, userId, createdAt, expiresAt.toISOString());
    return { userId, createdAt, expiresAt: expiresAt.toISOString() };
  }

  /** Returns the session when it exists and has not expired. */
  findSession(tokenHash: string): Session | null {
    const row = this.db
      .prepare('SELECT user_id, created_at, expires_at FROM sessions WHERE token_hash = ? AND expires_at > ?')
      .get(tokenHash, new Date().toISOString()) as { user_id: number; created_at: string; expires_at: string } | undefined;
    return row ? { userId: row.user_id, createdAt: row.created_at, expiresAt: row.expires_at } : null;
  }

  deleteSession(tokenHash: string): void {
    this.db.prepare('DELETE FROM sessions WHERE token_hash = ?').run(tokenHash);
  }

  /** Ends every session of the user except the one with `keepTokenHash` (when given). */
  deleteSessionsForUser(userId: number, keepTokenHash?: string): number {
    return Number(
      this.db.prepare('DELETE FROM sessions WHERE user_id = ? AND token_hash <> ?').run(userId, keepTokenHash ?? '').changes,
    );
  }

  deleteExpiredSessions(): number {
    return Number(this.db.prepare('DELETE FROM sessions WHERE expires_at <= ?').run(new Date().toISOString()).changes);
  }

  // --- Known browsers (QR sign-in fluid path): only the SHA-256 of the cookie value is stored. ---

  findKnownBrowser(hash: string, username: string): { createdAt: number; lastUsedAt: number } | null {
    const row = this.db
      .prepare('SELECT created_at, last_used_at FROM known_browsers WHERE browser_hash = ? AND username = ?')
      .get(hash, username) as { created_at: number; last_used_at: number } | undefined;
    return row ? { createdAt: row.created_at, lastUsedAt: row.last_used_at } : null;
  }

  hasKnownBrowserHash(hash: string): boolean {
    return this.db.prepare('SELECT 1 FROM known_browsers WHERE browser_hash = ? LIMIT 1').get(hash) != null;
  }

  insertKnownBrowser(hash: string, username: string, now: number): boolean {
    const result = this.db
      .prepare('INSERT INTO known_browsers (browser_hash, username, created_at, last_used_at) VALUES (?, ?, ?, ?)')
      .run(hash, username, now, now);
    return result.changes === 1;
  }

  touchKnownBrowser(hash: string, username: string, now: number): boolean {
    const result = this.db.prepare('UPDATE known_browsers SET last_used_at = ? WHERE browser_hash = ? AND username = ?')
      .run(now, hash, username);
    return result.changes === 1;
  }

  removeKnownBrowser(hash: string, username: string): boolean {
    return this.db.prepare('DELETE FROM known_browsers WHERE browser_hash = ? AND username = ?')
      .run(hash, username).changes === 1;
  }

  removeKnownBrowsersForUsername(username: string): boolean {
    const rotation = this.db.prepare(
      'UPDATE login_generations SET generation = hex(randomblob(16)) WHERE user_id = (SELECT id FROM users WHERE username = ?)',
    ).run(username);
    if (rotation.changes !== 1) return false;
    this.db.prepare('DELETE FROM known_browsers WHERE username = ?').run(username);
    return true;
  }
}
