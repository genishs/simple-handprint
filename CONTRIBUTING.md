# 기여 안내

이 앱은 위치기록이라는 민감한 데이터를 다룬다. 그래서 작업 방식도 단순하고 엄격하게 정했다.

## 브랜치 전략: GitHub Flow

- 장기 브랜치는 `main` 하나뿐이다. `develop` 은 없다.
- 작업은 `main` 에서 딴 짧은 브랜치에서 하고, 끝나면 PR 로 `main` 에 합친다.
- 브랜치 이름은 `<type>/<짧은-이름>` 이다. type 은 다섯 가지다.

  | type | 쓰는 때 |
  |---|---|
  | `feat/` | 기능 추가 |
  | `fix/` | 버그 수정 |
  | `docs/` | 문서 |
  | `chore/` | 빌드·설정·도구 |
  | `test/` | 시험 추가·수정 |

  예: `feat/timeline-parser`, `fix/backup-retry`, `docs/contributing`
- `main` 은 **항상 빌드와 시험이 통과하는 상태**여야 한다.
- `main` 에는 직접 push 하지 않는다. force push 와 삭제도 막혀 있다(관리자도 마찬가지). 모든 변경은 PR 로만 들어간다.
- 릴리스 브랜치는 스토어 등록(0.3) 전까지 만들지 않는다. 출시 뒤 긴급 수정이 필요하면 그때 `release/0.3` 를 만든다.

## 머지 방식: squash 만

- 머지는 **squash** 만 허용한다(merge commit 과 rebase 머지는 꺼 두었다).
- PR 하나가 `main` 의 커밋 하나가 된다. 그래서 PR 하나는 한 가지 일만 한다.
- squash 커밋의 제목은 PR 제목, 본문은 PR 본문이 기본값이다. PR 제목을 아래 커밋 제목 관례대로 쓴다.
- 머지 조건:
  1. CI(빌드 + 단위 시험) 통과
  2. 작성자가 아닌 다른 사람의 검증

  CI 는 GitHub Actions(ubuntu 러너)에서 돌고(`.github/workflows/ci.yml`), 그 `build` 작업이 `main` 의 **필수 상태 검사(status check)** 로 등록돼 있다. 작업 이름을 바꾸면 보호 규칙도 같이 고친다.
- 필수 승인 수는 0 으로 두었다. 검증은 사람이 PR 에 남기는 확인(코멘트 등)으로 하고, 이 조건을 지키는 것은 작업자의 몫이다.
- 머지 뒤 브랜치 자동 삭제는 켜지 않았다. 브랜치 삭제는 따로 확인하고 한다.

## 커밋 메시지·PR 제목 관례

```
[simple-handprint] <type>: <무엇을 했는지 한 줄>
```

- type 은 `feat` `fix` `docs` `chore` `test` 중 하나다(브랜치 type 과 같다).
- 제목은 한 줄로 쓰고, 필요하면 빈 줄 뒤에 이유를 덧붙인다.
- 예: `[simple-handprint] feat: 타임라인 파일 스트리밍 파싱`

## PR 본문에 적을 것

1. **무엇** — 무엇을 바꿨는지
2. **왜** — 왜 필요한지(관련 기획 문서나 이슈가 있으면 링크)
3. **시험 방법** — 어떻게 확인했는지. 예: 단위 시험 실행 결과, 「리눅스 시험 VM 의 안드로이드 에뮬레이터」에서 직접 실행한 절차
4. **개인 데이터 확인** — `private-data/` 나 실제 타임라인 파일이 들어가지 않았고, 시험 데이터는 합성 데이터임을 확인했다는 한 줄

본문 끝에는 도구로 작성한 경우 그 표시를 둔다.

## 빌드와 시험

