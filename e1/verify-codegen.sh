#!/bin/sh
# 생성물이 지금 migration·codegen 소스와 짝인지 확인한다. 다르거나 없으면 빌드를 실패시킨다.
set -eu
cd "$(dirname "$0")/.."
. e1/lib.sh
[ -f e1/generated/manifest.env ] || { echo "verify-codegen: manifest 없음. e1/codegen.sh를 먼저 실행해" >&2; exit 1; }
. e1/generated/manifest.env
check() { [ "$2" = "$3" ] || { echo "verify-codegen: $1 불일치 (manifest=$2 현재=$3)" >&2; exit 1; }; }
check migrations "$MIGRATIONS_SHA256" "$(files_hash backend/src/main/resources/db/migration/*.sql)"
check codegen "$CODEGEN_SHA256" "$(files_hash backend/src/codegen/kotlin/lens/codegen/*.kt backend/build.gradle.kts)"
check generated "$GENERATED_SHA256" "$(tree_hash e1/generated/jooq)"
echo "verify-codegen: ok"
