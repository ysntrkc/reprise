#!/usr/bin/env bash
# Restores a dump into a throwaway PostgreSQL and asserts it came back.
# Usage: deploy/verify-backup.sh <dump-file>
#
# This is the whole point of the backup job. A `pg_dump` that exits 0 and leaves a file on disk
# proves that pg_dump ran, not that the file is a database -- and the difference only surfaces on
# the day someone needs it. So every backup is restored the moment it is taken, by this script,
# and a backup that cannot be restored fails the run rather than being uploaded.
#
# Runnable by hand against any dump, which is the other half: the day you do need to restore,
# the command you reach for is one that has been run hundreds of times, not one you are writing
# for the first time under pressure.
set -uo pipefail

DUMP="${1:?usage: verify-backup.sh <dump-file>}"
CONTAINER="reprise-restore-check-$$"
PGIMAGE="postgres:18-alpine"
PGPASS="verify-only-$$"

fails=0

check() {
  local label="$1" expected="$2" actual="$3"
  if [ "$expected" = "$actual" ]; then
    printf '  ok    %-46s %s\n' "$label" "$actual"
  else
    printf '  FAIL  %-46s expected %s, got %s\n' "$label" "$expected" "$actual"
    fails=$((fails + 1))
  fi
}

at_least() {
  local label="$1" floor="$2" actual="$3"
  if [ -n "$actual" ] && [ "$actual" -ge "$floor" ] 2>/dev/null; then
    printf '  ok    %-46s %s (>= %s)\n' "$label" "$actual" "$floor"
  else
    printf '  FAIL  %-46s expected at least %s, got %s\n' "$label" "$floor" "${actual:-nothing}"
    fails=$((fails + 1))
  fi
}

cleanup() {
  docker rm -f "$CONTAINER" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "== the file"
if [ ! -s "$DUMP" ]; then
  echo "  FAIL  the dump is missing or empty: $DUMP"
  echo "        Nothing below can run, so this exits here rather than reporting a restore"
  echo "        that never happened."
  exit 1
fi
# Custom-format dumps begin with the five bytes PGDMP. Checking them separates "pg_dump wrote a
# dump" from "something wrote a file" -- an error message captured into the output file is a
# perfectly good non-empty file, and every later step would report the confusing consequences of
# that rather than the cause.
magic=$(head -c 5 "$DUMP")
check "custom-format magic bytes" "PGDMP" "$magic"
printf '  ok    %-46s %s bytes\n' "size" "$(wc -c < "$DUMP" | tr -d ' ')"
if [ "$magic" != "PGDMP" ]; then
  echo "        Refusing to restore a file that is not a custom-format dump."
  exit 1
fi

echo "== a throwaway database"
docker run -d --name "$CONTAINER" -e POSTGRES_PASSWORD="$PGPASS" -e POSTGRES_DB=verify \
  "$PGIMAGE" >/dev/null || { echo "  FAIL  could not start $PGIMAGE"; exit 1; }

# Probe TCP (-h 127.0.0.1), not the unix socket. The image first runs a temporary init-time server
# that listens on the socket only, then restarts into the real one; a socket probe can pass during
# init and pg_restore then hits the restart. A failure at this step on 2026-10-26 that vanished
# the next day with no code change is consistent with that race.
for _ in $(seq 1 60); do
  if docker exec "$CONTAINER" pg_isready -h 127.0.0.1 -U postgres -d verify >/dev/null 2>&1; then
    break
  fi
  sleep 1
done
if ! docker exec "$CONTAINER" pg_isready -h 127.0.0.1 -U postgres -d verify >/dev/null 2>&1; then
  echo "  FAIL  the throwaway database never became ready"
  exit 1
fi
printf '  ok    %-46s %s\n' "ready" "$PGIMAGE"

echo "== the restore"
# --no-owner/--no-privileges because the roles this dump names do not exist here and are not what
# is being tested: the question is whether the data comes back, not whether a throwaway container
# can reproduce production's role list.
if docker exec -i "$CONTAINER" pg_restore --no-owner --no-privileges -h 127.0.0.1 -U postgres -d verify \
     < "$DUMP" > /tmp/restore-$$.log 2>&1; then
  printf '  ok    %-46s %s\n' "pg_restore" "exit 0"
else
  echo "  FAIL  pg_restore exited non-zero. Last lines:"
  tail -20 "/tmp/restore-$$.log" | sed 's/^/        /'
  fails=$((fails + 1))
fi
rm -f "/tmp/restore-$$.log"

q() {
  docker exec "$CONTAINER" psql -h 127.0.0.1 -U postgres -d verify -tAc "$1" 2>/dev/null | tr -d '[:space:]'
}

echo "== what came back"
# Flyway's own record is the one table that says the schema is complete rather than merely
# present: a half-restored database still has tables.
#
# 15 is a floor and deliberately not the number of migrations in this checkout. The dump is
# production's, and production may lawfully hold fewer than the checkout does: while a merged
# migration waits for its deploy, while CI is red on main, and always for a backup taken just
# before the deploy that adds one. A floor tied to the checkout would refuse those dumps -- and a
# refused dump is never uploaded. It would also fail every older backup this script is run against
# by hand, on the day one is needed. What says the history is whole is the next line, not this one.
at_least "flyway migrations applied" 15 "$(q 'select count(*) from flyway_schema_history')"
check "failed migrations" "0" "$(q 'select count(*) from flyway_schema_history where success = false')"
at_least "tables in public" 15 "$(q "select count(*) from information_schema.tables where table_schema = 'public'")"
# Rows, not just structure. A dump restored with --schema-only would pass everything above it.
at_least "users" 1 "$(q 'select count(*) from users')"
at_least "exercises (the catalogue)" 100 "$(q 'select count(*) from exercises')"

echo
if [ "$fails" -eq 0 ]; then
  echo "verify-backup: the dump restores and the data is there."
  exit 0
fi
echo "verify-backup: $fails check(s) failed — this dump is NOT a usable backup."
exit 1
