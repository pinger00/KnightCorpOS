#!/bin/sh
set -eu
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$root/tools/wifi-probe"
mkdir -p "$root/app/src/main/jniLibs/arm64-v8a" "$root/app/src/debug/jniLibs/x86_64"
# Pion's pinned anet dependency links Android interface helpers into the Go runtime.
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -trimpath -ldflags '-s -w -checklinkname=0' -o "$root/app/src/main/jniLibs/arm64-v8a/libwifiprobe.so" .
CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -trimpath -ldflags '-s -w' -o "$root/app/src/debug/jniLibs/x86_64/libwifiprobe.so" .
