# simple-handprint

발자취(footprint)를 손으로 직접 찍는다는 뜻의 이름이다. 구글이 자동으로 남기는 기록을, 사용자가 자기 손으로 꺼내 자기 드라이브에 찍어 둔다.

구글 지도 타임라인 내보내기 파일을 사용자 본인의 구글 드라이브에 백업하고, 앱 안에서 다시 보는 안드로이드 앱이다. 서버는 없다.

## 오픈소스로 공개하는 이유

이 앱은 위치기록이라는 민감한 데이터를 다룬다. 그래서 코드를 숨기지 않고 공개한다. 누구나 코드를 읽고 검증할 수 있어야 한다. 라이선스는 [MIT](LICENSE) 이다.

## 데이터 처리 방식 (투명성)

- 위치기록과 사진은 **사용자의 폰과 사용자 본인의 구글 드라이브에만** 저장된다.
- 개발자는 서버를 운영하지 않는다. 사용자의 위치기록·사진·드라이브 파일을 **받을 수도, 볼 수도 없다.**
- 드라이브 권한은 「이 앱이 만든 파일만」 접근하는 가장 좁은 범위(`drive.file`)만 쓴다.
- 앱은 **위치 권한을 요청하지 않는다.** 사용자가 직접 내보낸 파일만 읽는다.
- 구글 지도의 「타임라인 데이터 내보내기」 저장 화면에서 이 앱이 **저장 위치 후보로 보인다.** 그렇다고 다른 앱이 이 앱에 든 것을 볼 수 있는 것은 아니다. 저장 위치로 보이는 폴더는 **언제나 빈 것처럼** 보이고, 저장된 파일을 읽어 가는 길은 없다(이미 가져온 기록·원본 사본·DB 도 보이지 않는다). 저장된 파일은 앱을 열어 사용자가 「가져오기」를 눌러야 들어오고, 가져오기가 끝나거나 취소하면 지워진다.
- 하루 화면의 지도는 두 곳에서 타일을 받아 온다. 배경은 [OpenStreetMap](https://www.openstreetmap.org/copyright) 의 타일 서버(와 그 CDN), 지형 높이는 AWS 에 있는 [Mapzen 지형 타일](https://registry.opendata.aws/terrain-tiles/)이다. 이때 **지도로 본 지역(타일 번호)과 접속 IP, 앱 이름·버전과 이 레포 주소(User-Agent `simple-handprint/<버전> (+https://github.com/genishs/simple-handprint)`)가 그 두 제공자에게 전달된다.** 좌표·장소 ID·기록 내용은 보내지 않는다. 타일은 WebView 가 아니라 앱이 직접 받기 때문에, 두 제공자에게 가는 헤더는 앱이 정한 것(User-Agent 와 받을 형식)뿐이다 — 앱 패키지 이름(`X-Requested-With`)·기기 언어·브라우저 정보(Client Hints)·쿠키는 가지 않는다. 지도 엔진(CesiumJS)은 앱 안에 들어 있어 따로 받아 오지 않고, Cesium 의 클라우드 서비스(Cesium ion)는 쓰지 않는다. 처음 지도를 띄우기 전에 알리고, 설정에서 지도를 끄면 지도 관련 통신은 하지 않는다.
- 이 약속을 누구나 코드로 확인할 수 있도록 전체 소스를 공개한다.
- 사용 통계는 아직 쓰지 않는다. 추가하게 되면 좌표가 없는 익명 집계만 쓰고, 이 문서와 처리방침에 먼저 밝힌다.

**English summary:** Your location history and photos stay on your phone and in your own Google Drive only. There is no server, and the developer cannot receive or see your data. The app uses only the narrowest Drive scope (`drive.file`, files created by this app), does not request the location permission, and reads only the export file you provide. The day-view map loads tiles from two providers: the background from the [OpenStreetMap](https://www.openstreetmap.org/copyright) tile servers (and their CDN), and terrain elevation from the [Mapzen terrain tiles](https://registry.opendata.aws/terrain-tiles/) hosted on AWS. This reveals the map area you view (tile numbers), your IP address and the app name and version plus this repository's address (the User-Agent `simple-handprint/<version> (+https://github.com/genishs/simple-handprint)`) to those two providers, but never your coordinates, place IDs or records. The app downloads the tiles itself instead of letting the WebView do it, so the only headers those providers receive are the ones the app chooses (User-Agent and the accepted type): no app package name (`X-Requested-With`), device language, browser hints (Client Hints) or cookies. The map engine (CesiumJS) is bundled in the app, and Cesium's cloud service (Cesium ion) is not used. You are told before the first map loads, and turning the map off in settings stops all map-related network traffic. This app shows up as a save location in the save dialog of the Timeline export, but other apps cannot see anything stored in it: the folder always looks empty, there is no way to read a saved file back, and imported records, original copies and the database are not exposed. A saved file is imported only after you open the app and tap Import, and it is deleted once the import ends or is cancelled. The full source is public so anyone can verify this. No usage analytics today; if ever added, only anonymous aggregates without coordinates, announced here and in the privacy policy first.

## 로드맵

버전은 `major.minor.빌드번호` 형식이고 0.1 에서 시작한다.

- **0.1** — 앱 골격, 타임라인 파일 스트리밍 파싱, 날짜별 기록 보기(3D 지형 위의 하루 지도 포함), 파일 내보내는 법 안내, 내보내기 저장 화면에서 이 앱을 저장 위치로 골라 곧바로 가져오기로 잇기, 다국어를 위한 구조(번역은 0.4~0.5)
- **0.2** — 구글 드라이브 보관과 새 폰 복원, 백업 완료 확인
- **0.3** — 백업 알림, 경과일 표시, 「구글 타임라인에 되돌려 넣을 수 없음」 안내
- **0.4** — 시군구 색칠 지도, 카드 이미지, 폰 안 추천 장소 이름(집·회사 표시 + 행정동 + 방문 순위)
- **0.5** — 처리방침, 비공개 시험, 스토어 등록
- **그 뒤** — 공개 POI 로 근처 상호 추천, 사진·스토리

기획 문서는 [`docs/planning/`](docs/planning/README.md) 에 있다.

기여 방법(브랜치·PR·커밋 관례)은 [CONTRIBUTING.md](CONTRIBUTING.md) 를 본다.

## 경고: `private-data/` 는 커밋 금지

`private-data/` 는 개인 위치기록(구글 타임라인 내보내기 파일)을 두는 폴더다. **이 폴더의 내용은 절대 커밋하면 안 된다.**

안전장치는 두 겹이다.

1. `.gitignore` — `private-data/` 와 타임라인 파일 이름 패턴(`Timeline*.json`, `*timeline*.json`, `Records.json`, `location-history*.json`, `*.json.gz`)을 무시한다.
2. 로컬 pre-commit 훅 — 위 경로·이름의 파일이 스테이징되면 커밋을 거부한다. `git add -f` 로 억지로 넣어도 막힌다.

### 훅 설치 (클론한 뒤 한 번)

`.git/hooks` 는 레포에 커밋되지 않는 로컬 전용이다. 그래서 클론할 때마다 설치해야 한다.

```sh
sh scripts/install-hooks.sh
```

Windows 는 Git Bash 에서 실행한다.
