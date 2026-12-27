#!/usr/bin/env bash
# Builds cloudflared (Apache-2.0, github.com/cloudflare/cloudflared) for Android and drops it
# where Gradle packages native libraries. The binary is not committed; run this before
# assembling. arm64 goes in every build; x86_64 only in debug builds (emulator).
set -euo pipefail
VERSION="${CLOUDFLARED_VERSION:-2026.9.3}"
TOOLS="${PREX_TOOLCHAIN:-$HOME/Documents/KnightOS/toolchain}"
SRC="$TOOLS/cloudflared-src"
APP="$(cd "$(dirname "$0")/.." && pwd)/app/src"
export PATH="$TOOLS/go/bin:$PATH" GOPATH="$TOOLS/gopath" GOMODCACHE="$TOOLS/gopath/pkg/mod" \
       GOCACHE="$TOOLS/gocache" GOTOOLCHAIN=local GOFLAGS=-mod=mod CGO_ENABLED=0
[ -d "$SRC" ] || git clone -q --depth 1 --branch "$VERSION" https://github.com/cloudflare/cloudflared.git "$SRC"
[ "$(git -C "$SRC" describe --tags)" = "$VERSION" ] || { echo "cloudflared-src is not at $VERSION" >&2; exit 1; }
# Add tools/cloudflared-android-dns.go to cloudflared's main package without editing it.
OVERLAY="$TOOLS/cloudflared-overlay.json"
printf '{"Replace":{"%s":"%s"}}' "$SRC/cmd/cloudflared/prex_android_dns.go" \
  "$(cd "$(dirname "$0")" && pwd)/cloudflared-android-dns.go" > "$OVERLAY"

build() { # $1 GOOS, $2 GOARCH, $3 output
  mkdir -p "$(dirname "$3")"
  (cd "$SRC" && GOOS="$1" GOARCH="$2" go build -overlay "$OVERLAY" -trimpath -ldflags "-s -w -X main.Version=$VERSION" -o "$3" ./cmd/cloudflared)
  echo "$(sha256sum "$3" | cut -c1-16)…  $3"
}
build android arm64 "$APP/main/jniLibs/arm64-v8a/libcloudflared.so"
# android/amd64 needs the NDK; a static linux binary runs fine on the x86_64 emulator.
build linux amd64 "$APP/debug/jniLibs/x86_64/libcloudflared.so"
