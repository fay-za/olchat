#!/usr/bin/env bash
# OLChat server auto-updater.
# Checks GitHub for the latest OLChat release and, when it is newer than the tag recorded in
# $OLCHAT_STATE_DIR/deployed-tag, downloads that release's server/ tree, backs up the current server files,
# replaces src/public/package files, runs npm ci --omit=dev and the database migrations, restarts the API
# service and waits for its /health endpoint. On any failure it restores the backup and restarts the old code.
#
# Run by the olchat-update-server.timer systemd unit (every 5 minutes). Can also be run manually as root:
#   /usr/local/sbin/olchat-update-server
# Configuration overrides (via /etc/default/olchat-updater or the environment):
#   OLCHAT_APP_DIR (/opt/olchat/server), OLCHAT_SERVICE_NAME (olchat-api), OLCHAT_SERVICE_USER (olchat),
#   OLCHAT_SERVICE_GROUP (same as user), OLCHAT_ENV_FILE (/etc/olchat/olchat-api.env),
#   OLCHAT_STATE_DIR (/var/lib/olchat-updater), OLCHAT_BACKUP_DIR (/opt/olchat/backups),
#   OLCHAT_REPO (fay-za/olchat), OLCHAT_KEEP_BACKUPS (5).
set -euo pipefail

APP_DIR="${OLCHAT_APP_DIR:-/opt/olchat/server}"
SERVICE_NAME="${OLCHAT_SERVICE_NAME:-olchat-api}"
SERVICE_USER="${OLCHAT_SERVICE_USER:-olchat}"
SERVICE_GROUP="${OLCHAT_SERVICE_GROUP:-$SERVICE_USER}"
ENV_FILE="${OLCHAT_ENV_FILE:-/etc/olchat/olchat-api.env}"
STATE_DIR="${OLCHAT_STATE_DIR:-/var/lib/olchat-updater}"
BACKUP_ROOT="${OLCHAT_BACKUP_DIR:-/opt/olchat/backups}"
REPO="${OLCHAT_REPO:-fay-za/olchat}"
KEEP_BACKUPS="${OLCHAT_KEEP_BACKUPS:-5}"
LOCK_FILE="${OLCHAT_LOCK_FILE:-/run/olchat-update-server.lock}"

