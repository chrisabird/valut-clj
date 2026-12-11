#!/bin/sh
# Fail early and legibly when the volume is not set up, rather than letting
# the JVM start and every request fail. The writability preflight is the
# original's idea, kept: permission bits are not proof - a ':ro' volume, a
# read-only filesystem, or SELinux all leave mode and owner looking perfect.
set -e

DB="${DB_URL:-jdbc:sqlite:/data/vault.db}"
# Strip the jdbc prefix to get the file path.
FILE=$(printf '%s' "$DB" | sed -e 's|^jdbc:sqlite:||')
DIR=$(dirname "$FILE")

if [ ! -d "$DIR" ]; then
    echo "vault: no directory at $DIR - mount a volume there." >&2
    exit 1
fi

if [ ! -f "$FILE" ]; then
    echo "vault: no database at $FILE." >&2
    echo "       The database is not part of the image; it comes from the mounted" >&2
    echo "       volume. Migrate your existing vault.db with:" >&2
    echo "         clojure -M:migrate-vault /old/vault.db $FILE" >&2
    echo "       or build one with 'mise run import'." >&2
    exit 1
fi

# The directory must be writable, not just the file: SQLite writes its
# rollback journal beside the database. An actual write probe, not mode bits:
# touch a file and remove it - cheap, and it fails on :ro mounts and SELinux
# denials that a [ -w ] test sails past.
if ! touch "$DIR/.vault-write-probe" 2>/dev/null; then
    echo "vault: $DIR is not writable by uid $(id -u):$(id -g)." >&2
    echo "       Fix on the host: make this uid the owner of the mounted" >&2
    echo "       directory (see the README for the exact command for your" >&2
    echo "       shell), or set 'user:' in docker-compose.yml to your own uid:gid." >&2
    exit 1
fi
rm -f "$DIR/.vault-write-probe"

exec "$@"
