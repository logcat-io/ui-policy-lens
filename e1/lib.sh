# codegen 생성물 검증에 쓰는 해시 함수. 호스트(mac)와 Linux 빌더 양쪽에서 같은 결과를 낸다.
sha() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
tree_hash() { (cd "$1" && find . -type f | LC_ALL=C sort | while read -r f; do sha "$f"; done | sha | cut -d' ' -f1); }
files_hash() { for f in "$@"; do sha "$f"; done | LC_ALL=C sort | sha | cut -d' ' -f1; }
