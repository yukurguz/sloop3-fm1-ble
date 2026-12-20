# SPDX-License-Identifier: GPL-3.0-only
# Source from the repo root. Pin the two public source trees; no toolchain installation.
set -eu
FBLE=${FBLE:-../fble}
SDK=${SDK:-../lzma-ref}
check_pin() {
  if [ ! -d "$1/.git" ]; then
    git init -q "$1"
    git -C "$1" fetch --depth 1 "https://github.com/$2.git" "$3"
    git -C "$1" checkout -q --detach FETCH_HEAD
  fi
  test "$(git -C "$1" rev-parse HEAD)" = "$3" && git -C "$1" diff --quiet HEAD -- ||
    { echo "Expected clean $2 at $3 (set FBLE or SDK)" >&2; exit 1; }
}
check_pin "$SDK" ip7z/7zip d3296e39e1f1f92c7b41c0c3848e65640428d42d
check_pin "$FBLE" jmarianski/fble a0552884ab74ebc79b2384b0f653a607e4aef4bc
