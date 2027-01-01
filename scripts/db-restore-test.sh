#!/usr/bin/env bash
# Proves the latest backup can be restored: loads it into a temporary database on the same Postgres server,
# compares row counts of the main tables with the live database, then drops the temporary database.
# Exit code 0 only if the restore succeeded and no table that has rows in the live database came back empty.
# Pass a file to test a specific backup; default is the newest one in BACKUP_DIR.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; [ -f .env ] && . ./.env; set +a

BACKUP_DIR="${BACKUP_DIR:-$PWD/backups}"
DB="${POSTGRES_DB:-eti}"
USER_="${POSTGRES_USER:-eti}"
TMP_DB="eti_restore_test"
COMPOSE=(docker compose --env-file .env -f infra/docker-compose.yml)
psql() { "${COMPOSE[@]}" exec -T postgres psql -U "$USER_" -v ON_ERROR_STOP=1 -Atq "$@"; }

file="${1:-$(ls -1t "$BACKUP_DIR"/eti-*.dump 2>/dev/null | head -1)}"
[ -n "$file" ] && [ -f "$file" ] || { echo "no backup found in $BACKUP_DIR" >&2; exit 1; }
if [ -f "$file.sha256" ]; then sha256sum -c --quiet "$file.sha256"; fi

cleanup() { psql -d postgres -c "DROP DATABASE IF EXISTS $TMP_DB" >/dev/null 2>&1 || true; }
trap cleanup EXIT
cleanup
psql -d postgres -c "CREATE DATABASE $TMP_DB"
"${COMPOSE[@]}" exec -T postgres pg_restore -U "$USER_" -d "$TMP_DB" --no-owner --exit-on-error < "$file"

fail=0
for t in users organizations tenders tender_versions tender_results company_profiles saved_tenders subscriptions \
         flyway_schema_history; do
  live=$(psql -d "$DB" -c "select count(*) from $t")
  restored=$(psql -d "$TMP_DB" -c "select count(*) from $t")
  status=ok
  if [ "$restored" -eq 0 ] && [ "$live" -gt 0 ]; then status=FAIL; fail=1; fi
  printf '%-24s live=%-9s restored=%-9s %s\n' "$t" "$live" "$restored" "$status"
done
migrations=$(psql -d "$TMP_DB" -c "select max(version::int) from flyway_schema_history where success")
echo "restored schema version: V$migrations"
[ "$fail" -eq 0 ] && echo "restore test ok: $file" || { echo "restore test FAILED: $file" >&2; exit 1; }
