# CesiumJS 번들 (앱 assets)

이 폴더의 파일은 CesiumJS 를 **받은 그대로**(바이트 변경 없음) 옮긴 것이다. 실행 중에 CDN 에서 받지 않는다. 우리가 쓰는 부분은 이 폴더 밖(`../map.js`, `../terrarium-provider.js`)에 있다.

| 항목 | 값 |
|---|---|
| 판 | **1.147.0** (고정. 판을 올릴 때는 docs/tech/decisions.md 9절 「번들」 목록·트래픽 확인과 이 파일을 함께 다시 한다) |
| 내려받은 곳 | npm 레지스트리 `cesium@1.147.0` — <https://registry.npmjs.org/cesium/-/cesium-1.147.0.tgz> |
| 배포본 SHA-256 | `a9afe11e35e62ade1971cf6df5ccefe46cd7a9b864bebc89d7532e9bcc173371` (`cesium-1.147.0.tgz`) |
| npm 무결성 값 | `sha512-gY5TF0rSyIMtnSIFHUuiHnrCuhdKaHUzLWFcjxytsdheKfKtYYOWicIWMypGjwYfnmJrgPgNF7HNjO9SK/JIkw==` |
| 라이선스 | Apache-2.0 (`LICENSE.md` — 안에 묶인 제3자 코드의 라이선스 목록 포함. GPL·LGPL·AGPL 계열 없음: MIT·BSD-3-Clause·Apache-2.0·ISC) |

## 들어 있는 파일 (배포본의 `package/` 기준 경로)

| 이 폴더의 경로 | 배포본 안의 경로 | SHA-256 |
|---|---|---|
| `Cesium.js` | `Build/Cesium/Cesium.js` | `ca180396f07e0c96f5f53b4d18d95ffab7a8a2b5cc115aa9a6fe7037a043c2c7` |
| `Widgets/widgets.css` | `Build/Cesium/Widgets/widgets.css` | `702c5adf3d16ec7f1c03cc5fb7ecb823af6c59fa192789fb2c859ac7a11f4a0c` |
| `Assets/approximateTerrainHeights.json` | `Build/Cesium/Assets/approximateTerrainHeights.json` | `36466e2dc84f6c173b609ffc704bc021cd9fdb33c287570bf57e4f566b58e6a6` |
| `Assets/IAU2006_XYS/IAU2006_XYS_18.json` | `Build/Cesium/Assets/IAU2006_XYS/IAU2006_XYS_18.json` | `19ec8e50b7a8604bcd93bf20850f033e153242663107f372e3af09194f903497` |
| `LICENSE.md` | `LICENSE.md` | `721844bc0cdaa9b1a9a145dbca1f981e2de15a7e200a5d1fd9f5f1eed8e5d030` |

넣지 않은 것: `Workers/`(실행해 보니 필요 없었다 — decisions.md 9절 「번들」), `Assets/Images/ion-credit.png`(ion 로고는 `CreditDisplay.cesiumCredit = undefined` 로 띄우지 않는다), 하늘 상자·해·달 텍스처, 3D Tiles·glTF 디코더.

## 대조하는 법

`sh scripts/verify-cesium-bundle.sh` — 배포본을 내려받아(임시 폴더) 위 표의 파일이 바이트까지 같은지 확인한다. 받은 파일의 SHA-256 은 위 값과 맞아야 한다.

이 폴더는 `.gitattributes` 에서 `-text` 로 두었다(줄끝 변환 없음). 변환되면 해시가 달라진다.
