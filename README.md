# 심플 손자취 (simple-handprint)

쌓이기만 하던 발자취에 추억과 생명을 불어넣는 것이 목표입니다.

**구글 타임라인은 그대로, 사본만 간직합니다.**

**1. 무엇을 하나요**\
구글 타임라인의 내 발자취를 이 폰에 보관하고, 달력과 지도로 다시 봅니다. 구글에서 지워져도 여기에는 남습니다.

**2. 어떻게 하나요**\
타임라인을 내보내 이 앱에 저장하고, 앱을 열어 「열기」를 누르면 됩니다.

**3. 원본은 괜찮나요**\
건드리지 않습니다. 이 앱에서 기록을 지워도 구글 타임라인은 그대로입니다.

**4. 기록은 어디에 있나요**\
이 폰 안에 있습니다. 개발자는 볼 수 없습니다. 백업 파일을 만들면 직접 고른 곳에도 저장됩니다. 지도를 켜면, 지도로 본 지역은 지도를 내주는 곳에 전달됩니다.

**5. 폰을 잃어버리면요**\
기록도 함께 사라집니다. 백업 파일을 만들어 드라이브처럼 폰 밖에 두세요. 새 폰에서 그 파일을 열면 되살아납니다.

**6. 앞으로는**\
쌓이기만 하던 발자취에 사진과 이야기를 더해, 추억과 생명을 불어넣겠습니다. 새로운 데이터를 다루는 기능은 먼저 설명하고, 동의하신 경우에만 켭니다.

## 더 자세히

발자취(footprint)를 손으로 직접 찍는다는 뜻의 이름이다. 구글이 자동으로 남기는 기록을, 사용자가 자기 손으로 꺼내 따로 간직한다.

구글 지도 타임라인 내보내기 파일을 사용자 본인의 폰에 보관하고, 앱 안에서 다시 보는 안드로이드 앱이다. 서버는 없다.

**기록은 폰 안에 보관하고, 0.2 부터는 백업 파일을 만들어 원하는 곳에 두었다가 되살릴 수 있다. 본인 구글 드라이브 자동 백업(스토어 등록 뒤 계획)은 아직 없다.**

구글에서는 오래된 기록이 자동으로 지워질 수 있지만, 이 앱에 가져온 기록은 남는다.

- 새 기록은 저절로 들어오지 않는다. 가끔 다시 내보낸다. 메뉴가 어디 있는지는 앱의 「타임라인 파일 내보내는 법」 화면에서 차례대로 안내한다.
- 같은 기록은 두 번 쌓이지 않는다. 구글에서 내용이 바뀐 기록은 새 내용으로 바뀐다.
- 위치를 직접 수집하지 않고, 위치 권한도 요청하지 않는다.
- 다른 앱은 이 앱의 기록을 볼 수 없다.
- 가져온 파일의 원본도 최근 3개까지 압축해 함께 둔다.
- 앱을 지우면 앱 안의 기록도 지워진다. 지우기 전에 백업 파일을 열어 확인한다.
- 백업 파일에는 기록과 붙인 장소 이름만 담긴다. 지도 설정과 가져온 원본 파일의 사본은 담기지 않는다. 암호가 없으니 나만 볼 수 있는 곳에 둔다.
- 본인 구글 드라이브에 자동으로 백업하는 기능도 넣을 예정이다. 직접 연결했을 때만 동작하고, 이 앱이 만든 파일만 다룬다.
- 사진은 어디에서 어느 쪽을 바라보고 찍었는지까지 3D 지도에 남기는 것이 목표다(아직 만들지 않았다). 이 이야기도 앱에 보관한 사본 위에 만든다. 앱이 구글 타임라인을 직접 읽거나 고칠 수 있는 공식 API 는 [찾지 못했다](docs/planning/03-revision-backup-first.md).

## 오픈소스로 공개하는 이유

이 앱은 위치기록이라는 민감한 데이터를 다룬다. 그래서 코드를 숨기지 않고 공개한다. 누구나 코드를 읽고 검증할 수 있어야 한다. 라이선스는 [MIT](LICENSE) 이다.

