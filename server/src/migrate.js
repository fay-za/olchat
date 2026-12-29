// Versioned SQL migration runner.   Usage:  npm run migrate   (reads MYSQL_* env vars, see .env.example)
// - applies every pending src/migrations/*.sql file in name order, once
// - records version + sha256 checksum in schema_migrations, so re-running is a no-op and edits to applied
//   migrations are detected (a changed checksum aborts instead of silently diverging)
// - safe to re-run on every deployment.

import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import mysql from 'mysql2/promise';
import { loadConfig } from './config.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const MIGRATIONS_DIR = path.join(__dirname, 'migrations');

export function listMigrationFiles(dir = MIGRATIONS_DIR) {
  return fs.readdirSync(dir).filter((f) => f.endsWith('.sql')).sort().map((file) => {
    const sql = fs.readFileSync(path.join(dir, file), 'utf8');
    return { version: file.replace(/\.sql$/, ''), sql, checksum: crypto.createHash('sha256').update(sql).digest('hex') };
  });
}

/**
 * Runs pending migrations through a mysql2 connection (multipleStatements enabled).
 * Returns { applied: [versions], skipped: [versions] }.
 */
export async function runMigrations(connection, { dir = MIGRATIONS_DIR, log = console.log } = {}) {
  await connection.query(`CREATE TABLE IF NOT EXISTS schema_migrations (
    version VARCHAR(191) NOT NULL PRIMARY KEY,
    checksum CHAR(64) NOT NULL,
    applied_at BIGINT NOT NULL
  ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`);
  const [rows] = await connection.query('SELECT version, checksum FROM schema_migrations');
  const appliedMap = new Map(rows.map((r) => [r.version, r.checksum]));
  const applied = []; const skipped = [];
  for (const m of listMigrationFiles(dir)) {
    if (appliedMap.has(m.version)) {
      if (appliedMap.get(m.version) !== m.checksum) {
        throw new Error(`Migration ${m.version} was modified after it was applied (checksum mismatch). Create a new migration file instead.`);
      }
      skipped.push(m.version);
      continue;
    }
    log(`Applying migration ${m.version} ...`);
    await connection.query(m.sql);
    await connection.query('INSERT INTO schema_migrations (version, checksum, applied_at) VALUES (?, ?, ?)', [m.version, m.checksum, Date.now()]);
    applied.push(m.version);
  }
  return { applied, skipped };
}

export function createMigrationConnection(cfg) {
  const ssl = cfg.db.requireSsl
    ? { rejectUnauthorized: cfg.db.rejectUnauthorized, ...(cfg.db.sslCaPath ? { ca: fs.readFileSync(cfg.db.sslCaPath, 'utf8') } : {}) }
    : undefined;
  return mysql.createConnection({
    host: cfg.db.host, port: cfg.db.port, user: cfg.db.user, password: cfg.db.password, database: cfg.db.database,
    ssl, multipleStatements: true, timezone: 'Z',
  });
}

async function main() {
  const cfg = loadConfig(process.env);
  if (cfg.mode !== 'mysql') {
    console.error('REPO_MODE is not "mysql" and no MYSQL_HOST is set — nothing to migrate. Set MYSQL_* variables first.');
    process.exitCode = 1;
    return;
  }
  const conn = await createMigrationConnection(cfg);
  try {
    const result = await runMigrations(conn);
    console.log(`Migrations complete. Applied: ${result.applied.length ? result.applied.join(', ') : 'none'}; already applied: ${result.skipped.length}.`);
  } finally {
    await conn.end();
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch((err) => { console.error('Migration failed:', err.message); process.exit(1); });
}
