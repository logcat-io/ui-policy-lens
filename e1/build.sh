#!/bin/sh
# 깨끗한 clone에서: 사전 codegen → 앱·검사기 이미지 빌드. Docker socket 마운트나 DinD는 쓰지 않는다.
set -eu
cd "$(dirname "$0")/.."
sh e1/codegen.sh
sha=$(git rev-parse --short=12 HEAD 2>/dev/null || echo unknown)
docker build -f Dockerfile.app --build-arg "BUILD_SHA=$sha" -t lens-e1-app:local .
docker build -f Dockerfile.runner --target runtime --build-arg "BUILD_SHA=$sha" -t lens-e1-runner-ship:local .
docker build -f Dockerfile.runner --target local-tls --build-arg "BUILD_SHA=$sha" -t lens-e1-runner:local .
