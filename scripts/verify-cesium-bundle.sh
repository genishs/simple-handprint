#!/bin/sh
# assets 의 CesiumJS 번들이 npm 의 공식 배포본(cesium@1.147.0)과 바이트까지 같은지 확인한다.
#   sh scripts/verify-cesium-bundle.sh
# 임시 폴더에 배포본을 받아 풀고, app/src/main/assets/map/cesium/BUNDLE.md 의 표에 적은 파일들을 하나씩 대조한 뒤 임시 폴더를 지운다.
# 판을 올릴 때는 VERSION·TARBALL_SHA256 과 BUNDLE.md 를 함께 고친다.

set -eu

VERSION=1.147.0
TARBALL_SHA256=a9afe11e35e62ade1971cf6df5ccefe46cd7a9b864bebc89d7532e9bcc173371

root=$(git rev-parse --show-toplevel)
bundle="$root/app/src/main/assets/map/cesium"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

cd "$work"
curl -fsSL -o cesium.tgz "https://registry.npmjs.org/cesium/-/cesium-$VERSION.tgz"
got=$(sha256sum cesium.tgz | cut -d' ' -f1)
if [ "$got" != "$TARBALL_SHA256" ]; then
  echo "배포본의 SHA-256 이 다르다: $got" >&2
  exit 1
fi
mkdir x
tar xzf cesium.tgz -C x

fail=0
check() { # <이 폴더의 경로> <배포본 안의 경로>
  if cmp -s "$bundle/$1" "x/package/$2"; then
    echo "같음  $1"
  else
    echo "다름  $1" >&2
    fail=1
  fi
}
check Cesium.js Build/Cesium/Cesium.js
check Widgets/widgets.css Build/Cesium/Widgets/widgets.css
check Assets/approximateTerrainHeights.json Build/Cesium/Assets/approximateTerrainHeights.json
check Assets/IAU2006_XYS/IAU2006_XYS_18.json Build/Cesium/Assets/IAU2006_XYS/IAU2006_XYS_18.json
check LICENSE.md LICENSE.md

# 번들 폴더에 표에 없는 파일이 끼어들지 않았는지
extra=$(cd "$bundle" && find . -type f ! -name BUNDLE.md | sed 's|^\./||' | sort | grep -v -x -e Cesium.js -e Widgets/widgets.css -e Assets/approximateTerrainHeights.json -e Assets/IAU2006_XYS/IAU2006_XYS_18.json -e LICENSE.md || true)
if [ -n "$extra" ]; then
  echo "표에 없는 파일: $extra" >&2
  fail=1
fi
exit $fail
