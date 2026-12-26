#!/bin/bash
#
# Back up what the EMS can't rebuild, from the NAS to this computer:
#   data/                 the SQLite database: users, devices and settings, charging sessions
#   .env, deploy/config.yaml, docker-compose.yml
# NOT included: the power history (ClickHouse) and Grafana's own data.
#
# Usage: ./backup_nas.sh [folder]        default: ~/ems-backups
#
# ems-server is stopped for a few seconds while the database is copied, because a copy of a database in
# use can be broken. The backup holds passwords, so only you can read it. Old backups are never deleted.
# Restoring: see "Backup and restore" in README.md.
set -euo pipefail

# --- target: same as deploy_to_nas.sh ---
NAS_HOST="nasmanager@nas-terramark.local"
SSH_PORT=9222
REMOTE_DIR="/Volume1/ems"

command -v sqlite3 >/dev/null || { echo "error: sqlite3 is needed to check the backup; install it first" >&2; exit 1; }

umask 077
DEST="${1:-$HOME/ems-backups}"
mkdir -p "$DEST"
STAMP="$(date +%Y-%m-%d_%H%M%S)"
FINAL="$DEST/ems-backup-$STAMP.tar.gz"
REMOTE_TMP="$REMOTE_DIR/.backup-$STAMP"
WORK="$(mktemp -d "$DEST/.unfinished.XXXXXX")"

# One connection for everything, so the password is asked once (see deploy_to_nas.sh).
CTRL_SOCKET="$(mktemp -u "${TMPDIR:-/tmp}/ems-backup.XXXXXX")"
MUX=(-o "ControlPath=$CTRL_SOCKET")
cleanup() {
    rm -rf "$WORK"
    if [[ -S "$CTRL_SOCKET" ]]; then
        ssh "${MUX[@]}" -p "$SSH_PORT" "$NAS_HOST" "rm -rf '$REMOTE_TMP'" 2>/dev/null || true
        ssh "${MUX[@]}" -O exit "$NAS_HOST" 2>/dev/null || true
    fi
}
trap cleanup EXIT

echo "==> Connecting to $NAS_HOST (enter the password once if prompted)"
ssh "${MUX[@]}" -o ControlMaster=yes -o ControlPersist=300 -p "$SSH_PORT" "$NAS_HOST" true

echo "==> Copying the data on the NAS (ems-server stops for a few seconds)"
ssh "${MUX[@]}" -p "$SSH_PORT" "$NAS_HOST" \
    "REMOTE_DIR='$REMOTE_DIR' REMOTE_TMP='$REMOTE_TMP' bash -ls" <<'REMOTE'
set -euo pipefail
# If the connection drops, carry on: the server must be started again.
trap '' HUP PIPE

for d in /usr/local/bin /usr/local/sbin /opt/bin /opt/sbin /usr/bin /usr/sbin; do
    case ":$PATH:" in *":$d:"*) ;; *) [ -d "$d" ] && PATH="$PATH:$d" ;; esac
done
export PATH
command -v docker >/dev/null 2>&1 || { echo "error: docker not found on the NAS. PATH=$PATH" >&2; exit 127; }

cd "$REMOTE_DIR"
umask 077
mkdir "$REMOTE_TMP" "$REMOTE_TMP/data" "$REMOTE_TMP/deploy"

RUNNING="$(docker inspect -f '{{.State.Running}}' ems-server)"
start_again() { if [[ "$RUNNING" == true ]]; then docker start ems-server >/dev/null; RUNNING=started; fi; }
trap start_again EXIT   # also when the copy fails

if [[ "$RUNNING" == true ]]; then docker stop ems-server >/dev/null; fi
docker cp ems-server:/data/. "$REMOTE_TMP/data" >/dev/null
start_again

cp docker-compose.yml .env "$REMOTE_TMP/"
cp deploy/config.yaml "$REMOTE_TMP/deploy/"
tar -czf "$REMOTE_TMP/backup.tar.gz" -C "$REMOTE_TMP" data docker-compose.yml .env deploy
REMOTE

echo "==> Downloading"
scp "${MUX[@]}" -P "$SSH_PORT" -O "$NAS_HOST:$REMOTE_TMP/backup.tar.gz" "$WORK/backup.tar.gz"

echo "==> Checking the backup"
mkdir "$WORK/check"
tar -xzf "$WORK/backup.tar.gz" -C "$WORK/check"
DB="$WORK/check/data/ems.db"
[[ -f "$DB" ]] || { echo "error: the backup holds no data/ems.db" >&2; exit 1; }
RESULT="$(sqlite3 "$DB" 'PRAGMA integrity_check;')" || true
[[ "$RESULT" == ok ]] || { echo "error: the copied database is damaged: $RESULT" >&2; exit 1; }
USERS="$(sqlite3 "$DB" 'SELECT count(*) FROM ems_users;')"
[[ "$USERS" -gt 0 ]] || { echo "error: the copied database holds no users" >&2; exit 1; }

mv "$WORK/backup.tar.gz" "$FINAL"
echo "==> Done: $FINAL ($(du -h "$FINAL" | cut -f1), $USERS users)"
