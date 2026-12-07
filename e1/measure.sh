#!/bin/sh
# D39: 운영형 compose + TLS에서 cold 3회, warm 20회, 동시 10쌍, 대기 6/실행 2 상태를 잰다.
# 시험 전용 계측(LENS_TIMING_LOG, LENS_WORKER_TIMING_LOG)을 .env에 켠 상태로 실행한다.
set -eu
cd "$(dirname "$0")"
dc() { docker compose -f compose.yaml --env-file .env "$@"; }
grep -q LENS_TIMING_LOG .env || printf 'LENS_TIMING_LOG=/out/timing.jsonl\nLENS_WORKER_TIMING_LOG=/out/worker-timing.jsonl\n' >> .env
rm -f out/timing.jsonl out/worker-timing.jsonl out/driver.jsonl
dc up -d --wait >/dev/null
drive() { dc exec -T runner node /app/e1/d39-driver.ts "$@"; }
echo "== cold x3 (app+runner 재시작 뒤 첫 run)"
for i in 1 2 3; do
  dc restart app runner >/dev/null; dc up -d --wait >/dev/null
  drive --phase one --label "cold$i"
done
echo "== warm x20"; drive --phase warm
echo "== 동시 10쌍"; drive --phase pairs
echo "== 대기 6 / 실행 2"
dc stop runner >/dev/null
dc run --rm -d --no-deps --name lens-e1-queue runner node /app/e1/d39-driver.ts --phase queue-fill >/dev/null
# 7개 run 시도가 끝날 때까지 기다린 뒤 검사기를 켠다.
until grep -q '"label":"fill-7"' out/driver.jsonl 2>/dev/null; do sleep 3; done
dc start runner >/dev/null
until ! docker ps -q --filter name=lens-e1-queue | grep -q .; do sleep 3; done
echo done