## 데이터 처리 방식 (투명성)

- 위치기록은 **사용자의 폰 안에** 저장된다. 그 밖에는 사용자가 직접 만든 백업 파일(저장할 곳은 사용자가 고른다)에만 담긴다. 직접 연결한 경우의 **사용자 본인의 구글 드라이브** 자동 백업은 아직 없는 기능이다. 기록은 보내지 않지만, 지도를 켜면 **지도로 본 지역**은 아래의 두 곳에 전달된다.
- 개발자는 서버를 운영하지 않는다. 사용자의 위치기록·사진·드라이브 파일을 **받을 수도, 볼 수도 없다.**
- 앱은 드라이브에 직접 연결하지 않는다. 드라이브 백업(스토어 등록 뒤 계획)은 「이 앱이 만든 파일만」 접근하는 가장 좁은 범위(`drive.file`)만 쓴다.
- 앱은 **위치 권한을 요청하지 않는다.** 사용자가 직접 고르거나 보낸 파일만 읽는다.
- 구글 지도의 「타임라인 데이터 내보내기」 저장 화면에서 이 앱이 **저장 위치 후보로 보인다.** 그렇다고 다른 앱이 이 앱에 든 것을 볼 수 있는 것은 아니다. 저장 위치로 보이는 폴더는 **언제나 빈 것처럼** 보이고, 저장된 파일을 읽어 가는 길은 없다(이미 가져온 기록·원본 사본·DB 도 보이지 않는다). 저장된 파일은 앱을 열어 사용자가 「열기」를 눌러야 들어오고, 가져오기가 끝나거나 취소하면 지워진다.
- 하루 화면의 지도는 두 곳에서 타일을 받아 온다. 배경은 [OpenStreetMap](https://www.openstreetmap.org/copyright) 의 타일 서버(와 그 CDN), 지형 높이는 AWS 에 있는 [Mapzen 지형 타일](https://registry.opendata.aws/terrain-tiles/)이다. 이때 **지도로 본 지역(타일 번호)과 접속 IP, 앱 이름·버전과 이 레포 주소(User-Agent `simple-handprint/<버전> (+https://github.com/genishs/simple-handprint)`)가 그 두 제공자에게 전달된다.** 좌표·장소 ID·기록 내용은 보내지 않는다. 타일은 WebView 가 아니라 앱이 직접 받기 때문에, 두 제공자에게 가는 헤더는 앱이 정한 것(User-Agent 와 받을 형식)뿐이다 — 앱 패키지 이름(`X-Requested-With`)·기기 언어·브라우저 정보(Client Hints)·쿠키는 가지 않는다. 지도 엔진(CesiumJS)은 앱 안에 들어 있어 따로 받아 오지 않고, Cesium 의 클라우드 서비스(Cesium ion)는 쓰지 않는다. 처음 지도를 띄우기 전에 알리고, 설정에서 지도를 끄면 지도 관련 통신은 하지 않는다.
- 앱의 정보 화면에서 개인정보처리방침과 「의견 보내기」를 연다. 둘 다 앱은 아무것도 보내지 않고 **기기의 브라우저로 주소를 열 뿐**이다. 의견 설문에는 앱 이름·앱 버전·안드로이드 버전·접수번호(누를 때마다 월일과 무작위 4글자로 새로 만들며 저장하지 않음)만 미리 채워지고, 내용은 직접 적어 제출한다. 설문에 위치 기록이나 지도 화면은 붙이지 않는다.
- 이 약속을 누구나 코드로 확인할 수 있도록 전체 소스를 공개한다.
- 사용 통계는 아직 쓰지 않는다. 추가하게 되면 좌표가 없는 익명 집계만 쓰고, 이 문서와 처리방침에 먼저 밝힌다.

**English summary:** The goal is to bring memories and life to a trail of footsteps that otherwise just keeps piling up. The app keeps its own copy of the Timeline file you export and shows it by day; it never edits or deletes your Google Timeline. A goal that is not built yet: adding your own notes and photos to your days, including where each photo was taken from and which way it faced on the 3D map; anything that handles new data, such as reading photos or sharing, will be explained first and turned on only if you agree. Your location history is kept on your phone. From version 0.2 you can save it to a backup file in a place you choose and restore from that file; the file has no password. Automatic backup to your own Google Drive (planned after the store release) is not available yet. There is no server, and the developer cannot receive or see your data. The planned Drive backup will use only the narrowest scope (`drive.file`, files created by this app). The app does not request the location permission, and reads only the files you choose or send to it. The day-view map loads tiles from two providers: the background from the [OpenStreetMap](https://www.openstreetmap.org/copyright) tile servers (and their CDN), and terrain elevation from the [Mapzen terrain tiles](https://registry.opendata.aws/terrain-tiles/) hosted on AWS. This reveals the map area you view (tile numbers), your IP address and the app name and version plus this repository's address (the User-Agent `simple-handprint/<version> (+https://github.com/genishs/simple-handprint)`) to those two providers, but never your coordinates, place IDs or records. The app downloads the tiles itself instead of letting the WebView do it, so the only headers those providers receive are the ones the app chooses (User-Agent and the accepted type): no app package name (`X-Requested-With`), device language, browser hints (Client Hints) or cookies. The map engine (CesiumJS) is bundled in the app, and Cesium's cloud service (Cesium ion) is not used. You are told before the first map loads, and turning the map off in settings stops all map-related network traffic. The privacy policy and the feedback form open in your browser from the About screen; the app itself sends nothing, and the form is prefilled only with the app name, app version, Android version and a receipt number (month, day and four random characters) that is not stored. This app shows up as a save location in the save dialog of the Timeline export, but other apps cannot see anything stored in it: the folder always looks empty, there is no way to read a saved file back, and imported records, original copies and the database are not exposed. A saved file is imported only after you open the app and tap Import, and it is deleted once the import ends or is cancelled. The full source is public so anyone can verify this. No usage analytics today; if ever added, only anonymous aggregates without coordinates, announced here and in the privacy policy first.

## 로드맵

버전은 `major.minor.빌드번호` 형식이고 0.1 에서 시작한다.

- **0.1** — 앱 골격, 「이 앱이 하는 일」 설명 화면, 타임라인 파일 스트리밍 파싱, 날짜별 기록 보기(3D 지형 위의 하루 지도 포함), 파일 내보내는 법 안내, 내보내기 저장 화면에서 이 앱을 저장 위치로 골라 곧바로 가져오기로 잇기, 다국어를 위한 구조(번역은 1.0 뒤)
- **0.2** — 백업 파일 만들기와 되살리기(쌓인 기록 전체를 파일 하나로 저장하고, 새 폰에서 그 파일로 복원. 저장할 곳은 사용자가 고른다), 지도 첫 로딩 표시, 쓰기 편하게 다듬기
- **0.3** — 월별·연도별 요약과 많이 간 곳, 안정화, 처리방침, 비공개 시험, **스토어 등록**
- **스토어 등록 뒤 ~ 1.0** — 구글 드라이브 자동 백업, 사진 등록(방문·이동에 사진을 붙이고 찍은 위치와 바라본 방향을 남기기), 구조 개선과 사용성 향상. **드라이브 백업과 사진 등록까지 완성되면 1.0 을 붙인다.**
- **1.0 이후** — 나의 타임라인 스토리 넓히기, 번역 등.
- **2.0** — 공유(목표). 지금은 서버가 없지만 이때는 서버가 필요하다. 개인정보 처리와 저장소를 먼저 설계하고, 공유하겠다고 고른 것만 동의를 받아 올린다. 공유를 쓰지 않으면 지금처럼 기록이 서버로 가지 않는다.

스토어 등록 뒤부터 1.0 사이의 세부 순서와 판 번호는 등록 뒤에 정한다.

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
