#!/bin/sh
# 운영형 compose 기동. 비밀은 e1/.env에 임의로 만든다(gitignore).
set -eu
cd "$(dirname "$0")"
sh make-certs.sh >/dev/null
mkdir -p out && chmod 777 out
[ -f .env ] || printf 'LENS_DB_PASSWORD=%s\nLENS_RUNNER_KEY=%s\n' "$(openssl rand -hex 16)" "$(openssl rand -hex 24)" > .env
[ "${SKIP_BUILD:-}" = 1 ] || sh build.sh
docker compose -f compose.yaml --env-file .env up -d --wait
