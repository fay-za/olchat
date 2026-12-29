// Configuration is read from environment variables only — no credentials are hardcoded.
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const SERVER_ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function toInt(value, fallback) {
  const n = Number.parseInt(value ?? '', 10);
  return Number.isFinite(n) ? n : fallback;
}

function toBool(value, fallback) {
  if (value === undefined || value === null || value === '') return fallback;
  return ['1', 'true', 'yes', 'on'].includes(String(value).toLowerCase());
}

export function normalizeBasePath(raw) {
  let p = String(raw ?? '/olchat-api').trim();
  if (!p.startsWith('/')) p = '/' + p;
  p = p.replace(/\/+$/, '');
  if (p === '' || p === '/') return '';
  return p;
}

export function loadConfig(env = process.env) {
  const dbHost = env.MYSQL_HOST ?? env.DB_HOST ?? '';
  const repoMode = (env.REPO_MODE ?? (dbHost ? 'mysql' : 'mock')).toLowerCase();
  const mode = repoMode === 'mysql' ? 'mysql' : 'mock';
  const basePath = normalizeBasePath(env.OLCHAT_BASE_PATH ?? env.BASE_PATH ?? '/olchat-api');
  const isProd = (env.NODE_ENV ?? '').toLowerCase() === 'production';
  const accessSecret = env.JWT_ACCESS_SECRET || (mode === 'mock' ? 'olchat-dev-access-secret' : '');
  const refreshSecret = env.JWT_REFRESH_SECRET || env.JWT_ACCESS_SECRET || (mode === 'mock' ? 'olchat-dev-refresh-secret' : '');
  if (isProd && (!accessSecret || !refreshSecret)) {
    throw new Error('JWT_ACCESS_SECRET and JWT_REFRESH_SECRET must be set in production');
  }
  return {
    env: env.NODE_ENV ?? 'development',
    mode,
    host: env.OLCHAT_HOST ?? '127.0.0.1',
    port: toInt(env.OLCHAT_PORT ?? env.PORT, 8787),
    basePath,
    publicUrl: (env.OLCHAT_PUBLIC_URL ?? 'https://spacegd.online' + basePath).replace(/\/+$/, ''),
    db: {
      host: dbHost || '127.0.0.1',
      port: toInt(env.MYSQL_PORT ?? env.DB_PORT, 3306),
      user: env.MYSQL_USER ?? env.DB_USER ?? '',
      password: env.MYSQL_PASSWORD ?? env.DB_PASSWORD ?? '',
      database: env.MYSQL_DATABASE ?? env.DB_NAME ?? 'olchat',
      sslCaPath: env.MYSQL_SSL_CA || null,
      requireSsl: toBool(env.MYSQL_REQUIRE_SSL, true),
      rejectUnauthorized: toBool(env.MYSQL_SSL_REJECT_UNAUTHORIZED, true),
    },
    jwt: {
      accessSecret,
      refreshSecret,
      // Long-lived by default so users are not signed out too quickly; clients still refresh access tokens on 401.
      accessTtlSec: toInt(env.ACCESS_TOKEN_TTL_SECONDS, 60 * 60 * 24 * 7),
      refreshTtlSec: toInt(env.REFRESH_TOKEN_TTL_SECONDS, 60 * 60 * 24 * 90),
    },
    registration: {
      enabled: toBool(env.REGISTRATION_ENABLED, true),
      inviteCode: env.REGISTRATION_INVITE_CODE ?? '',
      firstUserAdmin: toBool(env.FIRST_USER_ADMIN, false),
    },
    rateLimit: {
      globalMax: toInt(env.RATE_LIMIT_MAX, 300),
      authMax: toInt(env.AUTH_RATE_LIMIT_MAX, 10),
    },
    bodyLimit: toInt(env.BODY_LIMIT_BYTES, 6 * 1024 * 1024),
    bcryptRounds: toInt(env.BCRYPT_ROUNDS, 10),
    // Web client (built files in server/public). Served at /olchat/ and at `${basePath}/web/` (always proxied).
    web: {
      enabled: !['0', 'false', 'no', 'off'].includes(String(env.OLCHAT_WEB_ENABLED ?? 'true').toLowerCase()),
      dir: env.OLCHAT_WEB_DIR ? path.resolve(env.OLCHAT_WEB_DIR) : path.join(SERVER_ROOT, 'public'),
      basePath: normalizeBasePath(env.OLCHAT_WEB_BASE ?? '/olchat'),
    },
  };
}
