#!/bin/sh
# 격리된 임시 PostgreSQL(Testcontainers)에 같은 migration을 적용해 jOOQ 생성물과 manifest를 만든다.
# 운영 DB에는 연결하지 않는다. 결과는 e1/generated/에 놓이고 이미지 빌드가 해시를 검증한다.
set -eu
cd "$(dirname "$0")/.."
. e1/lib.sh
./gradlew :backend:generateJooq --rerun-tasks -q
rm -rf e1/generated
mkdir -p e1/generated
cp -R backend/build/generated/jooq e1/generated/jooq
migrations=$(files_hash backend/src/main/resources/db/migration/*.sql)
codegen=$(files_hash backend/src/codegen/kotlin/lens/codegen/*.kt backend/build.gradle.kts)
generated=$(tree_hash e1/generated/jooq)
cat > e1/generated/manifest.env <<MANIFEST
MIGRATIONS_SHA256=$migrations
CODEGEN_SHA256=$codegen
GENERATED_SHA256=$generated
MANIFEST
cat e1/generated/manifest.env
