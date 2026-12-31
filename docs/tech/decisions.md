# 기술 결정 기록

0.1 착수 전에 정한 기술 선택과 근거다. 구현 순서·인수 기준·시험은 [0.1-plan.md](0.1-plan.md) 에 있다.

표기: **[확정]** 이 문서로 정함 / **[결정 대기]** 레포 소유자의 결정이 필요함 / **[착수 때 확인]** 구현 첫 작업에서 실측해 고침 / **[후속]** 0.1 안에서 따로 PR 로 다룸.

버전 표기는 `major.minor.빌드번호` 를 쓴다. 0.1 부터 시작하고 0.3 이 스토어 등록이다. 단계별 내용은 [README 의 로드맵](../../README.md#로드맵) 이 정본이다.

---

## 1. 지켜야 할 약속 (설계 제약)

기술 선택은 전부 아래 약속을 깨지 않는 쪽으로 했다. README 의 「데이터 처리 방식」과 같은 내용이다.

1. 위치 권한을 쓰지 않는다. 앱이 스스로 위치를 기록하지 않는다.
2. 서버가 없다. 통계·오류 수집 도구를 넣지 않는다.
3. 좌표를 밖으로 보내는 호출은 없다. 예외는 지도 타일 요청 하나다(9절). 타일 요청에는 좌표·장소 ID 가 실리지 않지만, 타일 번호로 **사용자가 지도로 본 지역**이 두 타일 제공자(배경은 OpenStreetMap 과 그 CDN, 지형은 AWS)에게 드러난다.
4. 드라이브는 `drive.file`(앱이 만든 파일만) 범위만 쓴다. 이메일·프로필 범위는 요청하지 않는다. 드라이브 연동은 스토어 등록 뒤다.
5. 저장은 평문이다(사용자가 PC 에서도 열 수 있어야 한다).
6. 공유 기능은 없다. 다만 나중에 붙일 수 있게 데이터 구조에 자리만 둔다(5절).
7. 타임라인 원본은 읽지도 쓰지도 않고 사본만 쓴다. 새로운 데이터를 다루는 기능(사진·공유 등)은 설명과 동의 뒤에만 켠다.

**0.1 에서 앱이 쓰려고 넣는 권한은 `INTERNET` 하나다.** 하루 화면의 지도 타일을 받는 데만 쓴다(9절). 병합된 manifest 에는 이것 말고 라이브러리(AndroidX core)가 넣는 앱 내부 전용 서명 권한 하나가 더 남는다. 무엇이 남고 무엇을 지우는지는 11절 「권한」이 정본이다. 「통신은 지도 타일 요청뿐이고, 좌표·장소 ID 는 어디에도 나가지 않는다」를 인수 기준으로 두고 에뮬레이터에서 트래픽을 받아 확인한다(0.1-plan.md 인수 기준 6·6-1). 드라이브 통신은 스토어 등록 뒤에 들어온다.

---

## 2. 언어·UI·SDK·빌드 도구

| 항목 | 선택 | 근거 |
|---|---|---|
| 언어 | Kotlin | 안드로이드 표준. 파서·합치기를 순수 JVM 모듈로 떼어 SDK 없이 시험할 수 있다. |
| UI | Jetpack Compose + Material 3, 단일 Activity, Navigation Compose | 같은 개발자의 다른 앱들과 같은 구성이라 빌드 설정과 경험을 그대로 쓴다. |
| minSdk | **26** (Android 8.0) **[확정]** | `java.time` 을 바로 쓸 수 있고(시간대 처리에 필요), SAF·공유 시트가 다 된다. 다른 앱들과 같다. 26 미만 점유율은 무시할 만하다. 지도(9절)에 쓰는 `androidx.webkit` 1.18.0 의 minSdk 는 24 라 걸리지 않는다(AAR manifest 로 확인). |
| compileSdk / targetSdk | **36** **[확정]** | 스토어 등록(0.3) 때 Play 가 요구하는 대상 API 를 맞춘다. 시험 VM 의 SDK 와 에뮬레이터 이미지가 API 36 이다(0.1-plan.md 「시험 환경」). 34 로 내리지는 않는다(0.3 에서 다시 올려야 한다). |
| applicationId | `com.sgshs.simple.handprint` **[확정]** | 같은 개발자의 다른 앱과 같은 규칙. 스토어 등록 뒤에는 바꿀 수 없다. `namespace` 도 같다. |
| 표시 이름 | **심플 손자취** **[확정]** | 소유자 결정. 화면에 보이는 이름(`app_name`·`home_title`)만 바꾼다. 레포·패키지·`applicationId`·authority·타일 요청의 User-Agent 는 `simple-handprint`·`com.sgshs.simple.handprint` 그대로다. |
| JDK | 17 | 개발 PC·시험 VM 둘 다 17 이 있다. `jvmToolchain(17)`. |
| Gradle | 9.3.0 (wrapper) | 가장 최근에 만든 다른 앱들과 같은 버전이고, 개발 PC 에 이미 내려받아 둔 배포본이 있다. |
| AGP | 9.0.x (T1 에서 9.0.1 로 확정) | 위와 같다. AGP 9 는 Kotlin 지원이 내장돼 `kotlin-android` 플러그인이 필요 없다. |
| Kotlin | 2.2.x (T1 에서 2.2.21, Compose 컴파일러 플러그인 같은 버전) | 위와 같다. AGP 9 의 내장 Kotlin 은 2.2.10 이상을 요구한다. |
| 주석 처리 | KSP (Room 용) **[T1 에서 확인 끝]** | AGP 9.0.1 의 내장 Kotlin + Kotlin 2.2.21 + KSP 2.3.4 + Room 2.8.4 조합이 빈 Room 엔터티로 빌드되는 것을 확인했다(`AppDatabase_Impl` 생성). 대체 구성(AGP 8.13)은 필요 없다. |

### 모듈 구성

```
:core   순수 Kotlin/JVM — 좌표·시각 해석, 스트리밍 파서, 합치기 키, UUID v7, 합성 데이터 생성기
:app    안드로이드 — Room DB, 가져오기 파이프라인, 화면
```

`:core` 는 안드로이드 SDK 없이 빌드·시험된다. 파서와 메모리 시험을 어디서든(개발 PC 에서도) 돌릴 수 있게 하려고 나눴다. 모듈을 더 쪼개지 않는다. 0.1 규모에선 둘이면 충분하다.

---

## 3. JSON 스트리밍 파서

### 왜 스트리밍인가
오래 쓴 계정의 내보내기 파일은 100MB 를 넘을 수 있다. 통째로 객체 트리로 읽으면 메모리가 파일 크기의 약 5배 든다. 중급 폰의 앱당 Java 힙 한도(대개 256~512MB)를 넘거나 그 근처다. 그래서 **한 구간(segment)씩 읽고 바로 DB 에 넘기는** 스트리밍 방식만 쓴다. 메모리 사용은 파일 크기와 무관하게 한 묶음(batch) 크기로 고정된다.

### 후보 비교

| 후보 | 장점 | 단점 | 판정 |
|---|---|---|---|
| kotlinx.serialization `decodeToSequence` | 선언형, Kotlin 친화 | **최상위 배열만** 스트리밍한다. 우리 배열은 객체 안(`semanticSegments`)에 있어 그대로는 못 쓴다. 공개된 저수준 pull 리더가 없다. | 탈락 |
| `android.util.JsonReader` | 의존성 0 | 안드로이드 전용이라 `:core` 를 JVM 에서 시험할 수 없다. | 탈락 |
| Gson `JsonReader` | 오래 쓰인 pull 파서, 순수 Java | 키를 매번 `String` 으로 만든다. 오류 메시지를 감싸야 한다(아래). | 차선 |
| **Moshi `JsonReader`** (okio 기반) | pull 파서. `selectName(Options)` 로 키를 문자열 생성 없이 고른다. `skipValue()` 가 빠르다. 나중에 우리 파일을 쓸 때 `JsonWriter` 도 같은 라이브러리로 된다. | okio 가 함께 들어온다(Apache-2.0, 작다). | **채택 [확정]** |

JSON 라이브러리는 **Moshi 하나만** 쓴다. 스토어 등록 뒤 드라이브에 올릴 정리본·manifest 도 Moshi `JsonWriter` 로 쓴다.

### 파서 규칙
- **너그럽게 읽는다.** 모르는 키는 `skipValue()` 로 건너뛴다. 모르는 구간 종류는 세기만 하고 건너뛴다. 필수 필드가 빠진 구간 하나는 건너뛰고 센다. 파일 전체를 실패시키지 않는다. 무엇이 필수인지는 6절 「필수 필드」에 있다.
- **JSON 문법이 깨졌으면 전체를 실패시킨다.** 이때 기록 테이블은 손대지 않는다(가져오기는 한 트랜잭션, 6절).
- `rawSignals`·`userLocationProfile` 은 **읽지 않고 건너뛴다.** `rawSignals` 에는 주변 Wi-Fi 기기 식별자 같은 값이 들어 있다. 앱이 이런 값을 만지지 않게 하려고 아예 해석하지 않는다.
- `timelineMemory`(여행 요약)는 0.1 에서 세기만 한다.
- **오류 메시지에 값을 싣지 않는다.** 라이브러리 예외를 그대로 보여 주거나 로그에 남기지 않는다. 우리 오류 타입으로 감싸 JSON 경로(`$.semanticSegments[123].visit`)와 바이트 위치만 남긴다. 라이브러리 메시지에 문제가 된 값이 섞일 수 있어서다.
- 진행률은 입력 스트림이 읽은 바이트 수 ÷ 파일 크기로 낸다. 크기를 모르면 진행률 대신 처리한 구간 수를 보여 준다.
- **알려진 한계(메모리):** 문자열 길이 상한(원문 4096바이트)과 구간당 점 상한은 **우리가 읽는 필드**에만 닿는다. 모르는 필드를 건너뛰는 Moshi `skipValue()` 는 값 하나(거대한 문자열)·키 이름·숫자 토큰을 통째로 버퍼에 올리므로, 힙이 좁을 때 그런 값이 100MB 급이면 OutOfMemoryError 가 난다(`:core:largeFileTest` 의 힙 64MB 기준). 확인한 파일 구조(4절)에는 그런 값이 없어 받아들인다. 가져오기에서 메모리 부족은 「실패(그 밖의 오류)」로 끝나고 기록 테이블은 되돌아간다(8절).
  - **공백도 같다**(T8 검증 nit #13-7). 값 사이의 공백·줄바꿈이 수백 MB 이어지는 JSON 도 Moshi 가 다음 토큰을 찾을 때까지 그 공백을 통째로 버퍼에 쥔다(예: 600MB 공백). **2GiB 상한은 저장공간을 지키는 것이지 메모리를 지키는 것이 아니다** — 상한 안에서도 힙이 모자라 가져오기가 실패할 수 있다. 공백 상한(연속 공백 길이를 세는 래퍼)은 넣지 않는다: 문자열 값 속의 공백과 구분하지 못하는 글자 단위 검사라 정상 파일을 잘못 막을 위험이 있고, 확인한 파일 구조에서는 값 사이 공백이 줄바꿈·들여쓰기 수십 바이트를 넘지 않는다. **받아들이는 근거(악의적인 외부 앱을 전제로도 성립하는 것만):** ① 외부 앱이 보낸 파일은 사용자가 이름·크기를 보고 「가져오기」를 눌러야 시작한다(확인 단계, 8절) ② 최악은 가져오기가 「실패(그 밖의 오류)」로 끝나고 기록은 하나도 바뀌지 않는 것이다(트랜잭션 되돌림, 사본 임시 파일 삭제) ③ 앱은 죽지 않는다(`ImportEntry` 가 실패로 받는다) ④ 기존 기록·설정은 건드리지 못한다.

### 형식 판별
첫 값과 최상위 키로 판별한다. 0.1 이 가져오는 형식은 하나다.

| 형식 | 표지 | 0.1 처리 |
|---|---|---|
| 기기 내보내기(현행) | 최상위 객체에 `semanticSegments` | 가져옴 |
| 옛 Takeout `Records.json` | 최상위 객체에 `locations` | 「지원 예정 형식」 안내 |
| 옛 Takeout 월별 Semantic | 최상위 객체에 `timelineObjects` | 「지원 예정 형식」 안내 |
| 아이폰 내보내기 | 최상위가 배열 | 「지원 예정 형식」 안내 |
| 그 밖 | — | 「타임라인 파일이 아님」 안내 |

---

## 4. 확인한 파일 구조 (값 없이)

실제 내보내기 파일 하나로 구조만 확인했다. 키 이름·타입·중첩과 「있다/없다」만 적고 값과 건수는 적지 않는다. 오래 쓴 계정이면 구간과 경로 점이 아주 많을 수 있다.

- 최상위 키 순서: `semanticSegments` → `rawSignals` → `userLocationProfile`. 줄바꿈은 LF, BOM 없음.
- `semanticSegments`: 구간 배열. 구간마다 `startTime`, `endTime`(문자열) 과 다음 중 하나를 갖는다.

| 종류 | 구조 |
|---|---|
| `visit` | `hierarchyLevel`(int), `probability`(float), `topCandidate { placeId(str), semanticType(대문자 열거), probability, placeLocation { latLng(str) } }` |
| `activity` | `start { latLng }`, `end { latLng }`, `distanceMeters`(float), `topCandidate { type(대문자 열거), probability }`, 일부만 `probability`, 드물게 `parking { location { latLng }, startTime }` |
| `timelinePath` | 점 배열 `[{ point(str), time(str) }]`, 구간당 점 1개~백여 개. **구간 길이는 2시간 이하로 잘려 있다** |
| `timelineMemory`(드묾) | `trip { destinations[{ identifier { placeId } }], distanceFromOriginKms }` |

- `visit`·`activity`·`timelineMemory` 에는 `startTimeTimezoneUtcOffsetMinutes`·`endTimeTimezoneUtcOffsetMinutes`(int) 가 있다. **`timelinePath` 에는 없다.**
- 시각 문자열은 모두 `yyyy-MM-ddTHH:mm:ss.SSS±hh:mm` 꼴(29자, 밀리초 3자리, 오프셋 포함)이다.
- 🔴 **경로 점의 시각은 분 단위다**(초·밀리초가 모두 0). 그래서 한 구간 안에서 **같은 시각의 경로 점이 흔하고, 같은 시각에 좌표가 다른 점도 흔하다.** 같은 시각·같은 좌표의 점이 되풀이되기도 하고, 드물게 이웃한 두 경로 구간에 같은 시각의 점이 걸치기도 한다. → 경로 점 합치기 키는 시각만으로 정하면 안 된다(6절).
- 🔴 **시각 문자열의 오프셋은 파일 전체에서 한 가지뿐이다**(내보낸 기기의 시간대로 보인다). 그 시점 현지 시간대는 `*TimezoneUtcOffsetMinutes` 필드에만 있다. 다른 시간대에 있던 구간에서는 둘이 다르다. → 순간(instant)은 문자열로 정확히 구하고, **「어느 날짜의 기록인가」는 오프셋 필드로 정한다**(7절).
- 좌표는 `"<위도>°, <경도>°"` 문자열이다. 소수점 아래 자릿수가 1~7 로 들쭉날쭉하다(끝의 0 을 뺀 것으로 보인다). 키 이름은 `semanticSegments` 안에선 `latLng`·`point`, `rawSignals` 안에선 `LatLng`(대문자), `userLocationProfile` 안에선 `placeLocation` 이 객체가 아니라 문자열이다.
- 구간은 시작 순간 순으로 정렬돼 있다(역전 0). 경로 점도 구간 안에서 정렬돼 있고 모두 구간 시간 안에 있다. 정렬은 관찰일 뿐이라 **파서는 정렬을 가정하지 않는다**(경로 점의 오프셋·날짜는 파일 안 순서에 기대지 않고 합친 뒤 시각으로 다시 계산한다, 7절).
- 🔴 **같은 파일 안에서 시작·끝이 똑같은 `visit` 쌍이 적지 않게 나온다.** 확인한 쌍은 모두 `hierarchyLevel` 0 과 1 이었다(큰 장소 안의 작은 장소로 보인다). 대개 `placeId` 가 다르다. → 합치기 키에 `hierarchyLevel` 을 넣어야 한다(6절). 이걸 빼면 첫 가져오기에서 기록이 조용히 사라진다.
- 확인한 파일에서는 `visit` 의 (시작, 끝, `hierarchyLevel`), `activity` 의 (시작, 끝)이 파일 안에서 두 번 나오는 일이 없었고, `hierarchyLevel` 이 빠진 `visit` 도 없었다. 그래도 다른 계정·다른 시기의 파일에서는 나올 수 있으므로 규칙을 정해 둔다(6절).
- 방문·이동 구간끼리 시간이 겹치는 경우가 있다(위 쌍 포함). 겹침을 오류로 보지 않는다.
- 장소 이름·주소는 없다. `placeId` 와 좌표뿐이다.
- 하루를 넘기는 방문·이동이 있다(자정 걸침은 흔하다).

**T2·T3 때 값 없이 다시 확인한 것** (키 이름·타입·형식 일치 여부만. 위 내용을 고치거나 보탠다):
- 파일은 UTF-8 이고 들여쓰기 2칸으로 보기 좋게 찍혀 있다(`"키": 값`). ASCII 가 아닌 글자는 좌표의 `°`(U+00B0) 뿐이고 `\u` 이스케이프가 아니라 **글자 그대로**다. 그래서 파서는 UTF-8 로 해석하고, 바이트 위치와 글자 위치가 다르다는 점을 오류 위치 계산에서 조심한다.
- 좌표 문자열은 모두 `"<위도>°, <경도>°"` 꼴이었다(해석 못 한 것 없음). 소수는 끝의 0 을 뗀 꼴이고 정수꼴은 없었으며 음수도 있다.
- **`timelineMemory` 는 대부분 오프셋 필드를 갖지만 갖지 않는 것도 있다**(위 표의 「`visit`·`activity`·`timelineMemory` 에는 … 있다」는 이 뜻이다). 7절의 대체 규칙(필드가 없으면 시각 문자열의 오프셋)이 그 경우를 덮는다.
- **한 `activity` 의 시작·끝 오프셋 필드가 서로 다른 것이 있다**(시간대를 넘는 이동). 시작·끝 현지 날짜는 각각 자기 필드로 계산한다(7절).
- `visit` 의 시각 문자열은 모두 초 단위로 떨어져 있다(밀리초 `000`). `activity` 는 그렇지 않을 수 있고, 파서는 어느 쪽도 가정하지 않는다.
- `timelineMemory.trip` 안의 키 순서는 `distanceFromOriginKms` 다음 `destinations` 다. 파서는 키 순서를 가정하지 않는다.
- `rawSignals` 항목은 키 하나짜리 객체이고 세 종류다. `position { LatLng(str), accuracyMeters(int), altitudeMeters(float), source(str), timestamp(str), speedMetersPerSecond(float) }`, `activityRecord { probableActivities[{ type(str), confidence(float) }], timestamp(str) }`, `wifiScan { deliveryTime(str), devicesRecords[{ mac(**정수**), rawRssi(int) }] }`(기기 목록이 빈 것도 많다). 파서는 모두 읽지 않고 건너뛴다.
- `userLocationProfile`: `frequentPlaces[{ placeId, placeLocation(str), label }]`, `frequentTrips[{ waypointIds[str], modeDistribution[{ mode, rate }], startTimeMinutes, endTimeMinutes, durationMinutes, confidence, commuteDirection }]`, `persona { travelModeAffinities[{ mode, affinity }] }`. 건너뛴다.
- 열거형 값(이름만 적는다): `semanticType` 은 `HOME`·`WORK`·`INFERRED_HOME`·`INFERRED_WORK`·`SEARCHED_ADDRESS`·`UNKNOWN`, 활동 `type` 은 `WALKING`·`IN_PASSENGER_VEHICLE`·`IN_SUBWAY`·`IN_BUS`·`IN_TRAIN`·`CYCLING`·`MOTORCYCLING`·`FLYING`·`IN_FERRY`·`UNKNOWN_ACTIVITY_TYPE`. 받은 문자열 그대로 저장한다(5절 「열거값」). 모르는 값이 와도 구간을 건너뛰지 않는다.

---

## 5. 로컬 DB — Room

### 선택
Room(AndroidX, Apache-2.0) + KSP. SQLite 위의 표준 계층이고, 스키마 JSON 을 내보내 마이그레이션을 시험할 수 있다(`exportSchema = true`, `app/schemas/` 커밋).

DB 에는 좌표가 들어간다. 그래서 **앱 데이터는 앱 전용 저장소에만 둔다**(외부 저장소에 DB 를 두지 않는다).

### 좌표·시각 표현
- 좌표는 `Int` 두 개, 도 × 10⁷(`latE7`, `lngE7`) 로 저장한다. 확인한 최대 자릿수가 7 이라 손실이 없다. `Double` 반올림 차이 때문에 같은 점이 다르게 저장되는 일을 막는다(경로 점은 좌표가 합치기 키라 특히 중요하다, 6절). 문자열을 직접 자릿수로 해석해 정수로 바꾼다(부동소수 경유 금지). 8자리 이상이 오면 반올림한다.
- 순간은 UTC 밀리초(`Long`). 현지 오프셋은 분 단위 `Int`. 현지 날짜는 `yyyyMMdd` 정수로 **가져올 때 계산해 저장**한다(경로 점은 합친 뒤에 정한다, 7절).

### 스키마 초안 (DB 버전 1)

```
meta              key TEXT PK, value TEXT
                  — ownerId(설치 때 만든 UUID v7), dbCreatedAt 등

import_record     id TEXT PK (UUID v7)
                  startedAt, finishedAt, status(DONE/FAILED/CANCELLED)
                  sourceName, sizeBytes, sha256, formatKind
                  rangeStartUtcMs, rangeEndUtcMs
                  visitsNew, visitsUpdated, visitsUnchanged, visitsInFileDup, visitsKeyConflict
                  activitiesNew, activitiesUpdated, activitiesUnchanged, activitiesInFileDup, activitiesKeyConflict
                  pathPointsNew, pathPointsUpdated, pathPointsUnchanged, pathPointsInFileDup
                  visitsNoLevel, skippedSegments, unknownKinds, memoriesSeen
                  originalCopyName NULL

place             id TEXT PK (UUID v7)
                  googlePlaceId TEXT UNIQUE
                  latE7, lngE7                  — 마지막으로 본 대표 좌표
                  userLabel NULL                — 나중에 「이름 붙이기」
                  isSensitive INTEGER 0         — 집·회사 추정 표시(0.1 은 항상 0)
                  sigunguCode NULL, dongCode NULL, boundaryVersion NULL
                  createdAt, updatedAt, deletedAt NULL

visit             id TEXT PK (UUID v7)
                  startUtcMs, endUtcMs, hierarchyLevel   — UNIQUE(이 셋) = 합치기 키
                                                           hierarchyLevel NOT NULL, 파일에 없으면 -1
                  startOffsetMin, endOffsetMin
                  startLocalDate, endLocalDate           — INDEX
                  placeRef → place.id, latE7, lngE7      — 이 방문 때의 좌표
                  semanticType TEXT, probability REAL, candidateProbability REAL
                  visibility TEXT 'private', locationPrecision TEXT 'exact'
                  sigunguCode NULL, dongCode NULL, boundaryVersion NULL
                  firstImportId, lastImportId
                  createdAt, updatedAt, deletedAt NULL

activity          id TEXT PK (UUID v7)
                  startUtcMs, endUtcMs                   — UNIQUE(이 둘) = 합치기 키
                  startOffsetMin, endOffsetMin, startLocalDate, endLocalDate — INDEX
                  startLatE7, startLngE7, endLatE7, endLngE7
                  distanceMeters REAL, mode TEXT, modeProbability REAL, probability REAL NULL
                  parkingLatE7 NULL, parkingLngE7 NULL, parkingUtcMs NULL
                  visibility TEXT 'private', locationPrecision TEXT 'exact'
                  firstImportId, lastImportId
                  createdAt, updatedAt, deletedAt NULL

path_point        timeUtcMs, latE7, lngE7                — PK(이 셋) = 합치기 키
                  offsetMin, localDate                   — INDEX(localDate)
                  lastImportId
```

- `lastImportId` 는 **이 행을 마지막으로 본 가져오기**다. 값이 바뀌지 않았어도 그 가져오기의 id 로 고친다. 파일 안 키 겹침을 알아내는 데 쓴다(6절).
- `path_point` 는 rowid 테이블로 둔다(`WITHOUT ROWID` 로 만들지 않는다). 같은 분 안의 점은 시각이 같으므로, 지도에 선을 그릴 때 `ORDER BY timeUtcMs, rowid` 로 **처음 넣은 순서(= 처음 가져온 파일에 나온 순서)**를 지킨다.

열거값(`semanticType`, `mode`)은 **받은 문자열 그대로** 저장한다. 화면 표시용 한국어 이름은 코드의 대응표에서 찾고, 표에 없는 값은 「기타」로 보인다. 구글이 값을 늘려도 데이터는 잃지 않는다.

### 마이그레이션 방침
- **0.1 태그부터는 스키마를 바꾸면 반드시 마이그레이션을 쓰고, 기존 기록을 지우는 방식은 쓰지 않는다.** 0.1 을 실제로 쓰는 기기가 있어 옛 DB 가 남아 있다. DB 버전을 올리고 새 `app/schemas/…/<버전>.json` 을 커밋하며, 이미 나간 버전의 JSON 은 고치지 않는다.
- **파괴적 폴백은 금지한다.** `fallbackToDestructiveMigration*` 를 쓰지 않는다 — 쓰면 사용자의 백업 원본이 조용히 지워진다(이 앱의 존재 이유를 깬다). 스키마를 바꾸는 PR 은 `Migration` 과 그 시험을 함께 낸다.
- 마이그레이션 시험: `MigrationTestHelper`(계측 시험). 스키마 JSON 은 `app/build.gradle.kts` 가 test·androidTest 의 assets 에 연결해 둔다(`app/schemas`). 버전 2 를 만드는 PR 이 첫 마이그레이션 시험을 쓴다(데이터가 든 v1 DB 를 만들어 v2 로 올리고 건수·값·id 가 그대로인지 본다).

### 나중을 위한 자리 (공유 대비 필드)

| 필드 | 0.1 에서 | 비고 |
|---|---|---|
| `id` (UUID v7) | `place`·`visit`·`activity`·`import_record` | **한 번 정하면 바뀌지 않는다.** 다시 가져와 값이 갱신돼도 id 는 그대로다(6절). 나중에 스토리가 `visitId` 로 가리키기 때문이다. |
| `ownerId` | `meta` 에 하나 | 설치 때 만든 UUID v7. 이메일과 무관. 스토어 등록 뒤 드라이브 manifest 에 써서 새 폰에서도 같게 한다. 행마다 두지 않는다. |
| `visibility` | `visit`·`activity`, 항상 `private` | 다른 값을 읽어도 비공개로 취급한다. |
| `locationPrecision` | `visit`·`activity`, 항상 `exact` | 나중 값: `dong`, `sigungu`, `hidden`. |
| blur(`sigunguCode`, `dongCode`, `boundaryVersion`) | `place`·`visit`, 0.1 은 NULL | 행정구역 경계 자료를 넣는 버전(색칠 지도)에서 **가져올 때 계산해 저장**한다. NULL 인 옛 행은 그때 한 번 채운다. |
| `isSensitive` | `place`, 0.1 은 0 | 집·회사 추정은 나중 버전. |
| `exifGpsStripped`, `hasOriginal`, `contentHash` | 0.1 에 테이블 없음 | 사진 기능을 넣는 버전에서 `photo` 테이블과 함께 만든다. 쓰지 않는 테이블을 미리 만들면 마이그레이션만 늘어서다. 필드 이름과 뜻은 여기서 고정한다. |
| `schemaVersion` | Room DB 버전 = 1 | 드라이브에 올리는 파일(스토어 등록 뒤)에는 파일마다 정수 `schemaVersion` 을 넣는다. |
| `createdAt`/`updatedAt`/`deletedAt` | 모든 기록 테이블 | UTC 밀리초. 삭제는 지움 표시. |

### UUID v7
안드로이드 표준 라이브러리에 v7 생성기가 없다. 의존성을 늘리지 않고 직접 만든다(약 30줄). 48비트 현재 밀리초 + 버전·변형 비트 + `SecureRandom`. 같은 밀리초 안에서는 증가하도록 카운터를 둔다. 버전·변형 비트와 정렬성을 단위 시험으로 확인한다.

---

## 6. 합치기(중복 제거)

### 키
| 종류 | 합치기 키 |
|---|---|
| visit | (`startUtcMs`, `endUtcMs`, `hierarchyLevel`) |
| activity | (`startUtcMs`, `endUtcMs`) |
| path point | (`timeUtcMs`, `latE7`, `lngE7`) |
| place | (`googlePlaceId`) |

- 시각은 **문자열이 아니라 순간**으로 비교한다. 다른 시간대의 기기에서 내보내면 같은 순간이 다른 문자열이 되기 때문이다.
- `placeId` 는 visit 키에 넣지 않는다. 구글이 같은 방문의 장소 추정을 바꾸면 새 값으로 바뀌어야지 두 줄이 되면 안 된다. 같은 파일 안의 같은 시각 쌍은 `hierarchyLevel` 로 갈린다(4절).
- 경로는 구간이 아니라 **점 단위**로 합친다. 경로 구간이 2시간 단위로 잘려 있어서, 다른 내보내기에서 자르는 위치가 달라도 점은 같기 때문이다.
- 경로 점 키에 **좌표를 넣는다.** 점 시각이 분 단위라(4절) 시각 하나로는 같은 분의 서로 다른 점이 한 줄로 합쳐져 경로가 조용히 사라진다. 경로 점은 시각·좌표가 곧 내용이라, 키가 같으면 같은 점이다. 그래서 경로 점에는 「키는 같고 값이 다르다」가 사실상 없다(남는 값은 오프셋과 현지 날짜뿐인데, 파일의 값이 아니라 합친 뒤 7절의 규칙으로 계산하는 값이라 비교하지 않는다).

### 필수 필드
- 구간 공통: `startTime`·`endTime` 이 있고 해석된다.
- visit: `topCandidate.placeLocation.latLng` 이 해석된다. **`hierarchyLevel` 은 필수가 아니다.** 없으면 `-1`(「모름」)로 저장하고 `visitsNoLevel` 로 센다. 방문 자체는 멀쩡한 기록이라 버리지 않는다. NULL 로 두지 않는 까닭: SQLite 의 UNIQUE 는 NULL 끼리 다른 값으로 보므로, 다시 가져올 때마다 같은 방문이 한 줄씩 늘어난다.
- activity: `start.latLng`·`end.latLng` 이 해석된다.
- path point: `point`·`time` 이 해석된다. 점 하나가 빠지면 그 점만 건너뛰고 센다.

### 규칙
1. 키가 없으면 새로 넣는다(새 UUID v7).
2. 키가 있으면 **새 파일 값으로 갱신하되 `id` 는 유지한다.** 값이 같으면 값은 손대지 않고(`lastImportId` 만 고친다) 「변화 없음」으로 센다.
3. 새 파일에 없는 옛 기록은 **지우지 않는다.** 구글에서 자동 삭제돼도 우리 쪽엔 남는다. 이것이 제품의 핵심이다.
4. 앱 안에서 지운 기록(`deletedAt` 있음)은 다시 가져와도 **되살리지 않는다.**
   - 삭제 표시 행의 처리를 한 줄로 정한다: **값·`deletedAt`·`updatedAt` 은 그대로 두고 `lastImportId` 만 이번 가져오기로 고치며, 값이 같든 다르든 「변화 없음」으로 센다**(고친 것이 없으므로 「갱신」으로 세지 않는다). `lastImportId` 를 고치므로 같은 파일에서 그 키를 또 만나면 일반 행과 같은 길(규칙 6)로 센다 — 이때 값은 저장된 값과 견준다. 그래서 지운 행이 있어도 같은 파일을 두 번 넣었을 때 건수가 같다. 경로 점은 개별로 지우지 않아(`deletedAt` 없음, 5절) 이 규칙에 해당하지 않는다.
5. 「새 파일」은 나중에 가져온 파일이다(마지막 가져오기 우선). 더 옛날 파일을 나중에 넣으면 그 값으로 되돌아갈 수 있다. 키가 정확히 같은 구간에서 값만 다를 때만 생기는 일이라 0.1 에서는 받아들이고 알려진 제약으로 둔다.
6. **한 파일 안에서 키가 겹치면 파일에 먼저 나온 것을 쓴다.** 뒤에 나온 것은 넣지도, 앞의 것을 덮어쓰지도 않는다.
   - 값까지 똑같으면 「파일 내 중복」으로 센다(잃는 것이 없다). 경로 점은 키가 같으면 늘 이쪽이다.
   - 값이 다르면(visit·activity) 「키 충돌」로 센다. 뒤의 기록은 DB 에 들어가지 않는다. 결과 화면에 건수를 보이고 `import_record` 에 남긴다. 확인한 파일에서는 나오지 않았다(4절). 나오면 `inspectFile` 의 건수로 빈도를 보고 키를 다시 정한다.
   - 「먼저 나온 것」으로 정하는 까닭: 같은 파일을 다시 넣으면 같은 것이 다시 이기므로 결과가 매번 같다. 「나중 것이 이긴다」로 하면 같은 파일 안에서 두 값이 서로를 덮어써, 다시 넣을 때마다 「갱신」이 생긴다.
   - 그래서 키가 겹치는 파일도 두 번째 가져오기는 **새로 0·갱신 0** 이고, 「파일 내 중복」·「키 충돌」 건수는 첫 번째와 같다.

### 구현
- minSdk 26 의 SQLite 는 `INSERT … ON CONFLICT DO UPDATE` 문법을 모른다(3.24 이상 필요). 그래서 행마다 아래 순서로 한다. `REPLACE` 는 쓰지 않는다. 행을 지웠다 다시 넣어 `id` 가 바뀐다.
  1. `INSERT OR IGNORE`(`firstImportId = lastImportId = 이번 가져오기`). 들어갔으면 「새로」. **방문은 그 앞에 `exists()` 선검사를 한다**: 키가 이미 있으면 `place` 행을 만들기 전에 돌아간다(겹친 방문이 쓸모없는 장소 행을 남기지 않게 — 「orphan place 방지」). 그래서 `IGNORE` 는 이 선검사를 빠져나온 경우를 위한 **안전망**일 뿐이고, `REPLACE` 로 바꿔도 시험이 통과한다(선검사가 먼저 막는다). `REPLACE` 는 여전히 쓰지 않는다 — 안전망이 뚫리는 날 `id` 가 바뀐다.
  2. 무시됐으면 키로 그 행의 `lastImportId`·값 열을 읽는다(UNIQUE 색인이라 빠르다).
  3. `lastImportId` 가 **이번 가져오기**면 같은 파일 안에서 이미 본 키다 → 규칙 6(쓰지 않고 「파일 내 중복」 또는 「키 충돌」).
  4. 아니면 값을 비교한다. 같으면 `lastImportId` 만 고치고 「변화 없음」, 다르면 값과 `lastImportId`·`updatedAt` 을 고치고 「갱신」. `deletedAt` 있는 행은 값을 고치지 않는다(규칙 4).
- 규칙은 `:core` 의 `Merger` 한 곳에 있고, 저장소는 `MergeTable`(조회·삽입·`lastImportId` 만 고치기·값 고치기 네 동작)로 갈아 끼운다. 그래서 규칙 1~6 은 메모리 표 위에서 JVM 시험(`MergerTest`)이 직접 지키고, Room 구현(`:app`)은 같은 규칙을 **따로 쓴 시나리오**(`MergeDbTest`)로 진짜 SQLite(Robolectric)와 에뮬레이터에서 시험한다. 두 시험은 시나리오가 별개라 서로 어긋나도 모른다 — 그 틈은 **차분 시험**(`MergeDifferentialTest`: 난수 시나리오 300 시드 × 6회를 메모리 표와 Room 에 나란히 넣어 건수 5칸과 표 전체를 견준다)이 지킨다. 값 비교는 부호 있는 영(`-0.0`)을 `0.0` 과 같게 본다(SQLite 가 정수꼴 실수를 정수로 저장해 부호를 잃는다).
- visit 의 `placeId` 는 `place`(키 `googlePlaceId`)를 찾거나 만들어 `placeRef` 로 잇는다. **새 방문·값이 바뀐 방문일 때만** 하고, 키가 겹쳐 쓰이지 않은 기록은 장소 행도 만들지 않는다(다시 가져와도 `place` 행이 늘지 않는다). `place` 의 대표 좌표는 마지막으로 새로 들어오거나 갱신된 방문의 좌표다.
- 파일 안 겹침을 **DB 의 `lastImportId` 로 알아낸다.** 지금까지 본 키를 메모리에 모으지 않으므로 메모리 사용이 파일 크기와 무관하게 유지된다(3절).
- **한 파일 가져오기 = 한 트랜잭션.** 중간에 실패·취소·앱 종료가 나면 통째로 되돌아간다. 반쯤 들어간 상태가 없으니 「다시 가져오기」만 하면 된다. 쓰기는 500건씩 묶어 넣는다. 커다란 트랜잭션이 문제를 일으키면(측정으로 확인), 임시 테이블에 넣고 마지막에 합치는 방식으로 바꾼다. **T6 측정(합성 150MB, 에뮬레이터)에서는 문제가 없어 이 방식을 쓰지 않는다**(0.1-plan.md T6 의 측정표). 트랜잭션이 커밋될 때까지 WAL 이 DB 크기만큼 자라므로, 가져오기가 커밋된 뒤 `wal_checkpoint(TRUNCATE)` 로 WAL 을 비운다. 되돌려도 WAL 파일은 줄지 않으므로 **실패·취소한 뒤에도** 이력 한 줄을 쓰기 전에 비운다(경로 점 날짜 다시 계산이 실패한 때도 같다). 다른 연결이 읽는 중이면 다 비우지 못할 수 있고, 그때도 결과는 그대로다.
- 실패·취소 때의 `import_record`(FAILED/CANCELLED) 한 줄은 본 트랜잭션을 되돌린 **뒤에 따로** 짧은 트랜잭션으로 쓴다. 그래서 「DB 변화 0」은 기록 테이블(`place`·`visit`·`activity`·`path_point`) 기준이고, `import_record` 한 줄만은 예외다.

### 알려진 제약
- 구글에서 구간 경계를 손보면(예: 방문 끝 시각을 몇 분 옮기면) 키가 달라져 옛 구간과 새 구간이 둘 다 남는다. 0.1 은 정확한 키만 쓴다. 「겹치는 거의 같은 구간」 처리는 가져오기 결과에서 실제 빈도를 본 뒤 정한다.
- `hierarchyLevel` 이 없던 방문(`-1`)이 나중 파일에서 값을 갖고 오면 다른 키가 되어 두 줄로 남는다. 확인한 파일에서는 없는 경우라 받아들인다.
- **키 충돌이 있는 파일 둘을 번갈아 가져오면 값이 번갈아 바뀐다.** 파일마다 「먼저 나온 값」이 이기고 가져오기는 나중 파일이 이기므로, 같은 키에 값 v1·v2 가 파일 X 에는 (v1, v2) 순서로, 파일 Y 에는 (v2, v1) 순서로 있으면 X → Y → X 로 가져올 때마다 v1 → v2 → v1 로 「갱신」이 생긴다(같은 파일을 연달아 넣으면 안정이다). 확인한 파일에서는 키 충돌이 없어 받아들인다(키 충돌이 실제로 나오면 키를 다시 정한다).
- **경로 점의 같은 분 안 순서는 「처음 가져온 파일에 나온 순서」다.** `ORDER BY timeUtcMs, rowid` 는 **한 파일 안의** 순서만 보장한다. 점 시각이 분 단위라 같은 분의 점은 시각으로 갈리지 않고, 여러 파일에 걸친 점은 처음 넣은 파일의 순서(`rowid`)를 따른다(나중 파일의 순서로 바뀌지 않는다). 지도에 그리는 선이 같은 분 안에서 조금 엇갈릴 수 있지만 그 분 밖의 순서는 늘 시각순이라 받아들이고, 표시 쪽(T9)에서 따로 보강하지 않는다.
- 경로 점: 다른 파일에서 같은 점의 좌표 자릿수가 달라지면(예: 끝자리 반올림 차이) 다른 점으로 남는다. 그날 선에 아주 가까운 점 하나가 더 생길 뿐이라 받아들인다.

---

## 7. 날짜·시간대

- **순간:** 시각 문자열을 그 문자열의 오프셋으로 해석해 UTC 밀리초로 바꾼다.
- **현지 오프셋:** 구간의 `startTimeTimezoneUtcOffsetMinutes`/`endTime…` 필드를 쓴다. 필드가 없으면 시각 문자열의 오프셋을 쓴다.
- **경로 점의 오프셋:** `timelinePath` 에는 필드가 없다. 점의 시각 t 에 대해 위에서부터 처음 맞는 것을 쓴다. 방문·이동을 합쳐 「구간」이라 부르고, 지움 표시가 있는 구간도 쓴다.
  1. t 를 포함하는 구간(시작 ≤ t ≤ 끝). 여럿이면 가장 늦게 시작한 것, 같으면 먼저 끝나는 것, 또 같으면 이동. 시작·끝 오프셋이 같으면 그 값이고, 다르면 **지나간 시간만큼 고르게 옮겨 간 값** `시작 + (끝 − 시작) × (t − 구간 시작) ÷ (구간 끝 − 구간 시작)` 을 분 단위로 반올림한다. 길이가 0이면 끝 오프셋. 반올림 때문에 날짜가 그 구간의 시작 날~끝 날 밖으로 나가면 반대쪽으로 반올림한다(이동 중의 점은 늘 그 이동의 출발 날과 도착 날 사이에 그려진다).
  2. 없으면 t 앞에서 가장 늦게 끝난 구간의 끝 오프셋.
  3. 그것도 없으면 t 뒤에서 가장 먼저 시작하는 구간의 시작 오프셋.
  4. 구간이 하나도 없으면 지금 값 그대로.
- **다시 계산하는 때:** 파서가 점에 매기는 오프셋(바로 앞에 나온 구간의 값, 없으면 점 문자열의 오프셋)은 임시값이다. 가져오기는 합친 뒤 **같은 트랜잭션에서** DB 안의 모든 점을 위 규칙으로 확정한다(`offsetMin`·`localDate` 만 고치고 행의 순서는 그대로다. 바뀐 수는 「갱신」에 넣지 않는다). 옛 규칙으로 저장된 DB 는 앱을 시작할 때 백그라운드에서 한 번 고친다(`meta.pathOffsetRule` 이 `"2"` 가 아니면). 그래서 합치기에서 경로 점은 키(시각·좌표)가 같으면 값도 같은 것으로 본다(6절).
- **현지 날짜:** 순간 + 현지 오프셋의 날짜. 시작·끝 각각 계산해 저장한다.
- **날짜별 보기:** D 일 화면에는 `startLocalDate` 와 `endLocalDate` 사이(작은 쪽 ≤ D ≤ 큰 쪽)에 D 가 드는 방문·이동을 모두 보인다. 자정을 넘기는 구간은 양쪽 날에 다 나온다. 자정 직후 동쪽으로 날짜변경선을 넘으면 도착 날이 출발 날보다 앞설 수 있어 두 날의 순서에 기대지 않는다(달력의 표시도 같다).
- **표시 시각:** 그 기록의 현지 시각으로 보인다(구글 타임라인과 같다). 폰의 현재 시간대로 바꾸지 않는다. 오프셋이 폰과 다른 기록에는 `UTC+9` 처럼 작게 붙인다.
- **해석 속도:** 오래 쓴 계정이면 시각 문자열을 아주 많이 해석한다. 29자 고정 꼴은 직접 자릿수를 읽는 빠른 경로로, 그 밖의 꼴은 `java.time.OffsetDateTime.parse` 로 처리한다. 두 경로가 같은 결과를 내는지 단위 시험으로 대조한다. 빠른 경로는 측정해서 느릴 때만 넣어도 된다.

---

## 8. 가져오기 경로

| 경로 | 0.1 | 방식 |
|---|---|---|
| 앱 안에서 파일 고르기 | **넣음** | `ACTION_OPEN_DOCUMENT`(SAF). 권한 불필요. 고르는 화면에는 **모든 파일**을 보인다(`*/*`): 사용자가 직접 여는 길이라 남의 공유 화면에 끼어들지 않고, 파일 앱마다 `.json` 에 붙이는 MIME 이 달라 좁히면 파일이 흐려져 못 고를 수 있다. 엉뚱한 파일은 아래 「첫머리 확인」이 거른다. |
| 공유 시트로 받기 / 다른 앱으로 열기 | **넣음** | 인텐트 필터: `ACTION_VIEW`(스킴 `content`)는 `application/json`·`application/octet-stream`·`text/plain`, `ACTION_SEND` 는 `application/json`·`application/octet-stream`(`text/plain` 은 글 공유 전부에 앱이 뜨게 되므로 뺐다). 받은 URI 는 그 자리에서 한 번만 읽는다. |
| 보관 폴더 자동 감지 | **스토어 등록 뒤 [확정]** | 아래 |

**자동 감지를 스토어 등록 뒤로 미루는 이유.**
- 감지한 뒤 할 일이 0.1 에는 없다. 자동 감지의 값어치는 「내보내기만 하면 드라이브 올리기까지 알아서 끝난다」에 있는데, 드라이브 올리기는 스토어 등록 뒤다. 0.1 에서는 사용자가 앱을 열어야 볼 수 있으니, 파일 고르기와 공유로 충분하다.
- 붙는 일이 많다. 폴더 권한(`ACTION_OPEN_DOCUMENT_TREE` + 지속 권한), 주기적 확인(WorkManager), 새 파일 판정, 권한이 풀렸을 때 처리가 따라온다.
- 전제가 아직 확인되지 않았다. 내보내기 저장 위치를 기억하는지는 실기기로 확인할 항목이다.
- MIME 이 무엇으로 오는지도 실기기에서 확인한다. 위 세 가지에 없는 MIME 이면 필터에 더한다. `*/*` 로 받으면 모든 파일 공유 화면에 앱이 끼어들어서 기본으로는 쓰지 않는다.

**한 번 읽어 네 가지를 한다.** 입력 스트림을 SHA-256 계산 → 읽은 바이트 세기 → gzip 사본 쓰기 → 파서 순으로 겹쳐 한 번만 읽는다.
- 해시: 해시는 파일을 다 읽어야 나오므로 가져오기 전에 묻지 않는다. 같은 해시의 DONE 기록이 이미 있으면 **결과 화면에** 「이미 가져온 적 있는 파일입니다」를 함께 보인다. 합치기는 그대로 탄다(건수 불변이 합치기로 보장돼야 한다. 해시로 건너뛰어 숨기지 않는다).
- gzip 원본 사본: 앱 전용 저장소에 최근 3개까지 둔다. 파서를 고친 뒤 다시 읽거나, 스토어 등록 뒤 드라이브에 올릴 원본이 된다. 읽는 동안에는 임시 이름으로 쓰고, **트랜잭션이 커밋된 뒤에만** 사본 이름으로 바꾼다. 실패·취소면 임시 파일을 지운다. 앱이 죽어 남은 임시 파일은 다음 실행 때 지운다.

**구현(T6, `:app` 의 `importer` 패키지).**
- `ImportRunner.start(ImportSource)` → `ImportJob`(진행률 `StateFlow`·취소·결과 `Deferred`). 결과는 예외가 아니라 값이다: `Done`(건수·SHA-256·같은 해시 여부·직전 가져오기의 기간·사본 이름) / `UnsupportedFormat` / `Failed`(종류와 값 없는 위치) / `Cancelled`. 한 번에 하나만 돈다.
- 한 번 읽는 길: `TeeInputStream`(해시·바이트 세기·gzip 사본 쓰기)을 파서가 읽는다. 파서가 문서 끝에서 멈추고 남긴 뒷부분은 해시·사본에 넣으려고 끝까지 읽는다.
- **`import_record` 는 DONE 이면 합치기와 같은 트랜잭션 안에서** 쓰고(데이터와 기록이 함께 들어가거나 함께 없다), FAILED·CANCELLED·미지원 형식은 되돌린 **뒤에 따로** 쓴다. 지원하지 않는 형식(옛 Takeout·아이폰·알 수 없음)은 파서가 알아본 즉시 멈추고 아무것도 합치지 않으며 사본도 남기지 않는다. 기록은 FAILED + `formatKind` 로 남긴다(별도 상태를 늘리지 않았다).
- **「같은 파일」 판정은 DONE 기록의 SHA-256 으로만** 한다. 실패·취소·미지원은 해시를 계산하지 않는다. 같은 해시여도 합치기는 그대로 탄다. 사본은 같은 파일이어도 새로 만든다(최근 3개 규칙이 오래된 것을 치운다).
- 사본: 임시 이름(`<가져오기id>.json.gz.part`) → 커밋 뒤에 `<가져오기id>.json.gz`. gzip 은 커밋 **전에** 끝까지 쓰고 디스크에 밀어 넣어 둔다. 커밋 직후 이름을 바꾸기 전에 죽으면, 다음 실행 때 `recoverLeftovers` 가 그 가져오기의 DONE 기록을 보고 살리고, DONE 이 아니면 지운다. 오래된 사본을 치우면 그 기록의 `originalCopyName` 을 비운다. gzip 은 수준 1(속도 우선)이다.
- **「이 기간이 직전보다 줄었다」는 파이프라인이 판정하지 않는다.** 결과에 이번 기간과 직전 DONE 가져오기의 기간을 함께 실어 두고, 문구는 T8 화면이 정한다.
- **로그를 남기지 않는다.** 배포 소스에 `Log`·`println` 같은 호출이 없다(`ImportLogTest` 가 소스를 훑어 막는다). 오류 결과에는 종류와 값 없는 경로·바이트 위치뿐이다.

**구현(T7, `:app` 의 `importer` 패키지와 `MainActivity`).** 파일이 들어오는 세 길(앱 안 고르기·공유·「다른 앱으로 열기」)이 모두 `ImportEntry.submit(ImportSource)` 하나로 모인다.
- **들어오는 인텐트를 믿지 않는다**(`IncomingIntent`). 액티비티는 `exported` 라 누구든 부를 수 있고 필터는 안전장치가 아니다. 그래서 코드가 다시 거른다: **`content://`(권한 있는 authority)만** 받는다 — `file://`(앱이 읽을 수 있는 다른 파일을 가리키게 사칭 가능)·`http(s)`·그 밖의 스킴은 버린다. `ACTION_SEND`·`ACTION_VIEW` 만 받고, 여러 개 공유와 글 공유는 받지 않는다. 잘못된 종류의 extra·깨진 Parcelable 은 예외를 삼키고 「없음」으로 본다. 제공자가 주는 이름은 제어 문자·줄 구분자·**방향 제어 문자**(U+202A~202E 등, 보이는 확장자를 뒤집어 속이는 데 쓰인다)를 빼고 200 **글자(코드 포인트)** 로 자른다(UTF-16 단위로 자르면 이모지의 서로게이트 쌍이 반으로 잘린다). 크기는 진행률 표시와 아래 「크기 상한」의 사전 안내에만 쓴다(거짓이어도 해가 없다 — 상한은 읽은 바이트로 다시 막는다). URI·이름·extra 는 로그에 남기지 않는다.
- **인텐트는 한 번만 처리한다**: `MainActivity` 가 처음 만들어질 때(`savedInstanceState == null`)와 `onNewIntent` 에서만 받는다. 화면 회전·프로세스 복원·「최근 앱」에서 되살릴 때 같은 인텐트로 같은 파일을 또 가져오지 않는다. `launchMode="singleTop"` 이라 화면이 떠 있으면 새 화면을 쌓지 않는다.
- **첫머리 확인**(`JsonSniffer`): 열어서 앞쪽(UTF-8 BOM·공백 건너뛰고 첫 글자가 `{` 또는 `[`)만 본다. 아니면 **가져오기를 시작하지 않는다** — `import_record` 도 남지 않아 DB 변화 0 이다(비어 있음·JSON 아님·열 수 없음 세 가지가 안내로 나온다). 스트림은 **한 번만 연다**: 살펴본 앞부분을 되돌려 놓은 같은 스트림을 파이프라인이 이어서 읽는다. JSON 이지만 우리 형식이 아닌 것(옛 Takeout 등)과 읽다 깨진 것은 파서가 가려 `UnsupportedFormat`·`Failed` 로 안내하고 FAILED 기록이 남는다(T6).
- **한 번에 하나만**: 하나가 도는 중에 또 받으면 거부하고(받은 파일은 열지도 않는다) 「이미 가져오는 중」을 알린다.
- **메인 스레드에서 디스크·IPC 를 하지 않는다.** `ImportRunner.start` 는 소스의 크기·이름·열기를 IO 코루틴 안에서 처음 묻는다(T6 검증 nit 1 — `ContentResolver.query` 가 메인을 막지 않는다). 디버그 빌드는 StrictMode(`penaltyLog`)를 켠다(`HandprintApp`). 시험이 「호출 스레드에서 아무것도 안 묻는다」를 지킨다.
- 상태 흐름(`ImportUiState`): `Idle` → `Opening`(열어 첫머리 확인) → `Running(진행률)` → `Ended(끝 종류)`. 화면(T8 에서 본격으로)은 `HandprintApp.importEntry.state` 를 구독하고 앱 범위에서 돌므로 회전에도 이어진다. 끝 종류에는 값이 없다(건수와 종류뿐).
- 화면(T7)은 홈의 「파일 고르기」와 「가져오는 중 / 끝남 / 실패」 한 줄·취소뿐이었다. 진행 문구는 TalkBack 이 읽을 라벨을 가진다. 결과·이력 화면은 T8 에서 만들었다(아래).

**구현(T8, `:app` 의 `ui` 패키지와 `importer`·`data`).** 화면은 상태를 받아 그리기만 하는 함수와, DB 를 읽어 그것을 부르는 얇은 함수로 나눈다(시험이 앞쪽을 직접 그린다).
- **외부 앱이 보낸 파일은 사용자가 확인한 뒤에만 가져온다**(T7 검증 nit 3). 공유·「다른 앱으로 열기」는 `ImportEntry.propose` 로 들어와 이름·크기만 알아보고 `Confirm` 상태에서 **멈춘다 — 파일을 열지도 않는다.** 화면이 이름·크기를 보이고, 「가져오기」를 눌러야(`confirm`) 시작한다. 「취소」·뒤로는 파일을 버리고 처음으로 돌아가며 DB·`import_record` 변화가 없다. 이유: 액티비티가 `exported` 라 어떤 앱이든 사용자 몰래 가짜 기록을 밀어 넣을 수 있다. 앱 안 「파일 고르기」(`ACTION_OPEN_DOCUMENT`)는 사용자가 직접 고른 것이라 확인 없이 바로 간다. 확인을 기다리는 중에 다른 외부 파일이 오면 나중 것이 대신한다(둘 다 아직 시작 전이다). 하나가 도는 중이면 거부한다.
- **보낸 파일 때문에 새로 열린 화면은 끝나면 닫는다**(0.2-plan.md T8). 공유는 보내던 앱의 화면 묶음 위에 `MainActivity` 를 하나 더 만들기 때문에, 취소하면 이 앱의 홈이 거기 남았다. 그렇게 **새로 만들어진** 화면은 입구가 `Idle` 로 돌아오면(취소·닫기·뒤로 가기) `finish()` 한다. 이 표시는 저장 상태에 담아 회전에도 남는다. 이미 떠 있던 화면이 `onNewIntent` 로 받은 것과 「달력에서 보기」를 누른 경우는 닫지 않는다. 닫힐 화면은 받은 파일함을 올리지 않는다. 프로세스가 죽었다 살아나면 확인 화면도 사라지므로, 이 경우에만 같은 인텐트의 파일을 확인 화면에 다시 올린다(「가져오기」를 눌러야 시작하는 것은 같다). 저장할 때 이미 결과·안내를 보고 있었다면 다시 묻지 않고, **닫지도 않고 홈을 보인다**(「최근 앱」에서 눌렀는데 잠깐 떴다 꺼지면 앱이 죽은 것처럼 보인다, 0.2 T6). 저장한 뒤 화면 밖에서 가져오기가 끝나고 프로세스가 죽은 경우는 가릴 수 없어 다시 묻는다(다시 가져와도 새 기록은 0건이다). `launchMode` 를 `singleTask` 로 바꾸지 않는다(취소해도 보내던 앱으로 돌아가지 않는다).
- **크기 상한 2GiB**(`ImportLimits.MAX_BYTES`). 근거: 합성 150MB 가 DB 71MB·gzip 사본 18MB·가져오기 중 WAL 최고 71MB 였다(T6 측정). 2GiB 는 최악에 DB 약 1GB + WAL 약 1GB + 사본이 한꺼번에 필요한, 폰 저장공간을 끝까지 쓸 수 있는 크기의 위쪽 끝이다. 정상 내보내기는 이보다 훨씬 작아 막힐 일이 없고, 외부 앱이 끝없는 JSON 을 흘려 한 트랜잭션·gzip 사본을 무한히 키우는 길은 막는다. **두 겹이다**: ① 제공자가 알린 크기가 넘으면 열지도 않고 안내한다(확인 화면에서도 「가져오기」 없이 닫기만, 직접 고른 파일은 `TooLarge` 로 끝). ② 크기를 모르거나 거짓이면 읽은 바이트(`TeeInputStream`)가 넘는 순간 멈춘다(`FailureKind.TOO_LARGE`) — 한 트랜잭션이 통째로 되돌아가고 사본 임시 파일이 지워지며 `import_record` 는 FAILED 로 남는다. 상한과 같은 크기는 받는다.
- **화면 구성.** 단일 액티비티 안의 Navigation Compose: 홈 · 달력 · 하루 · 가져오기 이력 · 정보 · **가져오기 화면**. 입구 상태가 `Idle` 이 아니면(확인·진행·결과·지우기) 어느 화면에 있든 가져오기 화면이 위에 열리고, 끝 안내를 닫으면 원래 화면으로 돌아온다(외부 앱에서 들어온 파일도 같은 길이다). 진행 중에는 뒤로 가기를 막는다 — 가져오기는 앱 범위에서 계속 도는데 화면만 닫히면 진행을 볼 수도 멈출 수도 없다(멈추려면 「취소」). 설정 화면과 「지도 표시」 스위치는 지도가 들어오는 T9 에서 만든다(스위치가 없으면 설정에 둘 것이 없다).
- **결과 화면**은 기간, 새로/갱신/변화 없음(방문·이동·경로 점), 파일 내 중복·키 충돌·계층 없음·건너뜀(0 이 아닐 때만), 「이미 가져온 파일」, **기간 알림**을 보인다. 직전 DONE 가져오기보다 **하루 넘게** 늦게 시작하면 「지난번보다 늦은 날부터 시작하는 파일입니다. 앱에 있던 앞부분 기록은 그대로입니다.」, 하루 넘게 이르게 끝나면 「지난번보다 이른 날에 끝나는 파일입니다. 예전에 내보낸 파일일 수 있습니다.」다(`ImportDoneSummary.startsLater`·`endsEarlier`, 0.2-plan.md T7 b). 잘못된 일이 아니라서 오류 색을 쓰지 않는다. 이번 파일에 구간이 하나도 없으면 「가져올 기록이 없었습니다」만 말한다. 지원하지 않는 형식(`formatKind` 가 `DEVICE_EXPORT` 가 아닌 FAILED)·깨짐·취소·JSON 아님·비어 있음·열 수 없음·너무 큼은 각자 문구가 있고 모두 「아무것도 바뀌지 않았습니다」를 말한다. **이력**은 같은 `import_record` 한 줄 한 줄이고, FAILED 중 미지원 형식은 `formatKind` 로 가른다(파이프라인이 별도 상태를 늘리지 않는다, 위 T6).
- **화면에 좌표·장소 ID 를 내지 않는다.** 하루 목록은 장소 종류·현지 시각·머문 시간·이동 수단·거리만 보인다(장소 이름이 없다, 4절). 화면 모델(`VisitItem`·`ActivityItem`)에는 좌표·장소 ID 가 아예 없고 `toString` 도 값을 싣지 않는다. 좌표는 지도(T9)가 따로 읽는다. 로그에는 어떤 값도 찍지 않는다(11절). **`hierarchyLevel` 은 하루 화면에 보이지 않는다**(쓰는 사람에게 뜻이 없다. 값은 자료와 화면 모델에 그대로 두고, 같은 시각의 겹친 방문은 둘 다 카드로 보인다). 시각은 그 기록의 현지 오프셋으로 보이고(7절), 폰의 그 순간 오프셋과 다르면 `UTC+9` 를 붙이며, 보는 날과 다른 날의 시각에는 날짜(`3/4`)를 붙인다. 가져오기 기간처럼 오프셋이 따로 없는 UTC 시각은 폰의 시간대로 본다.
- **달력과 하루의 읽기.** 달력의 「기록 있는 날」은 그 달과 겹치는 방문·이동의 서로 다른 (시작 날, 끝 날) 쌍과 경로 점이 있는 날로 정한다(하루를 넘기는 구간은 걸친 날 모두에 표시, 7절). 읽는 동안에도 달력 틀은 바로 보이고 표시는 뒤따라 찍힌다. 표시는 숫자 뒤의 옅은 둥근 바탕과 굵은 글씨다(색만으로 가르지 않는다. 0.2-plan.md T7 e). 모든 DB 읽기는 IO 에서 하고 메인 스레드에서는 하지 않는다. 시간 목표는 0.1-plan.md T8 의 측정을 본다.
- **「기기 안 데이터 전부 지우기」**(`DataWiper`): DB 의 모든 표(`ownerId` 포함)와 원본 gzip 사본·임시 파일, 앱 캐시 폴더를 지우고 **지운 뒤 확인한다** — 남은 행·사본·파일 수를 세어 화면에 알린다(남은 것이 있으면 「다 지우지 못했습니다」). 정보 화면에서 확인 두 번을 거친다. 도는 동안 입구는 가져오기를 받지 않고, 가져오기·확인 대기 중에는 시작하지 않는다. 지도 캐시(T9)는 그때 더한다.
- **지도가 아직 없는 빌드의 정보 화면은 지도 제공자·지도 자료 출처를 적지 않는다**(이 빌드는 통신을 하지 않는다 — 지금 적으면 사실과 다르다). 데이터 처리 방식·라이선스 목록은 이 빌드에 실제로 들어 있는 것만 보이고, 지도 고지·출처·타일 캐시 지우기는 T9 가 더한다.
- **남은 임시 파일 정리의 순서**(T7 검증 nit 5). `recoverLeftovers` 는 가져오기가 도는 중이면 **건너뛰지 않고 미룬다**: 도는 가져오기의 `.part` 를 죽어서 남은 것으로 오인하면 안 되므로 지금은 못 하지만, 그 가져오기가 끝나는 때 이어서 한다(그렇지 않으면 이전 비정상 종료의 임시 파일이 다음 실행까지 남는다). 가져오기의 시작은 정리가 훑는 동안 잠금 앞에서 기다린다.
- **제출·취소 순서**(T7 검증 nit 2). 가져오기를 시작해 잡아 두는 일과 「열기 중에 온 취소」를 이어받는 일을 한 잠금 안에서 한다 — 취소는 그 잠금 앞이면 플래그로, 뒤면 `job.cancel()` 로 닿아 빠지는 틈이 없다. 열기 중 취소 뒤 JSON 이 아니라 끝난 경우의 취소 표시는 다음 제출·제안이 시작할 때 지운다.

**가져오기 진행률의 약속(T6 검증 nit 6).** `ImportProgress.fraction`: `STARTING` 은 항상 0(크기는 IO 쪽에서 알아내므로 이때 모를 수 있다), `READING` 은 비율 또는 `null`(크기 모름), `FINISHED` 는 항상 1 — **실패·취소로 끝나도 1 이다.** 화면은 잘 끝났는지를 비율이 아니라 `ImportOutcome` 의 종류로 판단한다. 또 `import_record`(DONE)가 합치기와 같은 트랜잭션 안에서 쓰이는 것은 시험용 훅(`ImportRunner` 의 `inTransactionHook`: 기록을 쓴 직후·커밋 직전에 불린다)으로 지킨다 — 거기서 던지면 기록과 데이터가 함께 되돌아간다.

**긴 작업 처리.** 0.1 의 가져오기는 화면이 떠 있는 동안 앱 범위 코루틴에서 돈다(화면 회전에도 이어진다). WorkManager·포그라운드 서비스는 쓰지 않는다. 쓰면 알림·포그라운드 서비스 권한이 따라 들어오고, 한 트랜잭션이라 중간에 끊겨도 되돌아가기만 하니 다시 하면 된다. 백그라운드 처리는 자동 올리기와 함께 스토어 등록 뒤에 넣는다.

---

## 9. 지도

**0.1 의 하루 화면에 지도를 넣는다 [확정].** 그날의 경로(경로 점을 이은 선, 경로 점이 없으면 이동 구간의 시작–끝 직선)와 방문 지점(점)을 3D 지형 위에 보인다. 지도는 목록의 보조 영역이다 — 세로에서는 목록 위에, 가로에서는 지도를 왼쪽·목록을 오른쪽에 나란히 둔다(가로는 높이가 모자라고, 화면 전체를 스크롤하면 지도를 끄는 손짓이 스크롤과 다툰다). **지도가 없어도 목록만으로 하루를 볼 수 있어야 한다.**

### 엔진: 앱 안 WebView + CesiumJS [확정 — D7]
- 지도 영역은 WebView 하나다. 그 안에서 CesiumJS(Apache-2.0)가 지구와 지형을 그린다. 배경은 OpenStreetMap 래스터 타일, 지형 높이는 Mapzen terrarium 타일이다. **Cesium ion 은 쓰지 않는다**(토큰 없음).
- **바꾼 이유.** 처음 정한 MapLibre Native Android 는 3D 지형을 그리지 못한다. [MapLibre 스타일 명세의 `terrain` 지원 표](https://maplibre.org/maplibre-style-spec/terrain/)에서 Android 가 ❌ 이고, 네이티브 쪽 작업은 [maplibre-native #252](https://github.com/maplibre/maplibre-native/issues/252) 로 열려 있다. 그날 다닌 길을 지형 위에서 보이는 것이 이 지도의 핵심이라 엔진을 바꾼다. MapLibre Native + OpenFreeMap 안(D3 의 처음 안, D5)은 이것으로 대체한다.
- **CesiumJS 는 앱 assets 에 넣는다. 실행 중에 CDN 에서 받지 않는다.** 판은 **1.147.0 으로 고정**했다. 판·내려받은 곳·배포본과 각 파일의 SHA-256 은 `app/src/main/assets/map/cesium/BUNDLE.md` 에 있고, `sh scripts/verify-cesium-bundle.sh` 가 npm 의 공식 배포본과 바이트까지 같은지 대조한다. 판을 올릴 때는 아래 「번들」 목록과 트래픽 확인을 다시 한다.
  - **1.147.0 으로 정한 까닭.** 실현성 시험(실기기 Android 12 의 Chrome)이 1.147 이고, T9 의 에뮬레이터 확인도 이 판으로 했다. 1.148(10절에서 라이선스를 본 판)은 이 문서를 쓸 때 나온 지 이틀이라 실기기 시험을 거치지 않았다. 10절의 판 표기도 1.147.0 으로 맞췄고, 1.147.0 의 `LICENSE.md`·`ThirdParty.json` 에도 GPL 계열이 없음을 확인했다(MIT·BSD-3-Clause·Apache-2.0·ISC).
  - **레포에 넣고 빌드 때 받지 않는다.** 근거: ① 빌드·CI 가 npm 레지스트리에 기대지 않는다(오프라인·레지스트리 장애에도 같은 APK) ② 약 6.3MB(압축 약 1.9MB)로 레포에 부담이 안 된다 ③ 받은 바이트 그대로이고(`.gitattributes` 에서 줄끝 변환 끔) 검증 스크립트로 공식 배포본과 대조할 수 있다 ④ Git LFS 는 쓰지 않는다 — 공개 레포를 클론·CI 가 LFS 없이 받아도 빌드가 되어야 한다. 판을 올릴 때마다 약 6MB 가 늘지만 판 올림은 드물다.
- 페이지는 `androidx.webkit` 의 `WebViewAssetLoader` 로 `https://appassets.androidplatform.net/` 아래에서 연다. `file://` 로 열지 않는다(파일 접근 설정을 켜야 하고, 출처(origin)가 없어 CORS 가 꼬인다).
- WebView 설정: JavaScript 켬, `allowFileAccess`·`allowContentAccess` 끔, DOM 저장소·데이터베이스·위치 끔, 혼합 콘텐츠 막음, `addJavascriptInterface` 안 씀. 다른 주소로의 이동(`shouldOverrideUrlLoading`)은 모두 막는다. 출처 링크는 WebView 밖(기기 브라우저)에서 연다. 디버그 빌드만 원격 디버깅을 켠다(트래픽·렌더링 확인용).
- **앱과 페이지는 `WebMessageListener` 하나로만 주고받는다**(구현 `MapBridge`). 객체 이름 `handprint`, 허용 출처는 `https://appassets.androidplatform.net` 하나이고 최상위 페이지가 보낸 것만 받는다. 페이지가 `ready` 를 알리면 앱이 타일 주소 꼴(`init`)과 그날 선·점(`day`)·날아갈 곳(`fly`)을 답한다. 좌표는 **도 × 10⁷ 정수 배열**로 이 메시지에만 실린다 — URL·로그에는 싣지 않는다. 형식의 정본은 `MapMessages.kt` 이고 이 기능(`WEB_MESSAGE_LISTENER`)이 없는 기기는 지도 영역에 「이 기기에서는 지도를 그릴 수 없습니다」를 보인다.
- **첫 그림(`drawn`)과 로딩 표시(0.2 T7 a).** 페이지는 `globe.tilesLoaded` 가 참이 된 첫 프레임에 `drawn` 을 보낸다. 타일에 6초씩 지연을 준 에뮬레이터(API 36)에서 `drawn` 은 첫 화면의 타일 요청이 모두 응답된 뒤에 왔다. 그 전에는 지도 왼쪽 위에 진행 표시와 글을 한 줄짜리 알약으로 두고(가운데를 가리지 않고 터치는 지도로 통과한다), 타일을 못 받는 상태가 되면 위쪽의 오프라인 쪽지로 바꾼다.
- **요청은 허용 목록으로 가른다**(`MapRequestPolicy`, `shouldInterceptRequest`): https 의 우리 assets 지도 폴더만 `WebViewAssetLoader`, OSM·지형 타일 주소 꼴(정확히 `/z/x/y.png`)은 앱이 대신 받고, 그 밖의 호스트(ion·`cesium.com` 포함)는 요청이 나가기 전에 403 이다. **WebView 자신이 네트워크로 나가는 요청은 없다**(아래 「WebView 요청의 다른 헤더」).
- 페이지에 CSP 를 건다(HTTP 응답 헤더, `MapConfig.contentSecurityPolicy`): 스크립트·스타일은 `'self'` 만 기본으로, 이미지·`fetch` 는 `'self'` 와 아래 두 호스트만 허용한다. 코드가 실수로 다른 곳을 부르면 WebView 가 막는다. **T9 에서 CSP 위반 기록(CDP)으로 확인해 연 것:**
  - `script-src 'unsafe-eval'`: CesiumJS 에 묶인 Knockout 이 시작할 때 `(0,eval)("this")` 를 부른다(엄격 모드라 `this` 가 비어 있다). 막히면 Cesium.js 전체가 로드되지 않는다. 번들을 고쳐 쓰지 않으므로 이것만 연다. 페이지는 우리 assets 의 스크립트만 불러오고 어떤 입력도 코드로 해석하지 않는다. 호스트 제한(`img-src`·`connect-src`)은 그대로다.
  - `script-src blob:`·`worker-src blob:`: Cesium 의 작업자(`TaskProcessor`)가 `blob:` 래퍼 스크립트로 시작한다.
  - `style-src 'unsafe-inline'`: Cesium 이 요소에 인라인 스타일을 단다.
  - `img-src data: blob:`·`connect-src data: blob:`: 이미지 해석.

### 지도 데이터와 요청 호스트 [확정]

| 무엇 | 주소 | 누가 요청하나 |
|---|---|---|
| 배경 | `https://tile.openstreetmap.org/{z}/{x}/{y}.png` (OSM 표준 래스터 타일) | 앱 HTTP 클라이언트(`TileProxy`) — WebView 요청을 가로채 대신 받는다(아래 「OSM 타일 정책 대응」) |
| 지형 높이 | `https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png` ([Mapzen terrain tiles](https://registry.opendata.aws/terrain-tiles/), AWS 공개 데이터) | 앱 HTTP 클라이언트 — OSM 과 같이 WebView 요청을 가로채 대신 받는다(아래 「WebView 요청의 다른 헤더」) |
| 페이지·CesiumJS | `https://appassets.androidplatform.net/…` | 앱 assets(네트워크로 나가지 않는다) |

- 실현성 시험(실기기 Android 12 의 Chrome, 합성 경로, Cesium 1.147)에서 요청 호스트는 `s3.amazonaws.com` 과 `tile.openstreetmap.org` 뿐이었고, ion·`cesium.com` 요청은 0건이었다. **WebView 에서도 같다**(T9 트래픽 확인: 에뮬레이터 패킷의 DNS·접속 주소와 페이지의 요청 기록 — 결과는 0.1-plan.md T9).
- 두 호스트 모두 CORS 를 허용한다(`Access-Control-Allow-Origin: *`). 가로챈 OSM 응답을 WebView 에 돌려줄 때는 앱이 CORS 헤더를 붙인다.
- 호스트·주소 꼴은 코드 한 곳(`MapConfig`)에만 둔다. 제공자를 바꿀 때 그 한 곳만 고친다.

### 지형: terrarium 해석 [확정 — 실현성 시험으로 확인]
- `CustomHeightmapTerrainProvider` 로 만든다. 높이(m) = R×256 + G + B/256 − 32768. 타일 체계는 Web Mercator.
- 타일 이음새를 맞추려고 이웃 타일 PNG 도 읽는다. 그래서 원본 PNG 요청이 heightmap 수의 약 3배다. LRU 캐시와 같은 타일 요청 합치기로 같은 PNG 를 두 번 받지 않는다.
- 표본 수(samples)는 33 또는 65 중 T9 에서 실기기 성능을 보고 고른다.
- 지형 타일 하나를 못 받으면 **그 타일만 0m 평지**로 그린다. 지도 전체를 실패시키지 않는다.

### Cesium 설정 — ion·외부에 닿지 않게 [확정]
- `Ion.defaultAccessToken` 을 설정하지 않는다. ion 자원(`IonResource`, `createWorldTerrainAsync`, `createWorldImageryAsync`, Bing 이미지)을 쓰지 않는다.
- Viewer 의 기본 배경층을 쓰지 않고(`baseLayer: false`) OSM 층을 직접 더한다. ion·외부를 부르는 위젯(`baseLayerPicker`, `geocoder`)을 끈다. 쓰지 않는 위젯(animation, timeline, homeButton, sceneModePicker, navigationHelpButton, fullscreenButton, infoBox, selectionIndicator)과 하늘 상자·해·달도 끈다(그 텍스처를 번들에 넣지 않는다).
- CesiumJS 에는 사용 통계를 보내는 기능이 없다. WebView 쪽은 아래 「WebView 의 Google 통신」.

### WebView 의 Google 통신 [확정 — T9 트래픽으로 확인]
- **진단 자료 수집 거부.** manifest 에 `android.webkit.WebView.MetricsOptOut` = `true` 를 둔다. WebView 는 사용자가 동의하면 앱마다 진단 자료를 Google 에 올리는데, 이 값이 있으면 이 앱의 WebView 는 올리지 않는다([WebView 관리 — Opt out of metrics collection](https://developer.android.com/develop/ui/views/layout/webapps/managing-webview#metrics)).
- **Safe Browsing 끔.** manifest 에 `android.webkit.WebView.EnableSafeBrowsing` = `false` 를 둔다([WebView 관리 — Google Safe Browsing Service](https://developer.android.com/develop/ui/views/layout/webapps/managing-webview#safe-browsing)). Google 문서는 켜 두기를 권한다("We recommend keeping Google Safe Browsing enabled at all times").
  - **켜 두면 무엇이 어디로 가나(공식 문서로 확인한 것).** [Chromium 의 WebView Safe Browsing 설명](https://chromium.googlesource.com/chromium/src/+/main/android_webview/browser/safe_browsing/README.md)에 따르면 WebView 는 **주소 원문을 Google 에 보내지 않는다**(주소를 그대로 보내는 방식은 "not currently supported in Android WebView"). 대조는 두 방식 중 하나다. ① 기기 안의 **부분 해시**(해시 앞 몇 바이트) 목록과 대조하고, 앞부분이 맞을 때만 서버에 그 접두사에 해당하는 전체 해시들을 받아 기기에서 최종 판정한다(V4, "Local Blocklist"). ② M126 부터는 사용자가 기기 설정의 실시간 보호를 켜 두었으면 **주소의 부분 해시를 프록시를 거쳐 서버에** 보내 실시간으로 대조한다(V5, "sends a partial hash of the URL to the server through a proxy"). 이 기능은 Google Play 서비스에 기대는 구현이다.
  - **확인 못 한 것.** 이 대조가 페이지 이동(navigation)만 보는지, 페이지가 부르는 타일 같은 하위 요청까지 보는지는 공식 문서에서 확인하지 못했다(문서는 "For each navigation" 으로 설명한다). 그래서 「켜 두면 타일 주소가 Google 에 간다」고 단정하지 않는다.
  - **끄는 까닭.** 이 WebView 는 우리 assets 의 페이지 하나만 열고 다른 주소로 가지 못하며, 받는 것은 고정된 두 호스트의 타일뿐이라 대조로 얻을 보호가 거의 없다. 끄면 이 WebView 에서 Safe Browsing 조회(부분 해시 조회 포함)가 생길 여지 자체가 없어져, 「지도 통신은 두 제공자에게만 간다」는 약속을 트래픽 확인으로 깨끗하게 판정할 수 있다.

### OSM 타일 정책 대응 [확정]
근거: [OSM 타일 이용 정책](https://operations.osmfoundation.org/policies/tiles/)(T9 착수 때 원문을 다시 읽는다).
- **User-Agent.** 정책은 앱에 「앱을 밝히는 고유하고 안정된 User-Agent」를 요구하고("Apps must configure a distinct, stable User-Agent naming your app and optionally a contact URL or email"), 라이브러리 기본값이나 다른 앱 흉내를 금한다("Masquerade as another app’s User-Agent, or rely on a library’s default User-Agent"). WebView 기본 UA 는 브라우저 UA 라 앱 요청에 맞지 않다. 그래서 OSM 요청의 UA 는 `simple-handprint/<versionName> (+https://github.com/genishs/simple-handprint)` 로 보낸다. 기기 모델·안드로이드 판·식별자는 넣지 않는다.
- **OSM 요청은 앱이 대신 받는다.** `WebViewClient.shouldInterceptRequest` 에서 **`tile.openstreetmap.org` 요청**(과 T9 에서 정한 대로 지형 타일 요청)을 가로채 앱 HTTP 클라이언트(`TileProxy`)로 받는다. UA 만이 이유는 아니다 — WebView 의 UA 도 아래처럼 같은 값으로 바꾸므로 UA 하나로는 가로챌 까닭이 되지 않는다. 가로채는 까닭은 다음이다.
  - **Referer.** WebView 에서 바로 요청하면 Referer 로 우리 페이지의 주소(`https://appassets.androidplatform.net/…`)가 붙는다. 이것은 실제 웹사이트가 아니라 assets 를 열려고 쓰는 가짜 출처다. 정책의 Referer 요구는 웹 페이지 몫이고("From web pages, ensure a valid HTTP Referer header is sent"), 앱은 Referer 가 없어도 된다("Native apps usually do not have a referer, this is ok"). 앱이 대신 받으면 Referer 없는 앱 요청으로 정직하게 나간다. 반대로 페이지에서 `Referrer-Policy` 로 Referer 를 지우는 것은 정책이 웹에 금하는 일이다("Do not set a restrictive Referrer-Policy …").
  - **WebView 가 붙이는 다른 헤더를 피한다.** WebView 요청에는 UA 말고도 `X-Requested-With`(앱 패키지 이름)·User-Agent Client Hints(`Sec-CH-UA*`)·`Accept-Language` 등이 실린다(아래 「WebView 요청의 다른 헤더」). 앱이 대신 받으면 OSM 쪽 헤더는 우리가 정한 것만 나간다.
  - **캐시를 우리가 쥔다.** 디스크 캐시(상한 100MB — 두 제공자 합계, 앱 캐시 폴더)의 크기와 삭제(「기기 안 데이터 전부 지우기」)를 앱이 직접 다루고, 정책이 요구하는 캐시 헤더 존중과 조건부 요청(`If-None-Match`·`If-Modified-Since`)을 플랫폼 캐시가 확실히 한다(아래 「캐시」).
- **지형 요청도 앱이 대신 받는다 [T9 에서 정함].** WebView 가 직접 보내는 S3 요청의 헤더를 T9 트래픽 확인에서 **네트워크에서 실제로 나간 헤더 전체**(WebView 의 net-log, 캡처 모드 Everything)로 기록했다(에뮬레이터 API 36, WebView 133, 합성 데이터). UA 를 앱 값으로 바꿔도 이만큼이 나갔다:

  ```
  Host: s3.amazonaws.com
  Connection: keep-alive
  sec-ch-ua-platform: "Android"
  User-Agent: simple-handprint/0.1.1 (+https://github.com/genishs/simple-handprint)
  sec-ch-ua: "Not(A:Brand";v="99", "Android WebView";v="133", "Chromium";v="133"
  sec-ch-ua-mobile: ?1
  Accept: */*
  Origin: https://appassets.androidplatform.net
  X-Requested-With: com.sgshs.simple.handprint
  Sec-Fetch-Site: cross-site
  Sec-Fetch-Mode: cors
  Sec-Fetch-Dest: empty
  Accept-Encoding: gzip, deflate, br, zstd
  Accept-Language: en-US,en;q=0.9
  ```

  S3 응답에는 `Accept-CH` 가 없었다(그래서 높은 엔트로피 Client Hints 는 가지 않는다). Referer 는 페이지가 `referrerPolicy: 'no-referrer'` 로 요청해 붙지 않았다.
  - **「앱 이름·버전」(README)을 넘는 것.** `Origin`(우리 가짜 출처 — CORS 때문에 빼지 못한다), `X-Requested-With`(앱 패키지 이름), `sec-ch-ua*`(WebView 브랜드·**엔진 판 133**·모바일 여부·플랫폼 Android), `Accept-Language`(**기기 언어** — 에뮬레이터는 en-US 였고 실제 폰에서는 그 폰의 언어가 실린다). 아래 판단 규칙의 ①·② 중 **①을 택했다.**
  - **① 선택 근거.** README 의 약속(「앱 이름·버전」)을 헤더 문구로 늘리는 것보다, 약속대로 **나가는 헤더를 우리가 정하는 쪽**이 정직하고 단순하다. 앱이 대신 받으면 OSM 과 같은 길이라 코드가 한 갈래이고, WebView 구현이 바뀌어도(`X-Requested-With` 제거 계획이 취소된 것처럼 WebView 가 붙이는 헤더는 우리 통제 밖이다) 약속이 깨지지 않는다. `setUserAgentMetadata` 로 Client Hints 를 덮어쓰는 길은 `X-Requested-With`·`Accept-Language`·`Origin` 을 못 지워서 택하지 않았다. 대가: WebView 의 HTTP 캐시를 못 쓰고 앱의 디스크 캐시 하나(두 제공자 합계 100MB)가 맡는다 — 서버 캐시 헤더를 따르는 점은 같다.
  - **결과.** 두 제공자에게 가는 헤더는 `User-Agent`·`Accept`(우리가 정한 것)와 `Host`·`Connection`·`Accept-Encoding: gzip`(플랫폼 HTTP 클라이언트의 연결용 헤더)뿐이다. `Referer`·`Origin`·`X-Requested-With`·`Sec-CH-UA*`·`Accept-Language`·쿠키는 가지 않는다(`TileProxyTest` 가 실제 소켓으로 로컬 서버가 받은 헤더 이름 전체를 단언한다). WebView 의 UA(`WebSettings.setUserAgentString`)도 같은 값으로 두지만 WebView 는 네트워크로 나가지 않으므로 지금은 쓰이지 않는다. README 의 「앱 이름·버전」 문구가 그대로 맞고, 처음 안내·정보 화면에 「타일은 앱이 직접 받는다」를 더했다.
  - T9 이전의 공식 문서 조사(`X-Requested-With` 는 끌 수 없음, `setRequestedWithHeaderOriginAllowList` 폐기, 낮은 엔트로피 Client Hints 만 기본 전송)는 위 기록과 맞는다 — 앞으로 WebView 가 직접 나가는 요청을 하나라도 더하면 이 판단을 다시 한다.
  - **판단 규칙(이 규칙은 그대로 둔다).** 위 헤더가 README 의 약속(「앱 이름·버전」)을 넘는 정보를 싣는다면, ① 지형 요청도 OSM 처럼 앱이 대신 받아 헤더를 우리가 정하거나 ② README·처리방침·첫 안내 문구에 그 헤더를 적는다. 약속과 실제가 다른 채로 두지 않는다.
- **Referer.** 가로챈 OSM 요청에는 Referer 를 싣지 않는다. 정책은 앱에 Referer 가 없어도 된다고 한다("Native apps usually do not have a referer, this is ok").
- **캐시.** 서버 캐시 헤더(`Cache-Control`·`Expires`·`ETag`)를 따르고 `no-cache` 류 헤더를 보내지 않는다(정책 3.2). 앱 HTTP 클라이언트에 디스크 캐시(상한 50MB, 앱 캐시 폴더)를 붙여 다시 본 지역은 다시 받지 않고, 만료된 타일은 조건부 요청(`If-None-Match`)으로 확인한다. 지형 타일도 같은 앱 캐시가 맡는다(S3 응답에는 `Cache-Control` 이 없어 `ETag`·`Last-Modified` 로 짐작해 캐시한다). 상한은 두 제공자 합계 100MB 다(지형 PNG 가 한 장 수십~백 KB 라 50MB 로 합치면 지형이 OSM 을 밀어낸다).
- **미리 받기·오프라인 저장 없음.** 정책은 미리 받기를 금하고("Bulk download (“scrape”) tiles or offer prefetch features") 오프라인 사용을 허용하지 않는다("Offline use is not permitted on tile.openstreetmap.org"). 화면에 보이는 타일만 받는다. 지역 미리 받기·「나중을 위해 저장」을 넣지 않고, 만료를 무시하고 캐시를 붙잡는 설정(`max-stale`·`only-if-cached` 등)도 쓰지 않는다.
- **사용량.** 정책상 서비스는 보장이 없고 예고 없이 막힐 수 있다. 0.1 은 사용량을 따로 제한하지 않는다. 막히면 그때 정한다(제공자를 바꾸면 `MapConfig` 한 곳과 출처 문구를 고친다).

### 출처 표시 [확정]
- 지도 영역 오른쪽 아래에 **항상 보이게** 둔다. 접거나 버튼 뒤에 숨기지 않는다(정책: "Do not hide attribution beneath UI, behind toggles, or off-screen"). 문구는 WebView 위에 겹친 앱 화면 요소로 그린다.
  - `© OpenStreetMap contributors` — 누르면 <https://www.openstreetmap.org/copyright>(ODbL 안내 포함). 정책이 예로 든 문구("Typically: © OpenStreetMap contributors")와 같다.
  - `지형: Mapzen, USGS 외` — 누르면 정보 화면의 지형 자료 출처 전체로 간다.
- 정보 화면에는 지형 자료 출처 목록 전문을 영어 원문 그대로 싣는다. 근거는 [tilezen 의 출처 문서](https://github.com/tilezen/joerd/blob/master/docs/attribution.md) 「Required attribution when using Mapzen's hosted service」 목록이다. `Mapzen` 과 ArcticDEM·Australia·Austria·Canada·Europe(EU-DEM)·ETOPO1(NOAA)·Mexico(INEGI)·New Zealand(LINZ)·Norway(Kartverket)·United Kingdom(Environment Agency), 그리고 "United States 3DEP (formerly NED) and global GMTED2010 and SRTM terrain data courtesy of the U.S. Geological Survey." 로 이뤄진다. 같은 문서가 위치는 「매체에 맞는 합리적인 곳」("appear in a place that is reasonable to the medium")이면 된다고 해서, 작은 지도 귀퉁이에는 줄인 문구와 전체 목록으로 가는 길만 둔다.
- 링크는 좌표가 없는 고정 주소만 연다. OSM 이 권하는 「지도 오류 신고」 링크(<https://www.openstreetmap.org/fixthemap>, 좌표 없이)는 정보 화면에 둔다.
- Cesium 의 기본 출처 영역(credit container)에는 아무것도 싣지 않는다. 출처는 위 문구가 맡는다.

### Cesium ion 로고 [확정 — 띄우지 않는다]
CesiumJS 는 기본으로 화면 귀퉁이에 「Cesium ion」 로고(`Assets/Images/ion-credit.png`, cesium.com 링크)를 띄운다. 우리는 띄우지 않는다.
- 근거 1 — **로고 의무는 ion 을 쓸 때의 약관이다.** 로고 표시 의무는 Cesium 이용 약관(SaaS MLA) 2.2.3 「Attribution」에 있다("the "Cesium ion" logo must be prominently displayed on the main application window of Your Application"). 이 약관의 대상은 「Licensed Services」(1.10: Cesium ion SaaS, Cesium Global 3D Content 등)이고, 우리는 그것을 쓰지 않는다(ion 토큰 없음, ion·`cesium.com` 요청 0건 — T9 트래픽으로 확인). <https://cesium.com/legal/terms-of-service/>
- 근거 2 — **CesiumJS 라이선스는 로고를 요구하지 않는다.** CesiumJS 는 Apache-2.0 이다. 이 라이선스가 요구하는 것은 라이선스·고지문을 함께 배포하는 것이고, 6조는 오히려 상표 사용 권한을 주지 않는다. ion 을 쓰지 않으면서 ion 로고를 띄우면 쓰지 않는 서비스를 쓰는 것처럼 보인다. <https://github.com/CesiumGS/cesium/blob/main/LICENSE.md>
- 근거 3(보조) — Cesium 직원의 공식 포럼 답변(2022-05): "If you are not using Cesium ion services or datasets, or other data with attribution requirements … you may remove the attribution." 출처 표시가 필요한 OSM·지형 자료는 위 「출처 표시」대로 따로 보인다. <https://community.cesium.com/t/how-to-remove-the-logo/18654/5> (포럼 답변이라 근거 1·2 보다 약하다.)
- 방법: Viewer 를 만들기 **전에** `Cesium.CreditDisplay.cesiumCredit = undefined` 로 둔다(공개 속성, "Gets or sets the Cesium logo credit"). CesiumJS 소스(`CreditDisplay.js`)에서 이 값이 비어 있으면 로고 요소를 만들지 않아 `ion-credit.png` 를 읽지 않는다. 그래서 그 파일을 번들에서 뺀다. CSS 로 감추거나 내부 속성(`_creditContainer` 등)을 만지지 않는다(판이 바뀌면 깨진다). [T9 확인: `ion-credit.png` 요청이 없고 로고가 보이지 않는다]
- 판단이 바뀌는 조건: ion 자원(지형·이미지·3D 타일)을 하나라도 쓰게 되면 그때는 약관대로 로고를 보인다. 그때 위치는 같은 2.2.3 의 모바일 예외를 따른다 — 기본은 "the main application window" 에 잘 보이게지만, 모바일 앱은 "a splash screen, about page or other location where users would reasonably be expected to see it" 에 두어도 된다. 그래서 지도 귀퉁이 대신 정보 화면에 두는 길도 있다.

### 카메라 이동 — flyTo [확정]
- 하루를 열면 그날 선·점 전체를 감싸는 구로 `camera.flyToBoundingSphere`, 목록 항목을 누르면 그 지점으로 `camera.flyTo`.
- 이동 시간은 거리에 따라 가까우면 1~1.5초, 멀면 3~5초. 이동 중 최고 높이(`maximumHeight`) 제한은 실현성 시험의 표본이 적어 결론을 내지 못했다. 기본값으로 두고 T9 에서 본다.
- 🔴 **이동은 터치로 저절로 멈추지 않는다**(실현성 시험에서 확인). 지도 캔버스의 `pointerdown`·`touchstart` 에서 `camera.cancelFlight()` 를 직접 부른다. 사용자가 손대는 순간 이동이 멈추고 손 조작이 이긴다.
- 안드로이드 「애니메이션 제거」(접근성) 설정이 켜져 있으면 즉시 이동한다(이동 시간 0). 시험 페이지는 `prefers-reduced-motion` 으로 판단했다. WebView 에서 이 값이 설정을 따르지 않으면 앱이 `ValueAnimator.areAnimatorsEnabled()` 로 읽어 페이지에 넘긴다(T9).
- 이동 한 번에 OSM 타일을 약 60~110장 받는다(지나가는 화면의 타일 포함). 정책이 허용하는 것은 사람이 보는 화면에 필요한 타일과 "modest, short-range look-ahead typical of browsers" 다. 이동 중 지나가는 화면은 실제로 그려지는 화면이라 이 범위로 보지만, **한 번에 60~110장은 그 경계 가까이에 있다.** 그래서 T9 에서 원거리 이동의 장수를 재어 PR 에 적고, 많으면 flyTo 는 그대로 두고 이동 중에는 낮은 확대 수준만 받게 하거나(이동 중 타일 요청 줄이기) 이동 높이를 조정한다.
- 하루를 열 때의 `flyToBoundingSphere` 는 사용자가 누른 것이 아니라 앱이 저절로 하는 이동이다. 다만 사용자가 그날을 열었기 때문에 일어나고, 그날 화면을 보여 주려는 것이라 「사용자가 보려는 화면」으로 본다. 미리 받기(보이지 않을 지역을 받아 두기)는 아니다. 이 해석이 느슨하다는 점을 알고 있으므로, T9 에서 하루를 열 때의 이동이 받는 OSM 타일 장수도 따로 재어 PR 에 적는다. 많다고 판단되면 flyTo 는 그대로 두고 시작 위치·이동 높이(`maximumHeight`)를 조정해 지나가는 타일을 줄인다.

### 성능 (실현성 시험: 실기기 Android 12 의 Chrome)
- 아래 값은 **판정 기준이 아니라 기록 항목**이다. T9 는 실기기에서 같은 항목을 재어 PR 에 적고, 통과·실패는 그리기·동작 기준(0.1-plan.md T9 완료 기준)으로 가른다.
- 첫 프레임 약 0.6초. 캐시 없이 타일을 다 받기까지 약 12초, 캐시가 있으면 약 2.5초. 회전·기울기 평균 약 30fps — 부드럽지는 않지만 쓸 만하다.
- 소프트웨어 GPU 에뮬레이터에서도 열리지만 느리다(타일 받기 약 41초). 그래서 **그리기·성능 확인은 실기기**, 트래픽 확인은 에뮬레이터로 한다.
- WebGL 을 쓸 수 없는 기기에서는 지도 영역에 「이 기기에서는 지도를 그릴 수 없습니다」를 보이고 목록은 그대로 둔다.
- **T9 에뮬레이터 측정(소프트웨어 GPU — 그려지는지·요청 수만 본다, 성능은 실기기 몫):** 지역 하루를 처음 열 때(그날 위쪽에서 시작해 내려오는 `flyToBoundingSphere`) OSM 27장·지형 PNG 169장, 세계 시야에서 한 지점으로 원거리 `flyTo` 한 번에 OSM 38~46장·지형 PNG 172~211장(Cesium 메모리 캐시가 비어 있을 때, 페이지가 낸 요청 수 — 앱 디스크 캐시가 서버 헤더에 따라 일부를 대신한다). 정책이 경계로 본 60~110장 아래다. 지형 PNG 가 많은 것은 이음새용 이웃 타일 때문이다(위 「지형」) — 데이터 사용량이 문제가 되면 `globe.maximumScreenSpaceError` 를 올려 줄일 수 있다(실기기 확인 뒤 결정).

### 번들 (assets)
- **확정(T9, 판 1.147.0): `Cesium.js`(6.1MB), `Widgets/widgets.css`, `Assets/approximateTerrainHeights.json`, `Assets/IAU2006_XYS/IAU2006_XYS_18.json`, `LICENSE.md`** — 합계 약 6.3MB(압축 약 1.9MB). 각 파일의 SHA-256 은 `BUNDLE.md`. 지형 메시를 만드는 `Workers/` 는 필요 없었다 — 에뮬레이터에서 하루 화면 여러 날(전 세계 합성 경로·지역 경로·방문만 있는 날·경로 점 없는 날)을 돌려도 `WebViewAssetLoader` 의 404 가 0건이다. `Assets/Images/ion-credit.png` 는 `CreditDisplay.cesiumCredit = undefined` 로 읽히지 않아 뺐다(로고도 보이지 않는다).
- **지도의 시계는 2025-06-01 에 고정한다(`map.js`).** Cesium 은 시계가 가리키는 때의 `IAU2006_XYS` 파일을 읽어서, 오늘 시각을 쓰면 2026-12-22 부터 번들에 없는 `_19` 를 찾는다(404 로그). 이 지도는 시각에 따라 달라지는 표현(햇빛 조명·해·달·별·하늘·시간 애니메이션)을 쓰지 않으므로 고정해도 보이는 것이 같다. 그런 표현을 켜거나 판을 올리면 이 날짜를 다시 본다.
- 3D Tiles·glTF 는 쓰지 않으므로 그 디코더(Draco·KTX2 등)를 넣지 않는다.
- 판을 올리면 위 목록·404·트래픽·`LICENSE.md` 를 다시 확인한다.
  - **세는 법.** `WebViewAssetLoader.AssetsPathHandler` 는 assets 에서 못 연 경로를 태그 `WebViewAssetLoader`, 메시지 `Error opening asset path: <assets 안 경로>` 로 `Log.e` 에 남기고 빈 응답(404)을 돌려준다(androidx.webkit 1.18.0 의 클래스를 열어 확인). 그래서 **디버그 빌드**에서 `adb logcat -s WebViewAssetLoader:E` 로 이 줄을 세면 된다. 이 줄은 라이브러리가 남기는 것이고 assets 안 경로(예: `Workers/…`)만 담아 좌표·타일 주소(`/z/x/y`)·호스트 이름이 없으므로 인수 기준 11 의 검색과 겹치지 않는다. `Log.e` 라 R8 규칙(`Log.v/d/i` 제거)에 지워지지 않고 배포 빌드에도 남는데, 내용이 assets 경로뿐이라 그대로 둔다.
  - ion·`cesium.com` 요청은 이 로그가 아니라 트래픽 확인(0.1-plan.md 인수 기준 6-1)의 패킷 기록으로 센다. logcat 으로는 셀 수 없다 — WebView 의 네트워크 요청은 logcat 에 남지 않고, 페이지 CSP 가 막은 요청도 콘솔 메시지로만 나오는데 그 메시지는 logcat 에 넘기지 않는다(아래 「로그」).
- 앱 크기: assets 가 약 6.3MB 늘고 APK 안에서는 압축된다. ABI 와 무관하다(MapLibre 네이티브는 ABI 마다 10MB 안팎이었다).

### 로그 — 값·타일 주소를 남기지 않는다 [확정]
- WebView 의 콘솔 메시지는 따로 처리하지 않으면 logcat 에 찍힌다(네트워크 실패 메시지에는 타일 주소가 실릴 수 있다). `WebChromeClient.onConsoleMessage` 에서 `true` 를 돌려 logcat 으로 넘기지 않는다(디버그·배포 모두).
- 페이지 코드는 `console.*` 로 좌표·타일 주소를 찍지 않는다. 가로채기 코드도 주소를 로그에 남기지 않는다.
- 배포 빌드는 WebView 원격 디버깅을 켜지 않는다(`WebView.setWebContentsDebuggingEnabled` 를 배포 빌드에서 부르지 않는다).

### 타일 요청이 드러내는 것
타일 요청에는 좌표·장소 ID·기록 내용이 없다. 그러나 **타일 번호(z/x/y)가 곧 지도로 본 지역**이고, 하루 화면은 그날 다닌 곳을 보여 주므로 **사용자가 그날 있던 대략의 지역, 접속 IP, User-Agent(앱 이름·버전과 이 레포 주소)가 두 제공자에게 간다** — 배경은 OpenStreetMap(타일 서버와 그 CDN, 현재 Fastly), 지형은 AWS(Mapzen 지형 타일이 있는 S3). 이 사실을 README 「데이터 처리 방식」과 처리방침에 적고, 앱 안에서도 알린다.
- **처음 지도를 띄우기 전에 한 번 안내한다.** 사용자가 확인하기 전에는 WebView 를 만들지 않으므로 타일을 하나도 요청하지 않는다.
  - 안내의 버튼은 「지도 보기」와 「지도 없이 보기」 둘이다. 「지도 없이 보기」는 설정의 「지도 표시」를 끈 것과 같다. 다시 묻지 않는다. 나중에 설정에서 켜면 그때 안내를 한 번 더 보인다.
  - **안내는 짧게 쓴다(0.2 T6).** 첫 안내는 두 곳(OpenStreetMap, AWS), 지도로 본 지역, 접속 IP, 앱 이름이 간다는 것과 기록은 보내지 않는다는 것까지만 말한다. 타일 번호·앱 버전·소스 주소는 정보 화면의 「지도」와 README 가 말한다. 두 단추는 가장 큰 글꼴의 세로 화면에서도 스크롤해 닿아야 한다.
- 설정에 「지도 표시」 스위치를 둔다. 끄면 지도 영역(WebView) 자체를 만들지 않으며, **지도 관련 통신이 0이 된다.** 0.1 에는 지도 말고 통신이 없으므로 0.1 에서는 앱 통신 전체가 0이다. 스토어 등록 뒤 드라이브 백업을 넣으면 드라이브 통신이 따로 생긴다.

### 비행기 모드·오프라인
- 목록은 언제나 열린다(지도와 무관하게 로컬 DB 에서 읽는다).
- 배경·지형을 받지 못하면 지도 영역은 배경 없는 지구 위에 선·점만 그리고(지형은 평지) 「오프라인이라 지도 배경을 받지 못했습니다」를 보인다. 오류 대화상자를 띄우지 않는다. 오프라인 판단은 타일 요청 실패로 한다(연결 상태 API 를 쓰지 않는다, 11절 「권한」).
- 캐시에 아직 유효한 타일(서버 헤더가 허용한 기간 안)이 있으면 그것은 보일 수 있다. 오프라인을 위해 일부러 남겨 두지는 않는다.
- **리다이렉트(3xx)는 따라가지 않는다 [확정 — T9 검증 N2].** `TileProxy` 는 `instanceFollowRedirects = false` 로 받고, 3xx 가 오면 **명시적으로 502 로 답한다**(이전에는 `WebResourceResponse` 생성자가 3xx 를 거부해 던지는 예외가 우연히 502 가 됐다). 이유: 타일 서버의 정상 응답에는 리다이렉트가 없고, 따라가면 앱이 정한 헤더(User-Agent)를 들고 시험·정책이 확인하지 않은 호스트로 나가게 된다 — 허용 목록(`MapRequestPolicy`)이 막으려는 바로 그 일이다. `Location` 값은 읽지도 로그에 남기지도 않는다.
  - **「오프라인」 세기(연속 3번 못 받으면 오프라인)에는 3xx 를 넣지 않는다.** 서버가 답했으니 연결은 되는 것이고(HTTP 오류 429 등과 같은 처리), 「오프라인이라 지도 배경을 받지 못했습니다」는 거짓이 된다. 반대로 넣으면 한 호스트의 설정 오류가 연결 문제처럼 보인다. 이전 동작은 매번 「연결됨」을 먼저 기록한 뒤 예외로 「실패」를 기록해 연속 횟수가 1 을 넘지 못했으니, 실제로도 오프라인이 되지 않았다 — 이번에 그것을 의도로 못 박았다. 시험: `TileProxyRedirectTest`(서버 A 가 B 로 보내도 B 는 요청 0건. 3xx 는 300·301~308·399 를 모두 훑어 범위를 좁히면 잡고, 응답에 `Location` 이나 거기서 파생된 값이 어느 머리글 이름·값에도 없음을 단언한다).

### 타일 캐시 [확정]
- OSM 배경과 지형: 앱 HTTP 클라이언트의 디스크 캐시 하나(`HttpResponseCache`, 상한 100MB, `cache/map-tiles`). WebView 의 HTTP 캐시는 타일을 받지 않으므로 비어 있다. Cesium 의 메모리 캐시는 화면을 닫으면 사라진다.
- **미리 내려받기(오프라인 지역 팩)는 넣지 않는다**(위 「OSM 타일 정책 대응」).
- 캐시도 「본 지역」 기록이다. **「기기 안 데이터 전부 지우기」와 정보 화면의 「지도 캐시 지우기」는 두 캐시를 다 지운다**(앱 HTTP 캐시 닫고 삭제, `WebView.clearCache(true)`, `WebStorage.deleteAllData()`, 쿠키). 전부 지우기는 이어서 앱 캐시 폴더를 비운다. 지운 뒤 `run-as` 로 보면 앱 캐시 폴더는 비었고 앱 데이터 어디에도 두 제공자의 이름이 든 파일이 없다. `app_webview/` 에는 Chromium 이 스스로 쓰는 뼈대 파일(저널·LevelDB 로그 등, 타일 주소·좌표 없음)이 남는다 — 실행 중인 WebView 가 쥔 폴더라 지우지 않는다. 설정(「지도 표시」·안내 확인 여부)은 기록이 아니라서 지우지 않는다.

---

## 10. 의존성과 라이선스

레포는 MIT 다. 아래는 전부 MIT 와 함께 배포할 수 있는 허용형 라이선스다. Apache-2.0 라이브러리는 배포 때 라이선스 고지가 필요하다 → 0.3(스토어 등록) 전에 「오픈소스 라이선스」 화면을 만든다. 0.1 의 정보 화면에는 이 표의 목록을 그대로 보인다.

| 의존성 | 쓰임 | 라이선스 | 배포 포함 |
|---|---|---|---|
| Kotlin stdlib, kotlinx-coroutines | 언어·비동기 | Apache-2.0 | 예 |
| AndroidX core, activity-compose, lifecycle, navigation-compose | 앱 골격 | Apache-2.0 | 예 |
| Jetpack Compose (BOM), Material 3 | UI | Apache-2.0 | 예 |
| Room (runtime, ktx, compiler via KSP) | 로컬 DB | Apache-2.0 | 예(compiler 는 빌드 전용) |
| Moshi (core만, 리플렉션·codegen 없음), okio | JSON 스트리밍 | Apache-2.0 | 예 |
| CesiumJS 1.147.0 (앱 assets 에 넣음, 판 고정 — Gradle 의존성 아님) | 하루 화면 3D 지도(WebView 안) | Apache-2.0. 안에 묶인 제3자 코드는 CesiumJS `LICENSE.md` 의 허용형 라이선스들(MIT·BSD·Apache 등) | 예(assets) |
| AndroidX webkit (`androidx.webkit:webkit`) | `WebViewAssetLoader`(assets 페이지를 https 출처로 열기), `WebViewCompat` | Apache-2.0 | 예 |
| (데이터) OpenStreetMap 표준 타일 | 지도 배경 | ODbL | 지도 위에 출처 표시(9절) |
| (데이터) Mapzen terrain tiles(terrarium) | 지형 높이 | 출처별(USGS 공공 데이터 등, tilezen 출처 목록) | 지도 위 줄인 문구 + 정보 화면에 전체 목록(9절) |
| JUnit 4 | 단위 시험 | EPL-1.0 | 아니오(시험 전용) |
| Compose UI test (`ui-test-junit4`, 디버그 전용 `ui-test-manifest`) | 화면 시험(T8) — Robolectric 과 에뮬레이터에서 같은 소스로 | Apache-2.0 | 아니오(시험 전용. `ui-test-manifest` 는 디버그 빌드에만 들어가고 배포에는 안 들어간다) |
| AndroidX test (runner, ext-junit), Room testing | 계측 시험 | Apache-2.0 | 아니오(시험 전용) |
| Robolectric | Room(진짜 SQLite)을 JVM 에서 시험 — CI 가 합치기 DB 시험을 돌리려고 | MIT | 아니오(시험 전용) |

**넣지 않는 것 (차단 목록).** 아래 그룹이 배포 런타임 의존성에 하나라도 끼면 빌드를 실패시키는 검사를 둔다(직접 넣지 않아도 다른 라이브러리를 따라 들어올 수 있어서다).
- `com.google.firebase`, `com.google.android.gms`, `com.google.android.datatransport`, `com.crashlytics`, `io.sentry`, `com.bugsnag` 등 통계·오류 수집·광고
- GPL·LGPL·AGPL 라이선스 라이브러리

새 의존성을 넣을 때는 이 표에 한 줄을 더하는 것을 PR 조건으로 한다. 따라 들어오는 의존성도 같다(T9 에서 `:app:dependencies` 로 위 표와 대조한다). 앱 안 「오픈소스 고지」의 라이브러리 목록은 `app/src/main/res/raw/oss_libraries.txt` 한 곳이고, 릴리스 의존성과 어긋나면 `:app:checkLicenseNotices` 가 실패한다(따라 들어오는 guava `listenablefuture`·JSpecify·JetBrains annotations·kotlinx-serialization 도 목록에 있다).

**지도 엔진을 바꾸며 정리한 것(D7).**
- MapLibre Native 와 그를 따라 들어올 예정이던 `android-sdk-geojson`·`android-sdk-turf`·`maplibre-android-gestures`·OkHttp·Timber·AndroidX fragment 는 넣지 않는다. 지금 `main` 에는 아무것도 들어와 있지 않다(MapLibre 는 T9 에서 넣을 예정이었다).
- **OSM 타일 대리 요청에는 HTTP 라이브러리를 새로 넣지 않는다.** 플랫폼 `HttpURLConnection` 으로 충분하다. 하는 일이 본문 없는 `GET` 하나, User-Agent 지정, 받은 바이트를 WebView 에 그대로 넘기기뿐이고, 정책이 요구하는 캐시 헤더 존중과 조건부 요청은 플랫폼의 `android.net.http.HttpResponseCache`(디스크 캐시) 가 처리한다. 이 캐시는 설치하면 프로세스 전체의 `HttpURLConnection` 기본 캐시가 되므로, 스토어 등록 뒤 드라이브 통신을 넣을 때 그 요청이 이 캐시를 타지 않는지 확인한다.
- **assets 로 넣는 JS 는 Gradle 검사에 걸리지 않는다.** `checkDependencyDenylist` 는 Gradle 의존성만 본다. 그래서 CesiumJS 판을 올릴 때는 그 `LICENSE.md` 의 제3자 목록에 GPL 계열이 없는지 사람이 보고 PR 에 적는다(1.147.0 기준 없음 — `ThirdParty.json` 의 23개가 MIT·BSD-3-Clause·Apache-2.0·ISC). 오픈소스 라이선스 화면(0.3)에는 CesiumJS 의 `LICENSE.md` 를 통째로 싣는다.

---

## 11. 백업·로그·그 밖의 안전 설정

- **안드로이드 자동 백업은 끈다 [확정].** `android:allowBackup="false"`, `dataExtractionRules` 로 클라우드 백업·기기 간 이전을 모두 뺀다. 켜 두면 OS 가 앱 DB(좌표 포함)를 사용자 계정의 백업으로 올린다. 사용자 계정 안이긴 하지만 사용자가 열어 볼 수 없는 곳이라 「폰과 본인 드라이브의 보이는 폴더에만」이라는 약속과 어긋나고, 앱 데이터 백업 용량 한도(25MB)를 넘어 조용히 실패할 가능성도 크다. 우리 백업은 0.2 의 백업 파일 만들기·되살리기와 스토어 등록 뒤의 드라이브 올리기가 맡는다.
  - 둘 다 두는 까닭: Android 12(API 31) 이상을 대상으로 하면 `allowBackup="false"` 가 **기기 간 이전은 막지 않는다.** 기기 간 이전은 `dataExtractionRules` 의 `<device-transfer>` 로만 뺄 수 있다. API 30 이하 기기는 `allowBackup="false"` 가 둘 다 막는다.
  - `dataExtractionRules` 파일(`res/xml/data_extraction_rules.xml`)에는 `<cloud-backup>` 과 `<device-transfer>` 각각에 모든 domain(`root`, `file`, `database`, `sharedpref`, `external` 과 기기 보호 저장소의 `device_root`, `device_file`, `device_database`, `device_sharedpref`)을 `exclude` 로 적는다.
- **로그에 값을 남기지 않는다.** 좌표·장소 ID·시각을 `Log` 로 찍지 않는다. 배포 빌드는 R8 규칙으로 `Log.v/d/i` 호출을 지운다. 오류는 종류·JSON 경로·건수만 남긴다. 지도(WebView)의 콘솔 메시지는 9절 「로그」대로 logcat 에 넘기지 않는다.
  - 값이 담긴 객체(`Visit`·`Activity`·`PathPoint`·`ExportSummary`·`ImportResult` 등)는 `toString` 이 값·기간을 싣지 않는다. 그래서 무심코 `"$summary"` 를 찍어도 새지 않는다.
  - 지금 배포 소스에는 로그 호출이 **하나도 없다.** `ImportLogTest` 가 `:app`·`:core` 소스에 `Log.`·`println`·`printStackTrace` 등이 생기면 실패한다(허용 목록은 비어 있다 — 로그가 정말 필요해지면 이유와 함께 거기에 적는다). 가져오기를 돌려 로그 줄에 합성 좌표·장소 ID·시각이 없음도 본다(Robolectric `ShadowLog`).
  - **이 소스 검사는 글자로 훑는 방어선이지 파서가 아니다**(T7 검증 nit 1). 문자열 템플릿 `${…}` 안은 코드로 읽고(안에서 따옴표를 또 열어 뒤를 주석으로 가리는 우회를 막는다), `Log .d(`(점 앞 공백·줄바꿈)와 `Log::d` 도 잡는다. **한계:** 리플렉션·`Class.forName` 같은 간접 호출, 문자열을 이어 붙여 만든 이름, 새 로깅 라이브러리는 못 막는다(`import … as` 로 이름을 바꿔도 import 줄의 `android.util.Log` 는 잡힌다). **메서드 참조**(`::println`·`::print`), `Thread.dumpStack`, slf4j 같은 다른 로깅 라이브러리도 못 잡는다(T8 검증 nit #13-9 — 한계로 적어 둔다). 그런 것은 코드 검토가 막고, 실제로 값이 새는지는 `ShadowLog` 시험과 T10 의 `adb logcat` 검색이 마지막으로 본다.
- **평문 통신 금지** 설정(`usesCleartextTraffic=false`). 배포 빌드의 `network_security_config` 는 시스템 인증서만 믿는다. 디버그 빌드만 `debug-overrides` 로 사용자 인증서를 믿게 해 트래픽 확인 프록시를 쓸 수 있게 한다.
- **권한:** 병합된 manifest 의 권한은 **아래 둘 안에 있어야 한다**(`:app:checkPermissions` 의 허용 목록). 목록 밖의 권한이 하나라도 있으면 실패한다. 둘이 모두 있는지는 이 검사가 보지 않고, 지도를 넣는 T9 의 완료 기준에서 「정확히 이 둘」로 확인한다.

  | 권한 | 누가 넣나 | 성격 |
  |---|---|---|
  | `android.permission.INTERNET` | 우리(지도 타일) | 일반 권한 |
  | `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | AndroidX core | 앱 내부 전용 서명 권한 |

  - **`ACCESS_NETWORK_STATE` 는 허용 목록에서 뺀다(D7).** 이 권한은 MapLibre 가 연결 감지에 쓰려고 넣을 예정이었다. 지도 엔진이 WebView + CesiumJS 로 바뀌면서 넣는 의존성도 쓰는 코드도 없다.
    - `androidx.webkit`(1.18.0)의 AAR manifest 에는 권한도 `uses-feature` 도 없다(직접 열어 확인). 플랫폼 WebView 는 앱 manifest 에 아무것도 넣지 않는다.
    - 오프라인 판단은 타일 요청 실패로 한다(9절). 연결 상태 API(`ConnectivityManager`)를 쓰지 않는다.
    - WebView 안의 연결 변화 알림(Network Information API 등)은 이 권한이 없으면 꺼질 뿐 오류를 내지 않는다. 우리 페이지는 이것을 쓰지 않는다. [T9 확인: 권한 없이 지도가 정상으로 뜨고, 비행기 모드 전환에도 죽지 않는다]
    - CONTRIBUTING 의 목록은 이 결정과 함께 고쳤고, 코드의 허용 목록(`app/build.gradle.kts` 의 `allowedPermissions`)에서도 T9 PR 에서 뺐다. 앞으로 어떤 라이브러리가 이 권한을 끌고 오면 검사가 실패하고, 그때 넣을지 지울지를 따로 정한다.
  - **위치 둘과 Wi-Fi 상태 권한**(`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_WIFI_STATE`)은 `:app` 의 manifest 에서 `tools:node="remove"` 로 **명시해 지운다.** 처음에는 MapLibre 가 넣는 것을 막으려고 골격(T1)부터 두었다(D5). 지도 엔진이 바뀐 지금은 넣는 의존성이 없지만 줄은 그대로 둔다. 어떤 라이브러리를 넣든 위치 권한이 한 번도 병합 manifest 에 들어가지 않게 하는 안전망이다(없는 것을 지우는 줄은 해가 없고, 빌드 때 「지울 선언이 없다」는 경고만 나온다).

    ```xml
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" tools:node="remove" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" tools:node="remove" />
    <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" tools:node="remove" />
    ```
  - 그 밖의 권한, 특히 위치·사진·저장소·알림이 따라 들어오면 빌드 검사에서 실패시킨다. 같은 검사가 **`required="true"` 인 `uses-feature`**(예: Vulkan 필수)도 실패시킨다. Play 의 기기 필터가 조용히 바뀌는 것을 막으려는 것이다.
  - WebView·WebGL 을 쓰려고 `uses-feature`(예: `glEsVersion`)를 선언하지 않는다. WebGL 을 못 쓰는 기기는 지도 없이 목록만 보인다(9절).
- **WebView 설정 meta-data:** `<application>` 안에 `android.webkit.WebView.MetricsOptOut` = `true`, `android.webkit.WebView.EnableSafeBrowsing` = `false` 를 둔다(9절 「WebView 의 Google 통신」). 권한이 아니라 허용 목록 검사와는 따로, T9 완료 기준에서 병합 manifest 로 확인한다.

---

## 12. 버전 규칙

- `versionName = "major.minor.빌드번호"`, `versionCode = 빌드번호`.
- **빌드번호는 앱 전체에서 하나로 계속 늘어난다.** minor 가 바뀌어도 0 으로 돌리지 않는다. 예: `0.1.1` → `0.1.2` → `0.2.3`. Play 는 versionCode 가 늘기만 하면 되고, 이름만 보고도 몇 번째 빌드인지 안다.
- 값은 레포 루트 `version.properties`(major, minor, build) 한 곳에 둔다. `app/build.gradle.kts` 가 읽는다.
- 빌드번호는 시험자나 스토어에 **나가는 빌드마다** 1 올린다. 같은 번호로 다른 내용을 두 번 내보내지 않는다.
- 0.3 이 스토어 첫 등록이다(0.3 을 그대로 올린다).

---

## 13. 다국어 (i18n)

소유자 결정: **0.1 에서는 구조만 만든다. 번역은 1.0 뒤에 문구를 다듬은 다음 한다.** 이 절은 지금 무엇이 되어 있고, 번역을 더할 때 무엇을 하고, 무엇이 아직 정해지지 않았는지를 적는다.

### 지금(0.1, T9b)의 상태
- **문구는 한국어 하나다.** `app/src/main/res/values/strings.xml` 이 유일한 문구 파일이고 번역 파일(`values-xx/`)은 없다. 이 단계에서 번역 파일을 더하지 않는다.
- **화면에 나오는 문구는 전부 문자열 자원에서 온다.** 지도 출처 문구(`map_attribution_*`)와 정보 화면의 라이선스 목록 이름처럼 코드 상수에 있던 것도 자원으로 옮겼다. 고유명사·법적 문구는 `translatable="false"` 자원(예: `© OpenStreetMap contributors`, `Room`)이고, 지형 자료 출처 전문(`MapConfig.TERRAIN_ATTRIBUTIONS`)은 영어 원문 그대로 둔다(번역 대상이 아니다 — 9절 「출처 표시」).
- **지키는 장치: `HardcodedUiStringsTest`(JVM).** `Text("…")`·`contentDescription = "…"`(그리고 `stateDescription`·`label`·`placeholder`·`title`·`supportingText`, `actionLabel`, `Toast.makeText(…, "…", …)`, `showSnackbar("…")`·`showSnackbar(message = "…")`)의 리터럴에 한글·영문 글자가 있으면, 그리고 `ui/`·`map/`·`MainActivity.kt` 의 어떤 문자열 리터럴에든 한글이 있으면 실패한다. 템플릿·기호뿐인 리터럴(`"← "`, `"$a · $b"`, `"• $line"`)은 통과한다. **한계(거짓 음성):** 글자 훑기라 파서가 아니다 — `Text` 의 첫 인자가 아닌 리터럴, 변수에 담았다가 넘긴 영어 문구, `ui/`·`map/` 밖(`importer/`·`data/`)에서 만들어 화면에 낸 문구는 못 잡는다(영어 문구를 상수로 두지 않는 것은 코드 검토 몫이다). 자세한 한계는 시험 파일 머리말에 있다.
- **날짜·시각·요일·숫자는 기기 언어(locale)를 따른다**(`DisplayFormat`). 고정 패턴(`yyyy년 M월`)을 쓰지 않고 ICU 의 「뼈대(skeleton)」로 그 언어의 가장 알맞은 패턴을 얻는다. 언어는 화면 구성의 첫 언어(`resources.configuration.locales[0]`)라서, 나중에 앱별 언어(아래)를 켜면 그대로 따라간다.

  | 쓰는 곳 | 뼈대 | 한국어 | 영어(미국) |
  |---|---|---|---|
  | 홈·이력·가져오기의 날짜 | `yMMMMd` | 2026년 12월 3일 | December 3, 2026 |
  | 달력 제목 | `yMMMM` | 2026년 12월 | December 2026 |
  | 달력 칸의 읽기 설명 | `MMMMd` | 12월 3일 | December 3 |
  | 하루 화면 제목(날짜·요일) | `yMMMMEd` | 2026년 12월 3일 (목) | Thu, December 3, 2026 |
  | 달력 요일 머리줄 | `EEE` | 일 월 화 수 목 금 토 | Sun … Sat |
  | 다른 날의 시각 앞에 붙는 짧은 날짜 | `Md` | 12. 3. | 12/3 |
  | 시각 | `Hm`(24시간제)·`hm`(12시간제) | 09:00 · 오전 9:00 | 09:00 · 9:00 AM |

  - **한국어 표기는 T9b 이전과 같다**(연·월·일·요일 문구, 「일 월 화 수 목 금 토」). 의도해서 달라진 것은 둘이다. ① 짧은 날짜가 「12/3」에서 한국어의 일반 표기 「12. 3.」으로 바뀌었다. ② **시각의 12/24시간제는 폰 설정(`DateFormat.is24HourFormat`)을 따른다** — 예전에는 늘 24시간제였다. 폰이 12시간제면 한국어 화면에도 「오전 9:00」이 보인다. 폰 설정 → `displayStyle()` → 화면 문구의 연결은 `LocaleDisplayTest` 가 폰의 12/24시간제 설정을 바꿔 가며 본다(값이 `true` 로 박히면 실패).
  - **하루 화면 제목의 한국어는 ICU 에 맡기지 않고 직접 만든다**(`DisplayFormat.dayTitle`: 「날짜」 + 「 (요일)」). 실기기(안드로이드 16, API 36)의 ICU(CLDR 새 판)는 `yMMMMEd` 에 괄호 없는 「2026년 12월 3일 목」을 주는데(JVM 시험의 옛 ICU 만 「(목)」), 한국어 화면은 T9 의 「2026년 12월 3일 (목)」를 지킨다. 다른 언어는 ICU 패턴을 그대로 쓴다. 한국어의 나머지 표기(위 표)는 실기기 값과 같다 — **`DisplayFormatDeviceTest`(에뮬레이터)가 실기기 ICU 의 값을 못박는다**(API 수준마다 ICU 가 달라 다른 판 기기에서는 이 값이 달라질 수 있고, 그때는 값을 확인한 뒤 이 표와 함께 고친다). JVM 시험(`LocaleDisplayTest`)은 문자열 모양이 아니라 우리 코드의 규칙(언어 선택·달력 고정·12/24시간제 연결)을 보증한다.
  - **달력은 언제나 양력(그레고리력)이다.** 언어 태그의 `-u-ca-` 확장(`en-US-u-ca-islamic` → 「Jumada II 24, 1448 AH」, `ko-KR-u-ca-buddhist` → 「불기 2569년」)이나 언어의 기본 달력(태국어의 불기)을 ICU 가 따르면 양력 달력 격자·`yyyyMMdd` 날짜와 어긋난다. 그래서 `DisplayFormat` 은 패턴을 얻을 때 태그에서 `ca` 확장을 빼고, 서식 객체의 달력을 `GregorianCalendar` 로 못박는다(안드로이드 16 의 ICU 는 확장이 없으면 태국어·아랍어·페르시아어의 기본 달력도 이미 양력이라 효과를 내는 것은 확장 제거이고, 달력 못박기는 판이 달라져도 어긋나지 않게 하는 이중 방어다)(`DisplayFormatDeviceTest` 가 `-u-ca-islamic`·`-u-ca-buddhist`·`th-TH` 로 양력 연도를 확인한다). **숫자 체계(아랍·페르시아 숫자 등)는 일부러 건드리지 않는다** — 언어가 주는 대로 보인다(`ar-SA` 면 「٣ ديسمبر ٢٠٢٦」). 달력은 날짜 계산의 일관성 문제이고, 숫자 글자는 그 언어 사용자가 읽는 방식이라 구분했다. 숫자 체계도 못박아야 하면 소유자가 따로 정한다.
  - 기록의 시각은 여전히 **그 기록의 현지 오프셋**으로 보인다(7절). 바뀐 것은 글자 모양뿐이다.
  - 숫자(건수·거리)도 기기 언어의 구분 기호를 쓴다(`NumberFormat` 에 언어를 명시: 독일어면 `1.234`·`1,5 km`).
- **건수·시간은 `plurals`.** 셀 수 있는 이름 앞의 수(`방문 N건`, `N시간`, …)는 복수형 규칙이 언어마다 달라서 `plurals` 자원이다. 한국어는 `other` 하나뿐이다. 건수 셋을 한 줄로 잇는 문구(홈의 합계·하루 요약)는 건수마다 `plurals` 하나씩을 만들어 `counts_summary` 로 잇는다. 이 줄의 번호 붙은 인자(`%1$s`)는 번역 때 자리를 바꿀 수 있다.
- **아직 구조 밖에 있는 것:** `wipe_left_body`·`home_last_import`·`history_counts` 처럼 라벨 뒤에 수가 오는 문구는 하나의 문자열에 수 여럿이 들어 있다(라벨-값 꼴이라 복수형이 필요 없는 곳이 많다). 번역할 때 언어가 복수형을 요구하면 위처럼 쪼갠다. 앱 이름·스토어 설명·처리방침은 이 절의 범위 밖이다. 지도 페이지(`assets/map`)에는 화면 문구가 없다(문구는 모두 앱 화면 요소다).

### 번역 파일이 생기면 기본(`values/`)은 무엇인가 [제안 — 소유자 확인 대기]
안드로이드는 기기 언어의 폴더(`values-ja/` 등)가 없으면 `values/`(기본)로 돌아간다. 그래서 **번역을 더하는 때 `values/` 를 영어로 바꾸고, 한국어는 `values-ko/` 로 옮긴다**를 제안한다.
- 이유: 번역이 없는 언어(예: 일본어 폰)의 사용자가 한국어보다 영어를 읽을 가능성이 높다. 기본이 한국어면 지원하지 않는 모든 언어에서 한국어가 나온다.
- 반대 선택(`values/` 를 한국어로 유지하고 영어를 `values-en/` 에): 한국어가 원문이라 번역 누락 때 한국어로 보이므로 한국 사용자에게는 안전하지만, 위 이유로 그 밖의 언어 사용자에게는 나쁘다. 소유자가 한국어 사용자만 보고 있다면 이쪽도 맞다.
- 바꿀 때 할 일: ① 지금의 `values/strings.xml` 을 그대로 `values-ko/strings.xml` 로 복사한다 ② `values/` 를 영어로 번역한다 ③ `translatable="false"` 자원은 `values/` 에만 둔다 ④ **한국어 문구를 글자 그대로 단언하는 시험**(`ExportGuideUiTest` 의 메뉴 경로, `MapPanelUiTest` 의 출처 문구, `LocaleDisplayTest` 의 한국어 시험)이 영어 기본에서 깨지지 않게 로케일을 `ko` 로 고정한다 ⑤ 린트 `MissingTranslation` 을 오류로 올린다.

### 앱별 언어(`localeConfig`) — 나중에
- 1.0 까지는 넣지 않는다. 앱 언어는 폰의 시스템 언어를 따른다.
- 번역이 생기는 때(1.0 뒤)에: `res/xml/locales_config.xml`(지원 언어 목록)을 만들고 manifest `<application android:localeConfig="@xml/locales_config">` 로 건다. AGP 의 `androidResources { generateLocaleConfig = true }` 와 `res/resources.properties`(`unqualifiedResLocale=…` — 위 결정의 기본 언어)로 목록을 자원 폴더에서 만들 수 있다. 이러면 안드로이드 13(API 33) 이상에서는 시스템 설정의 「앱별 언어」 화면에서 이 앱의 언어를 따로 고를 수 있다.
- 안드로이드 12 이하에서 앱 안에서 언어를 고르게 하려면 AppCompat(`AppCompatActivity`·`AppCompatDelegate.setApplicationLocales`)가 필요한데, 지금 액티비티는 `ComponentActivity`(Compose)라 구조를 바꿔야 한다. 앱 안 언어 선택기는 소유자가 원할 때 따로 정한다.
- 확인할 것: 앱별 언어를 켜면 `Locale.getDefault()` 를 쓰는 곳(`count()` 의 기본 인자)이 그 언어를 따르는지. 날짜·거리 표기는 구성의 언어를 직접 읽으므로 따라간다.

### 번역할 때(1.0 뒤) 주의
- **문구를 다듬은 뒤에 번역한다.** 문구가 바뀌면 모든 언어 파일을 다시 고쳐야 한다.
- 번호 붙은 인자(`%1$s`)의 순서는 번역에서 바꿀 수 있다. 인자 수·종류는 바꾸지 않는다.
- **내보내기 안내의 메뉴 이름은 번역이 아니라 확인이다.** 사용자의 폰이 영어면 구글 메뉴 이름도 영어이므로(`Export Timeline data`), 각 언어의 실제 구글 메뉴 이름을 그 언어 폰에서 보고 적는다. 기계 번역으로 메뉴 이름을 만들지 않는다(확인하지 못한 메뉴 경로를 지어 적지 않는다는 원칙은 번역에서도 같다).
- 복수형은 언어의 규칙에 맞는 항목(`one`·`few`·`many` 등)을 더한다.
- 번역 파일이 생기면 「`values-xx/` 의 키가 기본과 같은가」를 보는 시험(JVM, 자원 파일 비교)을 더한다.

---

## 14. 저장 위치 제공자와 받은 파일함 (T9c)

구글 지도의 「타임라인 데이터 내보내기」는 시스템 저장 화면(`ACTION_CREATE_DOCUMENT`)을 띄운다. 앱은 그 화면의 **저장 위치 목록에 올라** 파일을 앱 전용 폴더(받은 파일함)로 곧바로 받고, 앱을 열면 가져오기 확인 화면으로 잇는다. 위치 권한도, 새 `uses-permission` 도 없다(제공자의 `android:permission` 은 `uses-permission` 이 아니다 — `checkPermissions` 변경 없음). 확인한 사실: 소유자의 폰에서 저장 위치 목록에 앱이 보였고, 저장 → 앱 열기 → 확인 화면 → 「가져오기」가 끝까지 됐고, **두 번째 내보내기부터는 저장 화면이 처음부터 이 앱의 위치에서 열렸다.** 옛 길(다운로드에 저장 → 파일 고르기)도 그대로 된다.

### 이름과 구성
- `HandprintDocumentsProvider`(`DocumentsProvider`, authority `${applicationId}.documents`) — 위치 하나(`inbox-root`)와 폴더 하나(`inbox`)만 있다. 위치 이름은 문자열 자원 `app_name`(지금 「심플 손자취」)이다. 스토어 이름도 같다. 바뀌면 자원 하나만 고치면 된다.
- `Inbox`(`noBackupFilesDir/inbox`): `<id>.part`(쓰는 중) → 쓰는 쪽이 닫으면 `<id>.ready`(같은 폴더 안 이름 바꿈, 원자적) → 앱이 확인 화면에 올림 → 끝나면 지움. 표시 이름은 다듬어 `<id>.name` 에만 둔다(경로에 쓰지 않는다).
- `MainActivity.offerInboxWhenIdle`: 화면이 보이는 동안 가져오기 입구가 한가해질 때마다 `.ready` 하나를 `ImportEntry.propose` 로 올린다. 백그라운드에서 화면을 띄우지 않는다(Android 10+ 가 막는다). 그래서 파일은 받아 두고 **앱이 열릴 때** 올린다.

### 왜 확인 화면을 남기나 (곧바로 가져오지 않는다)
- 저장 화면은 **다른 앱도 띄울 수 있다.** 곧바로 가져오면 「사용자가 위치 목록에서 이 앱을 고르기만 하면」 어떤 앱이든 가짜 기록을 넣을 수 있다. T8 의 외부 파일 확인(8절)이 막으려던 바로 그 길이라 같은 확인 단계를 거친다. 비용은 탭 한 번이다.
- 곧바로 백그라운드로 가져오면 결과를 사용자가 볼 길이 없다(알림은 Android 13+ `POST_NOTIFICATIONS` 권한이 필요하고 0.1 은 알림을 넣지 않는다).
- 확인 화면에서 취소하면 받은 파일은 지워진다.

### 밖에 보이는 것 (노출 범위)
- 보이는 것은 「받은 파일」 폴더 하나다. **폴더의 목록(`queryChildDocuments`)은 언제나 비어 있다** — 쓰는 중인 것도 받아 둔 것도 보이지 않는다. 이미 가져온 기록·원본 gzip 사본·DB·지도 캐시는 이 제공자에 닿는 길이 없다(제공자는 받은 파일함 폴더 밖을 열지 않는다).
- **읽기는 열어 주지 않는다.** `r` 만 요청하면 거절(`SecurityException`)하고, 쓰기 통로는 방금 만든 `.part` 하나에만 열린다. 다 쓰고 닫힌 파일은 다시 열 수 없다(`FileNotFoundException`). 즉 쓴 앱도, 저장 화면도 받은 파일을 읽어 갈 수 없다.
- **호출 권한.** manifest 의 `android:permission="android.permission.MANAGE_DOCUMENTS"`(서명 권한)라서 호출할 수 있는 것은 시스템 문서 화면과, 그것이 URI 권한을 넘겨준 쓰는 앱뿐이다. 셸의 `content query`·`content read` 도 거절된다(에뮬레이터 시험이 확인한다).
- **문서 ID 는 폴더(`inbox`)와 앱이 만든 소문자 16진 32자뿐이다**(앞 12자는 시각 — 받은 순서, 뒤 20자는 `SecureRandom`). `..`·`/`·`\`·대문자·다른 길이·경로는 모든 입구(`queryDocument`·`openDocument`·`deleteDocument`·`queryChildDocuments`·`createDocument` 의 부모)에서 `FileNotFoundException`. 사용자가 준 파일 이름은 경로에 쓰지 않는다.
- 위치에는 만들기(`FLAG_SUPPORTS_CREATE`)와 이 기기 안(`FLAG_LOCAL_ONLY`)만 광고한다. 검색·최근·`FLAG_SUPPORTS_IS_CHILD` 는 광고하지 않는다.

### 한도와 지우는 규칙
| 항목 | 값 | 어떻게 |
|---|---|---|
| 파일 크기 | 2GiB(`ImportLimits.MAX_BYTES`, 가져오기 상한과 같다) | 쓰는 동안 2초마다 점검해 넘으면 내용을 비우고(디스크 회수) 닫을 때 버린다. 닫을 때 한 번 더 확인한다. 2GiB 를 실제로 쓰는 시험을 에뮬레이터에서 돌렸다 |
| 받아 둘 수 있는 파일 | 4개(쓰는 중 + 기다리는 것) | 넘으면 `createDocument` 가 거절(구글 쪽에는 저장 실패로 보인다) |
| 쓰다 만 `.part` | 1시간 뒤 | 파일을 만들 때와 앱이 시작될 때 치운다. **열린 통로가 있는 것은 치우지 않는다.** |
| 열린 통로가 없는 `.part`(만들기만 하고 안 염·0 바이트로 닫음) | 자리가 모자랄 때 즉시 | 4개 상한을 이런 것이 쥐고 있지 못한다. 새로 만들 때 자리가 모자라면 **열린 통로가 없고 30초(유예)를 넘긴** `.part` 를 오래된 것부터 필요한 만큼만 치운다. 열린 통로가 있는 것(쓰다 멈춘 앱 포함)·`.ready`·방금 만든 것(30초 안)은 그대로 둔다 |
| 받는 도중 **우리 앱 프로세스**가 죽음 | 앱이 다시 시작될 때 | 아래 「프로세스가 죽은 경우」 |
| 쓰는 쪽이 오류로 닫음·도중에 죽음 | 즉시 | `ParcelFileDescriptor` 닫힘 신호(`closeWithError`·프로세스 사망)로 쓰다 만 파일을 지운다(에뮬레이터 시험이 두 경우를 본다) |
| 빈 파일(0 바이트) | 올리지 않는다 | `.ready` 로 올리지 않는다. 열린 통로가 없는 빈 `.part` 로 남겨 쓰는 앱이 곧 다시 열 수 있게 두되, 위 규칙대로 자리가 모자라면 치워진다(곧바로 지우면 「열었다 닫고 다시 여는」 앱이 실패한다) |
| 가져온 뒤 | 즉시 지움 | 성공·실패·취소·JSON 아님 모두. 보이지 않는 곳에 위치기록이 남지 않게 한다 |
| 확인 화면에서 취소 | 즉시 지움 | |
| 「전부 지우기」 | 받은 파일함도 비운다 | `DataWiper` 의 지우기 대상에 포함 |
| 가져오기를 기다리는 `.ready` | **기한 없음** | 사용자가 앱을 열 때까지 둔다(열면 하나씩 확인 화면에 오른다). 4개가 차면 새 저장이 거절된다. 기한을 둘지는 소유자가 정한다 |
| 로그 | 없음 | 호출 로그가 없고 예외 메시지에 이름·크기가 없다(`ImportLogTest`, 에뮬레이터 시험이 우리 프로세스의 logcat 을 본다) |
| 백업 | 빠진다 | `noBackupFilesDir` 라서 자동 백업·기기 간 이전에 안 들어간다(11절). `data_extraction_rules` 와 별개로 안전하다 |

### 다시 열기 경쟁 — 닫히는 순간에 끼어드는 열기 (후속 수정)
`openDocument` 가 「아직 `.part` 인가」를 확인하고 실제로 여는 사이에 다른 통로가 닫혀 `.part` 가 `.ready` 로 바뀌면, `MODE_CREATE` 가 켜진 `w`·`rw` 로 여는 쪽이 빈 `.part` 를 **새로 만들고**, 그 통로가 닫힐 때 `.ready` 를 덮어쓸 수 있었다. 「다 쓰고 닫힌 파일은 다시 열 수 없다」가 그 순간에는 거짓이었다.
- **확인·통로 세기·열기를 `Inbox.openStaged` 의 한 번의 잠금 안에서 한다.** 닫기(`writeClosed`)도 같은 잠금이라 둘 사이에 끼어들지 못한다: 먼저 확인한 쪽이 열리고(그 통로가 세어져 닫는 쪽은 「아직 열린 통로가 있다」로 남긴다), 닫는 쪽이 먼저면 확인이 실패한다.
- **열 때 `MODE_CREATE` 를 뺀다.** 어떤 이유로든 확인 뒤에 파일이 사라졌다면 빈 `.part` 가 생기는 대신 `FileNotFoundException` 이다(잠금과 별개의 두 번째 안전장치).
- 시험 훅 `Inbox.afterStagedCheck`(확인 직후에 불림, 운영 코드는 설정하지 않음)으로 이 순서를 결정적으로 만든다: 확인 직후 다른 스레드가 닫으려 하고, 잠금이 있으면 그 스레드가 막히고(`BLOCKED`) 열기가 성공해야 한다. 잠금을 빼면 닫기가 먼저 끝나 `.ready` 가 생긴 뒤에 열린다. 「확인 뒤 파일이 완성돼 버렸을 때 열기가 새 `.part` 를 만들지 않는다」는 JVM(Robolectric)의 가짜 열기가 만들기 비트와 상관없이 파일을 만들어 에뮬레이터 시험이 본다. JVM 은 실제로 여는 호출에 넘어간 비트에 `MODE_CREATE` 가 없는지를 본다(`HandprintDocumentsProvider.openFile` 을 시험이 감싼다).

### 프로세스가 죽은 경우 — 쓰는 앱은 성공, 우리는 닫힘을 못 받음 (후속 수정)
쓰는 앱이 받은 것은 우리 프로세스를 거치지 않는 **파일 통로 그 자체**다. 받는 도중 우리 앱 프로세스가 죽으면(메모리 부족·강제 종료·업데이트) 쓰는 앱은 오류 없이 끝까지 써서 성공으로 끝낼 수 있지만, 닫힘 신호를 받을 우리 쪽이 없어 `.part` 가 `.ready` 로 바뀌지 못하고 남는다. 그 내용이 온전한지도 알 수 없다.
- **처리: 앱이 시작될 때(`HandprintApp.tidyInbox` → `Inbox.discardInterrupted`) 열린 통로가 없고 이미 내용이 쓰인 `.part` 를 즉시 지운다.** 새 프로세스에는 이전 통로가 하나도 살아 있지 않으므로 그런 `.part` 는 모두 끊긴 것이다. 이 프로세스에서 이미 열린 통로가 있는 것은 건드리지 않는다(정리와 새 저장이 겹쳐도 안전하다). 같은 잠금 안에서 한다.
- **비어 있는 `.part`** 는 시작할 때 얼마나 오래됐든 지우지 않는다: 이전 프로세스가 만들어 주고 쓰는 앱이 아직 안 연 것일 수 있다. 특히 우리 프로세스가 죽은 뒤 쓰는 앱이 한참 뒤에 열면 그 열기가 우리를 새로 띄우고, 시작 정리가 `openDocument` 와 겹쳐 저장이 실패할 수 있다. 빈 것은 위 「자리가 모자랄 때」(30초 유예 뒤 밀어냄)와 1시간 규칙만 맡는다. 정리가 돌려주는 개수도 내용이 쓰였는데 끊긴 것만 센다.
- 끊긴 파일을 살려 `.ready` 로 올리지는 않는다: 온전한지 알 수 없고, 쓰던 앱이 아직 쓰는 중일 수도 있다. 쓰던 앱이 지워진 파일에 계속 써도 해롭지 않다(공간만 그 앱이 닫을 때까지 쓰인다).
- **사용자에게 알리기(제안만 — 이번에 넣지 않음).** 지금 사용자는 쓰는 앱(구글 지도)에서 「저장됨」을 보지만 받은 파일이 없다. `discardInterrupted` 가 지운 개수를 돌려주므로, 다음에 앱을 열 때 홈에 한 줄 안내(「이전에 저장하던 파일이 도중에 끊겨 받지 못했습니다. 내보내기를 다시 해 주세요」 — `strings.xml`)를 한 번 보이는 길이 있다. 알림은 `POST_NOTIFICATIONS` 권한이 필요해 쓰지 않는다. 안내를 넣을지는 소유자가 정한다.

### 「새 폴더」 단추를 가릴 수 있나 — 조사 결과: 못 가린다
저장 화면(DocumentsUI)이 이 위치 안에서 「새 폴더」를 보이는 것은 사용자가 누를 수 있게 둔 것이 아니라 **폴더가 만들기를 지원하기 때문이다.** 같은 신호(`Document.FLAG_DIR_SUPPORTS_CREATE`)가 「이 폴더에 파일을 저장할 수 있다」도 뜻해서, 단추를 가리면 저장 단추도 꺼진다.
- 에뮬레이터(API 36 의 시스템 저장 화면)에서 폴더의 `FLAG_DIR_SUPPORTS_CREATE` 를 뺀 판을 만들어 확인했다: **「새 폴더」 단추는 사라졌지만 「저장」 단추도 비활성이 됐다**(위치의 `FLAG_SUPPORTS_CREATE` 만으로는 저장이 안 된다).
- 위치(`Root.FLAG_SUPPORTS_CREATE`)와 폴더(`FLAG_DIR_SUPPORTS_CREATE`)를 따로 켜고 끄는 조합은 위 하나뿐이다. 폴더만 만들기를 막는 다른 신호는 없다(`Document.FLAG_*` 에 폴더 만들기만 따로 끄는 값이 없다).
- 그래서 **단추를 두고 만들기 요청을 정중히 거절한다**: 폴더 만들기(`createDocument` 의 MIME 이 `MIME_TYPE_DIR`)는 `FileNotFoundException` 이고, 저장 화면은 시스템 문구 「폴더를 만들지 못했습니다」(영어 「Failed to create folder」) 한 줄만 보이고 화면은 그대로다. 이상한 메시지·충돌·받은 파일함의 부스러기가 없다는 것을 에뮬레이터 시험(`theNewFolderButtonFailsPolitelyAndSavingStillWorks`)이 본다. 안내 화면(방법 1)에도 「새 폴더」는 이 앱에서 쓸 수 없다고 적었다.
- 거절하는 대신 「성공한 척」(같은 폴더를 돌려줌)하는 길은 쓰지 않는다. 사용자가 이름을 적은 폴더가 실제로는 없는데 만든 것처럼 보이면 오히려 혼란이다.

### 알려진 한계
- **다른 앱의 「파일 열기」 화면에도 이 위치가 (빈 채로) 보인다.** 위치 목록은 호출한 화면의 종류(저장·열기)를 알려 주지 않아 만들기 전용으로 숨길 수 없다. 에뮬레이터에서 확인: 열기 화면의 「다른 앱의 파일 찾아보기」 아래에 이 앱 이름으로 보인다. 열어 보면 비어 있다(목록이 언제나 빈다). 노출은 없다.
- 위치 이름은 앱 이름과 같다(자원). 구글 화면의 저장 위치 목록은 폰 제조사 화면마다 ☰ 메뉴 안에 있을 수 있다(안내 화면이 말한다).
- 저장 위치로 받은 파일은 앱이 열려 있을 때만 확인 화면에 오른다(백그라운드에서 화면을 띄울 수 없다).
- `closeWithError`·쓰는 앱 사망 경로는 JVM(Robolectric)에서는 시험하지 못한다(진짜 `ParcelFileDescriptor` 통신 채널이 필요하다). 에뮬레이터 시험이 맡는다.

### 시험
- JVM: `InboxTest`(상한·개수·ID·`.part` 정리·맡김·열기의 원자성·열린 통로 없는 `.part` 밀어내기·시작 때 끊긴 파일 치우기), `HandprintDocumentsProviderTest`(목록 비어 보임·ID·읽기·다시 열기·**닫히는 순간 끼어드는 열기**·방치된 문서 4개·manifest 권한), `InboxStartupSweepTest`(앱이 시작될 때의 정리), `InboxHandoffTest`(확인 화면 멈춤·가져온 뒤 지움·취소·JSON 아님·전부 지우기).
- 에뮬레이터: `InboxOpenRaceDeviceTest`(진짜 `ParcelFileDescriptor` 로 닫히는 순간 끼어드는 열기·`MODE_CREATE` 가 빈 `.part` 를 만들지 않음 — JVM 의 가짜는 `MODE_CREATE` 없이도 파일을 만들어 이 부분을 못 본다, UiAutomator 불필요), `SaveIntoAppDeviceTest` — 시험 APK 의 다른 프로세스(`WriterActivity`, 구글 지도 역할)가 시스템 저장 화면을 열고 UiAutomator 가 위치 고르기·저장·앱 열기·「가져오기」를 누른다. 취소·두 번째 저장 시 위치 기억·새 폴더·쓰기 오류(`closeWithError`)·쓰는 앱 사망(프로세스를 죽임)·셸 거절·우리 프로세스 logcat·(옵션 `-e heavy true`) 실제 2GiB 쓰기. 변이로 각 안전장치가 시험을 깨뜨리는 것을 확인했다(PR 본문 표). 돌리는 법:

  ```sh
  ANDROID_SERIAL=emulator-<포트> ./gradlew :app:connectedDebugAndroidTest     -Pandroid.testInstrumentationRunnerArguments.class=com.sgshs.simple.handprint.inbox.SaveIntoAppDeviceTest     [-Pandroid.testInstrumentationRunnerArguments.heavy=true]
  ```
  - 쓰는 앱(`WriterActivity`)은 **자바**다 — 별도 프로세스(`:writer`)는 앱의 Kotlin 표준 라이브러리를 싣지 않아 Kotlin 으로 쓰면 그 프로세스에서 죽는다. 계측 시험 코드는 앱의 uid 로 돌아 시험 APK 의 액티비티를 시작하려면 `exported` 여야 한다(시험 APK 에만 있다).
  - 시스템 저장 화면의 **자원 이름**(`container_save`·`roots_list`·`option_menu_create_dir`)과 앱 이름으로 찾고 화면 글자에는 기대지 않는다. 저장 화면이 아예 안 뜨면 실패한다(건너뛰지 않는다). 위치 목록 단추를 못 알아보면 건너뛰고 수동 확인으로 대신한다.
  - 한계: 구글 지도 자체가 아니라 시험 APK 의 쓰는 앱이다(같은 길 — 다른 패키지·다른 프로세스·URI 권한 — 이지만 구글 앱의 쓰는 방식이 `rw`·청크 크기 등에서 다를 수 있다). 실제 구글 지도로 하는 확인은 소유자의 폰이다.

---

## 15. 백업의 입구와 상태 (0.2 T5)

- **상태는 하나다**(`ImportUiState`). 가져오기·전부 지우기·백업 만들기·백업 파일 확인·미리 보기·되살리기가 한곳에 있어 서로 겹치지 않는다. 확인 화면과 「저장 전」은 아직 시작 전이라 새 파일이 들어오면 자리를 내준다(전부 지우기는 받지 않는다).
- **어느 쪽인지는 첫 바이트로 가른다.** `50 4B 03 04` 면 백업 확인, `{`·`[` 로 시작하면 타임라인이다. 밖에서 온 파일은 「열기」를 누르기 전에는 열지 않으므로 그때까지는 어느 쪽인지 모른다.
- **저장 주소의 지속 권한**은 저장 화면의 결과를 받은 자리에서 잡고 일이 끝나면 놓는다. 프로세스가 죽어 남은 것은 다음에 켤 때 놓는다(이 앱은 지속 권한을 여기에만 쓴다).
- **응답 없는 제공자**: 파일 열기·백업·확인은 「취소하는 중」일 때만 화면을 떠날 수 있다. 일은 계속 「하나」를 쥐고, 홈이 알린다.
- **마지막 백업**의 상태는 `meta` 의 두 값으로만 안다: `lastBackupAt`(그 파일을 만든 때)과 `backupLacksRecords`. **시각을 견주지 않는다** — 가져오기 이력의 끝난 시각과 견주면 폰 시계를 되돌렸을 때 백업에 없는 기록이 있는데 「최신」이 되고, 전부 지우기의 경고도 빠진다(DB 스키마는 그대로).
  - `backupLacksRecords` 는 `0`(파일이 폰의 기록을 모두 담고 있다)일 때만 「최신」이다. **값이 없으면 모르는 것이라 「뒤에 새 기록」** 이다: 시각을 견주던 개발판의 DB 는 다음 백업이 값을 적는다.
  - 가져오기가 기록을 새로 넣거나 바꾸면 **같은 트랜잭션에서** `1`. 새로 0·바뀜 0 이면 그대로다. 되돌아가면 표시도 되돌아간다.
  - 백업을 확인까지 마치면 `0`. 읽은 뒤에 기록이 바뀌는 길은 없다(입구가 한 번에 하나만 받는다).
  - 되살리기: 파일이 폰의 기록을 모두 담고 있고 알던 마지막 백업보다 오래되지 않았으면 그 파일이 마지막 백업이고 `0`. 그렇지 않은데 기록이 늘었으면 `1`. 늘어난 것이 없으면 아무것도 바꾸지 않는다.
  - 장소 이름(0.3)도 잃으면 안 되는 기록이다. 붙이기·고치기·지우기는 **같은 트랜잭션에서** `1`, 같은 이름을 다시 저장하면 아무것도 쓰지 않는다. 이름 저장은 `ImportEntry` 를 거쳐 다른 일과 겹치지 않는다(백업이 읽는 중에 이름이 바뀌면 `0` 이 거짓이 된다).
  - 다시 가져온 파일에서 장소 ID 가 바뀌면 이름은 옛 ID 에 남고, 옛 ID 를 가리키는 방문이 없으면 화면에는 나오지 않는다(알려진 한계. 이름은 DB 와 백업에 남는다). 새 ID 로 옮겨 붙이는 것은 뒤에 정한다.
  - `LastBackupFuzzTest` 가 시계를 되돌리는 경우까지 무작위 순서(이름 바꾸기 포함)를 백업 파일의 내용과 대조한다.
- **디스크가 가득 참**: SQLite 는 `SQLITE_FULL` 뒤 스스로 되돌리고, 이어진 `endTransaction` 의 오류가 원래 예외를 덮는다. 가져오기·되살리기의 트랜잭션은 안에서 난 첫 예외를 그대로 던져(`runInTransactionKeepingCause`) 「공간이 모자람」을 말한다.
  - 이 앱이 쓰는 파일(원본 사본, 되살리기의 임시 사본)이 `ENOSPC` 로 실패한 것도 같다(`NoSpace.kt`). 빈 공간이 0 이면 폴더부터 못 만들어 `ENOENT` 로 보이므로 남은 공간이 16MiB 아래인지도 본다. **고른 파일을 읽다 난 오류에는 이 판정을 쓰지 않는다.**

## 결정 기록

| 번호 | 항목 | 결정 |
|---|---|---|
| D1 | 실제 내보내기 파일로 하는 시험 위치 | 개발 PC 에서 `:core` 로만(힙 상한, 건수만 출력). 시험 VM 은 실제 파일과 비슷한 규모(100MB 이상)의 합성 파일. 마지막 확인은 그 파일을 만든 폰에서 앱으로 직접 가져오기. [0.1-plan.md](0.1-plan.md) 「실제 파일 시험」 |
| D2 | `applicationId` | `com.sgshs.simple.handprint` (2절) |
| D3 | 0.1 에 지도 | 넣는다(9절). 처음 안인 「MapLibre + 키 없는 무료 벡터 타일」은 D7 로 바뀌었다 |
| D4 | 안드로이드 자동 백업 | 끈다(11절) |
| D5 | MapLibre 아티팩트와 권한 | ~~`android-sdk-opengl`(Vulkan 필수 아님)~~ — D7 로 MapLibre 를 쓰지 않아 아티팩트 결정은 효력이 없다. 위치 둘·Wi-Fi 상태 권한을 `tools:node="remove"` 로 지우는 줄은 남긴다(11절) |
| D6 | 합치기 키의 빈틈 | 경로 점 키 = (시각, 좌표). 한 파일 안 키 겹침은 먼저 나온 것을 쓰고 「파일 내 중복」·「키 충돌」로 센다. `hierarchyLevel` 없는 방문은 `-1` 로 넣는다(6절) |
| D7 | 지도 엔진: MapLibre Native → CesiumJS(WebView) | 하루 지도는 **앱 안 WebView + CesiumJS**(assets 에 넣음, 실행 중 CDN 로드 없음, Cesium ion 토큰 없음) + 지형 Mapzen terrarium 타일(AWS S3) + 배경 OSM 래스터 타일(`tile.openstreetmap.org`). 이유: MapLibre Native Android 는 3D 지형을 그리지 못한다(스타일 명세 `terrain` 지원 표에서 Android ❌, maplibre-native #252). 함께 정한 것: OSM 요청은 앱이 가로채 앱 User-Agent 로 받는다, ion 로고는 띄우지 않는다, 권한 허용 목록에서 `ACCESS_NETWORK_STATE` 를 뺀다, OSM 사용량 제한은 막히면 그때 정한다(9절·10절·11절) |
| D8 | 다국어(i18n) | **0.1 은 구조만, 번역은 1.0 뒤에 문구를 다듬은 다음.** 화면 문구는 전부 문자열 자원(`HardcodedUiStringsTest` 가 지킴), 날짜·시각·숫자는 기기 언어를 따름, 건수·시간은 plurals. 번역 파일이 생길 때 `values/` 기본을 영어로 하자는 제안은 소유자 확인 대기, 앱별 언어(`localeConfig`)는 그때 같이(13절) |
| D9 | 내보내기 안내 | **글로만 안내한다**(구글 화면 캡처·로고 없음). 확인된 메뉴 길 둘(A: 위치 → 위치 서비스 → 타임라인, B: 위치 정보 → 맨 아래 타임라인)과 「메뉴 이름은 폰·판마다 다를 수 있음」을 적고, 확인하지 못한 설정(자동 삭제·구글 백업)의 메뉴 경로는 지어 적지 않는다. 「위치 설정 열기」는 `ACTION_LOCATION_SOURCE_SETTINGS` → `ACTION_SETTINGS` → 안내 문구 순이고 구글 앱 내부 화면으로 가는 비공식 인텐트·권한은 쓰지 않는다(0.1-plan.md T9b) |
| D10 | 저장 위치 제공자 | 구글 내보내기의 저장 화면에서 이 앱을 저장 위치로 고르면 앱 전용 받은 파일함(`noBackupFilesDir/inbox`)에 받고, **앱을 열면 확인 화면에서 멈춘다**(곧바로 가져오지 않는다 — 저장 화면은 다른 앱도 띄울 수 있다). 목록은 언제나 비고 읽기는 거절, `MANAGE_DOCUMENTS`, 2GiB·4개, 가져온 뒤 지움. 「새 폴더」 단추는 가릴 수 없어 정중히 거절(14절) |
