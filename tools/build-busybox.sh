#!/bin/sh
# Run in pinned Alpine 3.22 ARM64 build container; source archive is bundled.
set -eu
SOURCE=${1:?directory containing the extracted corresponding-source archive}
OUTPUT=${2:?output directory}
SOURCE=$(cd "$SOURCE" && pwd)
mkdir -p "$OUTPUT"; OUTPUT=$(cd "$OUTPUT" && pwd)
apk add --no-cache build-base=0.5-r3 gcc=14.2.0-r6 musl-dev=1.2.5-r12 linux-headers=6.14.2-r0
BUILD=$(mktemp -d /tmp/phone-busybox.XXXXXX)
trap 'rm -rf "$BUILD"' EXIT
cd "$BUILD"
tar -xf "$SOURCE/busybox-1.37.0.tar.bz2"
cd busybox-1.37.0
while IFS= read -r patch_name; do patch -p1 < "$SOURCE/$patch_name"; done < "$SOURCE/phone-patch-order.txt"
cp "$SOURCE/phone-android.config" .config
export SOURCE_DATE_EPOCH=1791303162
make silentoldconfig
make -j2 CONFIG_EXTRA_CFLAGS="-Os" CONFIG_EXTRA_LDFLAGS="-Wl,--build-id=none,-z,max-page-size=16384"
cp busybox "$OUTPUT/busybox-android.elf"
cp .config "$OUTPUT/final.config"
sha256sum "$OUTPUT/busybox-android.elf"
