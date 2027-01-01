#!/usr/bin/env bash
# Database backup: a compressed pg_dump (custom format) of the compose Postgres, written to BACKUP_DIR.
# Backups older than BACKUP_KEEP_DAYS are deleted. Run it daily from cron, e.g.:
#   17 2 * * * cd /opt/eti && scripts/db-backup.sh && scripts/db-restore-test.sh >> /var/log/eti-backup.log 2>&1
# Copy BACKUP_DIR to storage outside this server (another region/provider) - a backup on the same disk
# does not survive losing the server.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a

BACKUP_DIR="${BACKUP_DIR:-$PWD/backups}"
KEEP_DAYS="${BACKUP_KEEP_DAYS:-14}"
DB="${POSTGRES_DB:-eti}"
USER_="${POSTGRES_USER:-eti}"
COMPOSE=(docker compose --env-file .env -f infra/docker-compose.yml)

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
file="$BACKUP_DIR/eti-$stamp.dump"

# Written to a temporary name first, so an interrupted dump never looks like a valid backup.
"${COMPOSE[@]}" exec -T postgres pg_dump -U "$USER_" -d "$DB" -Fc -Z 6 > "$file.part"
mv "$file.part" "$file"
chmod 600 "$file"
sha256sum "$file" > "$file.sha256"

find "$BACKUP_DIR" -maxdepth 1 -name 'eti-*.dump*' -mtime "+$KEEP_DAYS" -delete
echo "backup ok: $file ($(du -h "$file" | cut -f1))"
