#!/bin/sh
# lens.test용 로컬 CA와 서버 인증서. e1/certs/에만 만든다(gitignore). 시스템 trust store·hosts는 건드리지 않는다.
set -eu
cd "$(dirname "$0")"
mkdir -p certs && cd certs
[ -f ca.crt ] && { echo "certs 이미 있음"; exit 0; }
openssl req -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.crt -days 30 -subj "/CN=lens e1 local CA" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -keyout lens.key -out lens.csr -subj "/CN=lens.test" 2>/dev/null
printf 'subjectAltName=DNS:lens.test\nbasicConstraints=CA:FALSE\nkeyUsage=digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\n' > ext.cnf
openssl x509 -req -in lens.csr -CA ca.crt -CAkey ca.key -CAcreateserial -out lens.crt -days 30 -extfile ext.cnf 2>/dev/null
rm -f lens.csr ext.cnf ca.srl
# 컨테이너 UID가 읽는다. 로컬 시험용 키이고 30일 뒤 만료된다.
chmod 644 ca.crt lens.crt lens.key; chmod 600 ca.key
ls
