# 릴리스를 내보내는 순서

스토어에 올리는 것은 **업로드 키로 서명한 AAB(안드로이드 앱 번들)** 하나다. 규칙의 근거는 [0.3 계획의 「서명」·「버전」](0.3-plan.md#릴리스-준비) 이다.

## 지키는 것

- 키 저장소와 비밀번호 파일은 **레포 밖**에 둔다. 레포, 이슈, 빌드 기록에는 값도 경로도 적지 않는다.
- 비밀번호는 **명령줄에 쓰지 않는다.** 파일에서 읽는다.
- CI 에는 키를 두지 않는다. 서명은 키가 있는 PC 에서만 한다.
- R8 은 끄지 않는다. 릴리스에서만 깨지면 [`app/proguard-rules.pro`](../../app/proguard-rules.pro) 에 필요한 이름만 더한다.

비밀번호 파일은 **첫 줄이 비밀번호**인 글 파일이다. 파일 맨 앞에 BOM 이 붙으면 비밀번호의 일부로 읽힌다(Windows 의 일부 편집기). 키 비밀번호가 저장소 비밀번호와 같으면(PKCS12 의 기본) 파일 하나로 된다.

## 기본 길: 서명 없이 만들고, 키가 있는 PC 에서 서명한다

키가 있는 PC 에 Android SDK 가 없어도 된다. JDK 17 이상이면 된다.

### 1. 버전과 커밋

1. 밖으로 나가는 빌드마다 `version.properties` 의 `build` 를 1 올려 PR 로 `main` 에 넣는다. 한 번 올린 번호는 스토어에서 다시 쓸 수 없다.
2. 그 커밋을 깨끗한 작업 폴더로 받는다(`git status` 에 아무것도 없어야 한다).

### 2. 서명 없는 번들 만들기 (Android SDK 가 있는 곳)

```sh
./gradlew --no-daemon -PunsignedRelease \
  :core:test :app:testDebugUnitTest \
  :app:checkDependencyDenylist :app:checkLicenseNotices :app:checkPermissions \
  :app:bundleRelease
```

| 나오는 것 | 곳 |
|---|---|
| 번들(서명 없음) | `app/build/outputs/bundle/release/app-release.aab` |
| 줄인 이름의 대조표 | `app/build/outputs/mapping/release/mapping.txt` |

`-PunsignedRelease` 는 이 PC 에 서명 설정이 있어도 키 파일을 보지 않고 서명 없이 만든다.

### 3. 번들 점검 (같은 곳)

64비트 네이티브 코드의 16KB 정렬과 번들 설정을 본다. `bundletool` 은 [공식 배포](https://github.com/google/bundletool/releases)를 레포 밖에 받아 쓴다.

```sh
# 1) Play 가 만드는 APK 의 .so 배치: PAGE_ALIGNMENT_16K 가 나와야 한다
java -jar bundletool.jar dump config --bundle=app-release.aab

# 2) ELF 의 LOAD 구역 정렬: 64비트의 모든 줄이 0x4000 이상이어야 한다
rm -rf so && unzip -q app-release.aab 'base/lib/*' -d so
for f in so/base/lib/arm64-v8a/*.so so/base/lib/x86_64/*.so; do
  echo "$f"; readelf -lW "$f" | awk '$1 == "LOAD" { print "  " $NF }'
done

# 3) 병합 manifest: debuggable 이 없고, 권한과 내보낸 구성 요소가 아래 「manifest」와 같아야 한다
java -jar bundletool.jar dump manifest --bundle=app-release.aab
```

`app-release.aab` 와 `mapping.txt` 를 키가 있는 PC 로 옮긴다. 옮기기 전후의 SHA-256(`sha256sum`)이 같은지 본다.

### 4. 서명하기 (키가 있는 PC, Windows 는 Git Bash)

```sh
sh scripts/sign-bundle.sh <받은 번들.aab> <키 저장소> <비밀번호 파일> <별칭>
```

- 받은 번들 옆에 `<이름>-signed.aab` 를 만들고, 서명 확인까지 한 뒤 SHA-256 셋(업로드 인증서, 서명 전 번들, 서명한 번들)을 보여 준다. 경로와 비밀번호는 내지 않는다.
- 키 비밀번호가 따로면 다섯 번째 인자로 그 파일을 준다.

스크립트가 하는 일을 손으로 하면 이렇다. 경로 자리만 바꿔 쓴다.

```sh
jarsigner -keystore <키 저장소> -storepass:file <비밀번호 파일> -keypass:file <키 비밀번호 파일> \
  -signedjar <서명한 번들.aab> <받은 번들.aab> <별칭>
jarsigner -verify <서명한 번들.aab>                      # 「jar verified.」 가 나와야 한다
keytool -printcert -jarfile <서명한 번들.aab>            # 번들에 든 인증서의 SHA256
keytool -list -v -keystore <키 저장소> -storepass:file <비밀번호 파일> -alias <별칭>   # 키의 SHA256(위와 같아야 한다)
sha256sum <서명한 번들.aab>
```

`jarsigner` 의 「self-signed」 경고는 업로드 키에서 정상이다.

### 5. 인증서 확인과 기록

- **업로드 인증서의 SHA-256** 이 적어 둔 값과 같은지 본다. 처음 올린 뒤에는 Play Console 의 앱 서명 화면에 있는 「업로드 키 인증서」와 같아야 한다.
- 올린 번들마다 릴리스 기록에 적는다: 태그 `v0.<부>.<빌드>`, 커밋, 서명한 번들의 SHA-256, 콘솔에 올린 날.
- 태그는 그 커밋에 단다.

### 6. mapping.txt 보관

`mapping.txt` 가 없으면 오류 기록의 줄인 이름을 읽을 수 없다. 같은 소스로 다시 만들어도 같다고 믿지 않는다.

- 릴리스마다 **레포 밖**에 `<태그>-<커밋 앞 8자>-mapping.txt` 로 두고, 서명한 번들과 함께 보관한다.
- 번들 안에도 대조표가 실려(`BUNDLE-METADATA/…/proguard.map`) Play Console 이 오류 기록을 풀어 보여 주지만, 보관본을 따로 둔다.
- 손으로 풀 때: `retrace <mapping.txt> <오류 기록.txt>` (`retrace` 는 SDK 의 `cmdline-tools` 에 있다).

## 다른 길: Gradle 이 서명한다 (선택)

키와 Android SDK 가 같은 PC 에 있을 때만 쓴다. **사용자 홈**의 `gradle.properties`(레포의 것이 아니다)에 경로를 적는다. Windows 에서도 `/` 를 쓴다.

```properties
handprint.uploadStoreFile=<키 저장소 경로>
handprint.uploadPasswordFile=<비밀번호 파일 경로>
handprint.uploadKeyAlias=<별칭, 없으면 upload>
# 키 비밀번호가 저장소 비밀번호와 다를 때만
# handprint.uploadKeyPasswordFile=<파일 경로>
```

- 저장소 파일과 비밀번호 파일이 **모두 있으면** `bundleRelease` 가 서명한다. 하나라도 없으면 서명 없이 만든다. `-PunsignedRelease` 를 주면 두 파일을 보지 않는다.
- 비밀번호나 별칭이 틀리면 `checkUploadKey` 작업이 경로 없는 글로 멈춘다.
- `--info`·`--debug` 를 붙인 빌드 기록은 남에게 보이지 않는다(경로가 섞일 수 있다).
- 서명 뒤의 확인과 기록은 위 5·6 과 같다.

## 올리기 전에 릴리스 빌드로 확인할 것

릴리스는 R8 을 거치므로 디버그에서 된 것으로 대신하지 않는다. 합성 자료만 쓴다(`./gradlew :core:generateSynthetic`). 에뮬레이터에 까는 법:

```sh
# 임시 키로 서명한 번들에서 그 기기용 APK 를 뽑아 깐다(Play 가 나눠 주는 것과 같은 모양)
java -jar bundletool.jar build-apks --bundle=<서명한 번들.aab> --output=app.apks --connected-device \
  --adb="$ANDROID_HOME/platform-tools/adb" --ks=<임시 키> --ks-key-alias=<별칭> --ks-pass=file:<임시 비밀번호 파일>
java -jar bundletool.jar install-apks --apks=app.apks --adb="$ANDROID_HOME/platform-tools/adb"
```

| 볼 것 | 확인 |
|---|---|
| 지도 | 하루 화면 열기, 방문을 눌러 날아가기, 지도 끄기 |
| 가져오기(0.2 부터 백업·되살리기) | 합성 자료로 가져오기 → 백업 → 되살리기, 건수 비교 |
| DB | 첫 실행, 앞 판의 DB 위에서 실행 |
| 「이 앱에 저장」 | 다른 앱의 저장 화면에서 이 앱을 골라 저장하고 가져오기 |
| 저장된 값 | 가져오기 기록의 상태, 지도 설정이 다시 켠 뒤에도 그대로 |
| 로그 | 위 흐름 전체의 `adb logcat` 에 좌표·장소 ID 없음 |

**서명이 다르면 덮어 깔 수 없다.** 손으로 깐 시험용 앱(디버그 서명)과 스토어 앱은 서로 덮어 깔리지 않는다. 옮기는 순서는 [0.3 계획](0.3-plan.md#서명이-바뀌어도-기록이-이어지는가) 을 따르고, **백업 파일을 열어 확인하기 전에는 옛 앱을 지우지 않는다.**

## manifest

릴리스의 병합 manifest 에서 기대하는 것이다. 다르면 올리지 않고 까닭을 먼저 본다.

| 항목 | 기대 |
|---|---|
| `debuggable`, `testOnly` | 없음 |
| 권한 | `INTERNET`, 앱 내부 서명 권한 하나(`:app:checkPermissions` 가 릴리스도 본다) |
| 백업 | `allowBackup="false"`, 데이터 추출 규칙이 클라우드 백업·기기 이전 모두 제외 |
| 평문 통신 | `usesCleartextTraffic="false"`, 네트워크 설정에 `debug-overrides` 없음 |
| 내보낸 구성 요소 | `MainActivity`(실행·열기·공유), 저장 위치 제공자(`MANAGE_DOCUMENTS` 로 보호), AndroidX profileinstaller 의 수신자(`DUMP` 로 보호, 일반 앱은 못 부름) |
