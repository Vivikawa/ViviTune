#!/bin/sh
# Собирает sing-box.exe из podkop-engine (форк sing-box 1.14.11: https://github.com/podkop-net/sing-box)
# в src/ViviTune/third_party/. Нужны git и Go 1.26+. Код берётся из нашего зеркала https://github.com/Vivikawa/sing-box.
# Новый коммит форка: синхронизировать зеркало, поменять COMMIT и VERSION.
set -e
COMMIT=e3b4eb31bf4ec8dc91419bdad5f55b5b4d9c92c5
VERSION=1.14.11-pdk-r35
dst="$(cd "$(dirname "$0")/.." && pwd)/src/ViviTune/third_party"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git -C "$tmp" init -q
git -C "$tmp" fetch -q --depth 1 https://github.com/Vivikawa/sing-box.git "$COMMIT"
git -C "$tmp" checkout -q FETCH_HEAD
mkdir -p "$dst"
cd "$tmp"
GOTOOLCHAIN=go1.26.12 CGO_ENABLED=0 GOOS=windows GOARCH=amd64 go build -trimpath \
  -tags with_gvisor,with_quic,with_utls,with_clash_api,badlinkname,tfogo_checklinkname0 \
  -ldflags "-X 'github.com/sagernet/sing-box/constant.Version=$VERSION' $(cat release/LDFLAGS) -s -w -buildid=" \
  -o "$dst/sing-box.exe" ./cmd/sing-box
"$dst/sing-box.exe" version
