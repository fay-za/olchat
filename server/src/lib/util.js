import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';
import jwt from 'jsonwebtoken';

export class HttpError extends Error {
  constructor(status, code, message, extra = undefined) {
    super(message);
    this.status = status;
    this.code = code;
    this.extra = extra;
  }
}

export const badRequest = (message, code = 'bad_request') => new HttpError(400, code, message);
export const unauthorized = (message = 'Sign in first', code = 'unauthorized') => new HttpError(401, code, message);
export const forbidden = (message = 'You are not allowed to do that', code = 'forbidden') => new HttpError(403, code, message);
export const notFound = (message = 'Not found', code = 'not_found') => new HttpError(404, code, message);

export const newId = () => crypto.randomUUID();
export const sha256 = (value) => crypto.createHash('sha256').update(String(value)).digest('hex');
export const nowMs = () => Date.now();

export async function hashPassword(password, rounds = 10) {
  return bcrypt.hash(password, rounds);
}
export async function verifyPassword(password, hash) {
  return bcrypt.compare(password, hash);
}

export function signAccessToken(user, cfg) {
  return jwt.sign({ sub: user.id, username: user.username, adm: !!user.isAdmin }, cfg.jwt.accessSecret, { expiresIn: cfg.jwt.accessTtlSec });
}
export function verifyAccessToken(token, cfg) {
  try {
    return jwt.verify(token, cfg.jwt.accessSecret);
  } catch {
    return null;
  }
}

/** Refresh tokens are opaque random strings; only their SHA-256 hash is stored server-side. */
export function newRefreshToken() {
  return crypto.randomBytes(48).toString('base64url');
}
export function refreshTokenHash(token) {
  return crypto.createHash('sha256').update(String(token)).digest('hex');
}

// ----- validation helpers -----

const USERNAME_RE = /^[A-Za-z0-9_.-]{3,32}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
export const UUID_RE = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

export function isUuid(value) {
  return typeof value === 'string' && UUID_RE.test(value);
}

export function validateUsername(username) {
  if (typeof username !== 'string' || !USERNAME_RE.test(username)) {
    throw badRequest('Username must be 3–32 characters: letters, numbers, dot, dash or underscore.', 'invalid_username');
  }
  return username;
}

export function validatePassword(password) {
  if (typeof password !== 'string' || password.length < 8 || password.length > 128) {
    throw badRequest('Password must be at least 8 characters long.', 'weak_password');
  }
  if (!/[A-Za-z]/.test(password) || !/[0-9]/.test(password)) {
    throw badRequest('Password must contain at least one letter and one number.', 'weak_password');
  }
  return password;
}

export function validateEmail(email) {
  if (email === undefined || email === null || email === '') return null;
  if (typeof email !== 'string' || email.length > 255 || !EMAIL_RE.test(email)) throw badRequest('That email address does not look valid.', 'invalid_email');
  return email.toLowerCase();
}

export function requireString(value, name, { max = 5000, min = 0 } = {}) {
  if (typeof value !== 'string') throw badRequest(`${name} must be text.`, 'invalid_' + name);
  if (value.length < min) throw badRequest(`${name} is required.`, 'invalid_' + name);
  if (value.length > max) throw badRequest(`${name} is too long (max ${max} characters).`, 'invalid_' + name);
  return value;
}

export function optString(value, name, { max = 5000 } = {}) {
  if (value === undefined || value === null) return '';
  return requireString(value, name, { max });
}

export function requireObject(value, name = 'body') {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) throw badRequest(`${name} must be an object.`, 'invalid_body');
  return value;
}

export function clampPaging(query = {}) {
  const page = Math.min(Math.max(Number.parseInt(query.page ?? '1', 10) || 1, 1), 100000);
  const pageSize = Math.min(Math.max(Number.parseInt(query.pageSize ?? '20', 10) || 20, 1), 50);
  return { page, pageSize, offset: (page - 1) * pageSize };
}

export function parseSince(value) {
  const n = Number.parseInt(value ?? '0', 10);
  return Number.isFinite(n) && n > 0 ? n : 0;
}

export function normalizeTimestamp(value, fallback = nowMs()) {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : fallback;
}

/** Very small HTML/tag stripper for comment bodies (comments are plain text; this is storage hygiene, not moderation). */
export function cleanCommentBody(body) {
  const text = requireString(body, 'body', { max: 2000, min: 1 }).trim();
  if (!text) throw badRequest('Comment cannot be empty.', 'invalid_body');
  return text;
}