log() { printf '[%s] [olchat-updater] %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*"; }
die() { log "ERROR: $*"; exit 1; }

exec 9>"$LOCK_FILE"
if ! flock -n 9; then log "Another update check is already running; skipping."; exit 0; fi

for cmd in curl tar systemctl flock runuser; do
  command -v "$cmd" >/dev/null 2>&1 || die "Required command not found: $cmd"
done
[ -d "$APP_DIR/src" ] || die "App directory not found or incomplete: $APP_DIR"
[ -f "$APP_DIR/package.json" ] || die "package.json not found in $APP_DIR"
[ -f "$ENV_FILE" ] || die "Environment file not found: $ENV_FILE"
id -u "$SERVICE_USER" >/dev/null 2>&1 || die "Service user does not exist: $SERVICE_USER"

# Latest published (non-draft, non-prerelease) GitHub release tag via the /releases/latest redirect (no API quota).
LATEST_URL="$(curl -fsSIL --max-time 20 -o /dev/null -w '%{url_effective}' "https://github.com/$REPO/releases/latest")" \
  || die "Could not check GitHub for the latest release."
LATEST_TAG="${LATEST_URL##*/}"
LATEST_TAG="${LATEST_TAG%%[?#]*}"
[[ "$LATEST_TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9._-]+)?$ ]] || die "Unexpected latest release tag: $LATEST_TAG"

mkdir -p "$STATE_DIR"
STATE_FILE="$STATE_DIR/deployed-tag"
CURRENT_TAG=""
[ -f "$STATE_FILE" ] && CURRENT_TAG="$(tr -d '[:space:]' < "$STATE_FILE" || true)"
if [ -n "$CURRENT_TAG" ]; then
  if [ "$CURRENT_TAG" = "$LATEST_TAG" ]; then
    log "Already up to date at $CURRENT_TAG."
    exit 0
  fi
  NEWEST="$(printf '%s\n%s\n' "$CURRENT_TAG" "$LATEST_TAG" | sort -V | tail -n 1)"
  if [ "$NEWEST" != "$LATEST_TAG" ]; then
    log "Latest release $LATEST_TAG is not newer than deployed $CURRENT_TAG; skipping."
    exit 0
  fi
fi
log "Update available: ${CURRENT_TAG:-untracked} -> $LATEST_TAG"

WORK="$(mktemp -d /tmp/olchat-update.XXXXXX)"
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

ARCHIVE="$WORK/release.tar.gz"
curl -fsSL --retry 3 --retry-delay 2 --max-time 180 -o "$ARCHIVE" \
  "https://github.com/$REPO/archive/refs/tags/$LATEST_TAG.tar.gz" \
  || die "Could not download the release archive for $LATEST_TAG."
mkdir -p "$WORK/extract"
tar -xzf "$ARCHIVE" -C "$WORK/extract" || die "Could not extract the release archive."
SRC="$(find "$WORK/extract" -mindepth 1 -maxdepth 1 -type d -name 'olchat-*' | head -n 1)"
[ -n "$SRC" ] || die "Unexpected archive layout (no olchat-* folder)."
for f in server/src/app.js server/src/server.js server/src/migrate.js server/package.json server/package-lock.json server/public/index.html; do
  [ -f "$SRC/$f" ] || die "Release archive is missing $f"
done
log "Downloaded $LATEST_TAG."

# Back up the currently deployed server files (node_modules and local secrets are never included).
mkdir -p "$BACKUP_ROOT"
BACKUP="$BACKUP_ROOT/$(date -u +%Y%m%dT%H%M%SZ)-${CURRENT_TAG:-unknown}"
mkdir -p "$BACKUP"
for item in src public package.json package-lock.json deploy; do
  if [ -e "$APP_DIR/$item" ]; then cp -a "$APP_DIR/$item" "$BACKUP/" || die "Could not back up $APP_DIR/$item"; fi
done
log "Backed up current files to $BACKUP."

as_service() {
  if [ "$(id -un)" = "$SERVICE_USER" ]; then
    "$@"
  else
    runuser -u "$SERVICE_USER" -- env PATH="$PATH" "$@"
  fi
}

run_npm_ci() {
  chown "$SERVICE_USER:$SERVICE_GROUP" "$APP_DIR" 2>/dev/null || true
  if [ -d "$APP_DIR/node_modules" ]; then
    chown -R "$SERVICE_USER:$SERVICE_GROUP" "$APP_DIR/node_modules" 2>/dev/null || true
  fi
  ( cd "$APP_DIR" && as_service npm ci --omit=dev --no-audit --no-fund )
}

run_migrate() {
  # Run as root so a root-owned /etc/olchat/olchat-api.env (mode 600) works even if the service user cannot read it.
  ( set -a; . "$ENV_FILE"; set +a; cd "$APP_DIR"; npm run migrate )
}

env_value() {
  ( set +u; set -a; . "$ENV_FILE" >/dev/null 2>&1 || exit 0; eval "printf '%s' \"\${$1:-}\"" ) 2>/dev/null || true
}

wait_healthy() {
  local host port base url i
  host="$(env_value OLCHAT_HOST)"; port="$(env_value OLCHAT_PORT)"; base="$(env_value OLCHAT_BASE_PATH)"
  [ -n "$host" ] || host="127.0.0.1"
  [ -n "$port" ] || port="8787"
  [ -n "$base" ] || base="/olchat-api"
  case "$host" in 0.0.0.0|'*') host="127.0.0.1" ;; '::') host="[::1]" ;; esac
  base="${base%/}"
  url="http://$host:$port$base/health"
  for i in $(seq 1 25); do
    if systemctl is-active --quiet "$SERVICE_NAME" && curl -fsS --max-time 2 -o /dev/null "$url"; then
      return 0
    fi
    sleep 1
  done
  log "Health check failed: $url"
  return 1
}

restore_backup() {
  log "Restoring previous server files from $BACKUP..."
  rm -rf "$APP_DIR/src" "$APP_DIR/public" "$APP_DIR/deploy"
  for item in src public package.json package-lock.json deploy; do
    if [ -e "$BACKUP/$item" ]; then cp -a "$BACKUP/$item" "$APP_DIR/" || log "WARNING: could not restore $item"; fi
  done
  chown -R "$SERVICE_USER:$SERVICE_GROUP" "$APP_DIR/src" "$APP_DIR/public" "$APP_DIR/package.json" "$APP_DIR/package-lock.json" 2>/dev/null || true
  [ -d "$APP_DIR/deploy" ] && chown -R "$SERVICE_USER:$SERVICE_GROUP" "$APP_DIR/deploy" 2>/dev/null || true
  if ! run_npm_ci; then log "WARNING: npm ci failed while rolling back."; fi
  if systemctl restart "$SERVICE_NAME"; then
    wait_healthy && log "Rollback complete; previous version is running." || log "WARNING: previous version did not pass its health check."
  else
    log "WARNING: could not restart $SERVICE_NAME after rollback."
  fi
}

install_release_files() {
  local from="$1" stage="$APP_DIR/.update-stage-$$"
  rm -rf "$stage" || return 1
  mkdir -p "$stage" || return 1
  cp -a "$from/src" "$stage/src" || return 1
  cp -a "$from/public" "$stage/public" || return 1
  cp -a "$from/package.json" "$from/package-lock.json" "$stage/" || return 1
  if [ -d "$from/deploy" ]; then cp -a "$from/deploy" "$stage/deploy" || return 1; fi
  chown -R "$SERVICE_USER:$SERVICE_GROUP" "$stage" || return 1
  rm -rf "$APP_DIR/src.next" "$APP_DIR/public.next" "$APP_DIR/deploy.next" || return 1
  mv "$stage/src" "$APP_DIR/src.next" || return 1
  mv "$stage/public" "$APP_DIR/public.next" || return 1
  [ -d "$stage/deploy" ] && { mv "$stage/deploy" "$APP_DIR/deploy.next" || return 1; }
  rm -rf "$APP_DIR/src" "$APP_DIR/public" || return 1
  mv "$APP_DIR/src.next" "$APP_DIR/src" || return 1
  mv "$APP_DIR/public.next" "$APP_DIR/public" || return 1
  if [ -d "$APP_DIR/deploy.next" ]; then
    rm -rf "$APP_DIR/deploy" || return 1
    mv "$APP_DIR/deploy.next" "$APP_DIR/deploy" || return 1
  fi
  cp -a "$stage/package.json" "$stage/package-lock.json" "$APP_DIR/" || return 1
  rm -rf "$stage"
  chown -R "$SERVICE_USER:$SERVICE_GROUP" "$APP_DIR/src" "$APP_DIR/public" "$APP_DIR/package.json" "$APP_DIR/package-lock.json" || return 1
  [ -d "$APP_DIR/deploy" ] && chown -R "$SERVICE_USER:$SERVICE_GROUP" "$APP_DIR/deploy" 2>/dev/null || true
  return 0
}

if ! install_release_files "$SRC/server"; then
  log "ERROR: copying the new server files failed."
  restore_backup
  die "Update to $LATEST_TAG failed."
fi
log "Installed files for $LATEST_TAG; installing dependencies..."
if ! run_npm_ci; then
  log "ERROR: npm ci failed."
  restore_backup
  die "Update to $LATEST_TAG failed during npm ci."
fi
log "Running database migrations..."
if ! run_migrate; then
  log "ERROR: database migrations failed."
  restore_backup
  die "Update to $LATEST_TAG failed during migrations."
fi
log "Restarting $SERVICE_NAME..."
if ! systemctl restart "$SERVICE_NAME" || ! wait_healthy; then
  log "ERROR: $SERVICE_NAME did not become healthy after the update."
  restore_backup
  die "Update to $LATEST_TAG failed (service/health check)."
fi

# Keep the auto-updater itself current with the release (best effort; installed by install-olchat-updater.sh).
if [ -f "$SRC/server/deploy/olchat-update-server.sh" ] && [ -d /usr/local/sbin ]; then
  install -m 0755 "$SRC/server/deploy/olchat-update-server.sh" /usr/local/sbin/olchat-update-server 2>/dev/null || true
  for unit in olchat-update-server.service olchat-update-server.timer; do
    [ -f "$SRC/server/deploy/$unit" ] && install -m 0644 "$SRC/server/deploy/$unit" "/etc/systemd/system/$unit" 2>/dev/null || true
  done
  systemctl daemon-reload 2>/dev/null || true
fi

printf '%s\n' "$LATEST_TAG" > "$STATE_FILE.tmp" && mv "$STATE_FILE.tmp" "$STATE_FILE"
log "Updated OLChat server to $LATEST_TAG successfully."

if [ "$KEEP_BACKUPS" -gt 0 ] 2>/dev/null; then
  ls -1dt "$BACKUP_ROOT"/* 2>/dev/null | tail -n +$((KEEP_BACKUPS + 1)) | xargs -r rm -rf
fi
