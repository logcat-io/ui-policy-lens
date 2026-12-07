#!/bin/sh
# Chromium의 NSS 프로필과 Node에 로컬 CA만 신뢰시킨 뒤 명령을 실행한다. 시스템 trust store는 건드리지 않는다.
set -eu
mkdir -p "$HOME/.pki/nssdb"
[ -f "$HOME/.pki/nssdb/cert9.db" ] || certutil -d "sql:$HOME/.pki/nssdb" -N --empty-password
certutil -d "sql:$HOME/.pki/nssdb" -A -t "C,," -n lens-e1-ca -i /certs/ca.crt
export NODE_EXTRA_CA_CERTS=/certs/ca.crt
exec "$@"