- JDK 17 과 Gradle wrapper(9.3.0)를 쓴다. `:core` 는 안드로이드 SDK 없이 된다: `./gradlew :core:test`
- `:app` 은 안드로이드 SDK(platform 36)가 필요하다(`ANDROID_HOME` 또는 `local.properties` 의 `sdk.dir`, 후자는 커밋 금지). CI 와 같은 검사: `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:checkDependencyDenylist :app:checkLicenseNotices :app:checkPermissions`. CI 는 이어서 서명 없는 릴리스도 만든다(R8 을 거치는 빌드가 깨지지 않는지): `./gradlew -PunsignedRelease :app:bundleRelease :app:assembleRelease`. 서명하고 내보내는 순서는 [release.md](docs/tech/release.md) 에 있다. `:app:testDebugUnitTest` 는 Room DB 시험을 Robolectric 으로 JVM 에서 돌린다(시험용 안드로이드 jar 를 `~/.m2` 로 내려받는다).
- `:app:checkPermissions` 는 병합 manifest 에 허용 목록(`INTERNET`, 앱 내부 서명 권한) 밖의 권한이나 `required=true` 인 `uses-feature` 가 없는지 본다. (지도 엔진을 바꾸며 `ACCESS_NETWORK_STATE` 를 목록에서 뺐고, 코드의 목록 `app/build.gradle.kts` 의 `allowedPermissions` 에서도 지도를 넣은 T9 에서 뺐다. 목록과 같은지는 `aapt2 dump permissions` 로도 본다.) `:app:checkDependencyDenylist` 는 통계·오류 수집·광고 라이브러리와 GPL 계열 의존성을 막는다. 근거는 [decisions.md](docs/tech/decisions.md) 10·11절이다. `:app:checkLicenseNotices` 는 릴리스 의존성에 있는데 앱 안 「오픈소스 고지」 목록(`app/src/main/res/raw/oss_libraries.txt`)에 없는 것, 목록에만 남은 것, 앱에 전문이 없는 라이선스가 있으면 실패한다.
- 지도 엔진 CesiumJS 는 Gradle 의존성이 아니라 `app/src/main/assets/map/cesium/` 에 받은 그대로 들어 있다(판 고정). 판·출처·SHA-256 은 그 폴더의 `BUNDLE.md` 에 있고, 공식 배포본과 바이트까지 같은지는 `sh scripts/verify-cesium-bundle.sh` 로 대조한다. 이 폴더의 파일을 고치거나 판을 올리는 PR 은 그 결과를 PR 본문의 「시험 방법」에 적는다(근거는 [decisions.md](docs/tech/decisions.md) 9절 「번들」).
- **화면 문구는 코드에 직접 쓰지 않는다.** `res/values/strings.xml` 에 두고 `stringResource`·`getString` 으로 쓴다(`Text("…")` 처럼 문구를 박으면 `HardcodedUiStringsTest` 가 실패한다). 날짜·시각·숫자는 `DisplayFormat`·`count()` 로 만들어 기기 언어를 따르게 하고, 건수 문구는 `plurals` 로 둔다(번역은 1.0 뒤에 더한다, [decisions.md](docs/tech/decisions.md) 13절).
- CI 는 느린 `:core:largeFileTest`(합성 150MB, 힙 64MB 메모리 시험)를 돌리지 않는다. **파서(`:core` 의 `parse` 패키지)나 백업 형식(`backup` 패키지)을 바꾸는 PR 은 `./gradlew :core:largeFileTest` 를 손으로 돌려 그 결과(통과 여부)를 PR 본문의 「시험 방법」에 적는다.**

## 버전

- versionName 은 `major.minor.빌드번호` 형식이다. 0.1 에서 시작하고, 0.3 을 그대로 스토어에 등록한다. 단계별 내용은 [README 의 로드맵](README.md#로드맵) 을 본다.
- versionCode 는 계속 늘어나기만 한다.
- 시험용 APK 를 낼 때는 `main` 의 그 커밋에 `v0.1.3` 같은 태그를 붙인다.

## 절대 레포에 넣지 않는 것

- 서명 키, keystore, `local.properties`, 비밀번호·토큰 같은 비밀 값
- 개인 위치기록. `private-data/` 는 커밋 금지이고, 타임라인 파일(`Timeline*.json`, `Records.json` 등)과 앱이 만든 백업 파일(`*.handprint`)도 마찬가지다.

## 개인 데이터 규칙

- 클론한 뒤 한 번 훅을 설치한다: `sh scripts/install-hooks.sh` (Windows 는 Git Bash). 위치기록으로 보이는 파일이 스테이징되면 커밋이 거부된다.
- 훅을 우회(`--no-verify`)하지 않는다. 훅이 막으면 이유를 읽고 스테이징을 푼다.
- 시험 픽스처는 **합성 데이터만** 쓴다. 실제 장소처럼 보이는 좌표도 쓰지 않는다. 예시 좌표는 서울시청 근처 같은 눈에 띄는 공공 장소로 정한다.

---

**English summary:** We use GitHub Flow: `main` is the only long-lived branch, and work happens on short branches named `feat/`, `fix/`, `docs/`, `chore/` or `test/`. `main` must always build and pass tests; direct pushes, force pushes and deletion are blocked, so everything goes through a PR. Merges are squash-only (one PR = one commit on `main`), with commit/PR titles in the form `[simple-handprint] <type>: ...`. A PR needs passing CI (build and unit tests, added with the first code PR, where it also becomes a required status check) and verification by someone other than the author. PR descriptions state what, why, how it was tested, and confirm no personal data is included. Versions are `major.minor.build` starting at 0.1 (0.3 = store release), with tags like `v0.1.3` on test APKs. Never commit signing keys, keystores, `local.properties`, or any location-history file; install the pre-commit hook with `sh scripts/install-hooks.sh`, never bypass it with `--no-verify`, and use synthetic data only in test fixtures.
