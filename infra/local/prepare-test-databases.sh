#!/bin/sh
set -eu
cd "$(dirname "$0")"
docker compose exec -T postgres sh -ec '
    for db in weavo_auth_test weavo_control_test weavo_data_test; do
        if ! psql -U "$POSTGRES_USER" -d weavo -Atc "SELECT datname FROM pg_database" | grep -Fxq "$db"; then
            createdb -U "$POSTGRES_USER" "$db"
        fi
    done'
