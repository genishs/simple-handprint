# 기술 결정 기록

0.1 착수 전에 정한 기술 선택과 근거다. 구현 순서·인수 기준·시험은 [0.1-plan.md](0.1-plan.md) 에 있다.

표기: **[확정]** 이 문서로 정함 / **[결정 대기]** 레포 소유자의 결정이 필요함 / **[착수 때 확인]** 구현 첫 작업에서 실측해 고침 / **[후속]** 0.1 안에서 따로 PR 로 다룸.

버전 표기는 `major.minor.빌드번호` 를 쓴다. 0.1 부터 시작하고 0.5 가 스토어 등록이다.

---

## 1. 지켜야 할 약속 (설계 제약)

기술 선택은 전부 아래 약속을 깨지 않는 쪽으로 했다. README 의 「데이터 처리 방식」과 같은 내용이다.

1. 위치 권한을 쓰지 않는다. 앱이 스스로 위치를 기록하지 않는다.
2. 서버가 없다. 통계·오류 수집 도구를 넣지 않는다.
3. 좌표를 밖으로 보내는 호출은 없다. 예외는 지도 타일 요청 하나다(9절). 타일 요청에는 좌표·장소 ID 가 실리지 않지만, 타일 번호로 **사용자가 지도로 본 지역**이 타일 제공자(와 그 CDN)에게 드러난다.
4. 드라이브는 `drive.file`(앱이 만든 파일만) 범위만 쓴다. 이메일·프로필 범위는 요청하지 않는다. 드라이브 연동은 0.2 부터다.
5. 저장은 평문이다(사용자가 PC 에서도 열 수 있어야 한다).
6. 공유 기능은 없다. 다만 나중에 붙일 수 있게 데이터 구조에 자리만 둔다(5절).

**0.1 에서 앱이 쓰려고 넣는 권한은 `INTERNET` 하나다.** 하루 화면의 지도 타일을 받는 데만 쓴다(9절). 병합된 manifest 에는 이것 말고 라이브러리가 넣는 예외 둘이 더 남는다. 무엇이 남고 무엇을 지우는지는 11절 「권한」이 정본이다. 「통신은 지도 타일 요청뿐이고, 좌표·장소 ID 는 어디에도 나가지 않는다」를 인수 기준으로 두고 에뮬레이터에서 트래픽을 받아 확인한다(0.1-plan.md 인수 기준 6·6-1). 드라이브 통신은 0.2 에서 들어온다.

---

## 2. 언어·UI·SDK·빌드 도구

| 항목 | 선택 | 근거 |
|---|---|---|
| 언어 | Kotlin | 안드로이드 표준. 파서·합치기를 순수 JVM 모듈로 떼어 SDK 없이 시험할 수 있다. |
| UI | Jetpack Compose + Material 3, 단일 Activity, Navigation Compose | 같은 개발자의 다른 앱들과 같은 구성이라 빌드 설정과 경험을 그대로 쓴다. |
| minSdk | **26** (Android 8.0) **[확정]** | `java.time` 을 바로 쓸 수 있고(시간대 처리에 필요), SAF·공유 시트가 다 된다. 다른 앱들과 같다. 26 미만 점유율은 무시할 만하다. MapLibre(9절)의 minSdk 는 23 이라 걸리지 않는다. |
| compileSdk / targetSdk | **36** **[확정]** | 스토어 등록(0.5) 때 Play 가 요구하는 대상 API 를 맞춘다. 시험 VM 의 SDK 와 에뮬레이터 이미지가 API 36 이다(0.1-plan.md 「시험 환경」). 34 로 내리지는 않는다(0.5 에서 다시 올려야 한다). |
| applicationId | `com.sgshs.simple.handprint` **[확정]** | 같은 개발자의 다른 앱과 같은 규칙. 스토어 등록 뒤에는 바꿀 수 없다. `namespace` 도 같다. |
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

JSON 라이브러리는 **Moshi 하나만** 쓴다. 0.2 에서 드라이브에 올릴 정리본·manifest 도 Moshi `JsonWriter` 로 쓴다.

### 파서 규칙
- **너그럽게 읽는다.** 모르는 키는 `skipValue()` 로 건너뛴다. 모르는 구간 종류는 세기만 하고 건너뛴다. 필수 필드가 빠진 구간 하나는 건너뛰고 센다. 파일 전체를 실패시키지 않는다. 무엇이 필수인지는 6절 「필수 필드」에 있다.
- **JSON 문법이 깨졌으면 전체를 실패시킨다.** 이때 기록 테이블은 손대지 않는다(가져오기는 한 트랜잭션, 6절).
- `rawSignals`·`userLocationProfile` 은 **읽지 않고 건너뛴다.** `rawSignals` 에는 주변 Wi-Fi 기기 식별자 같은 값이 들어 있다. 앱이 이런 값을 만지지 않게 하려고 아예 해석하지 않는다.
- `timelineMemory`(여행 요약)는 0.1 에서 세기만 한다.
- **오류 메시지에 값을 싣지 않는다.** 라이브러리 예외를 그대로 보여 주거나 로그에 남기지 않는다. 우리 오류 타입으로 감싸 JSON 경로(`$.semanticSegments[123].visit`)와 바이트 위치만 남긴다. 라이브러리 메시지에 문제가 된 값이 섞일 수 있어서다.
- 진행률은 입력 스트림이 읽은 바이트 수 ÷ 파일 크기로 낸다. 크기를 모르면 진행률 대신 처리한 구간 수를 보여 준다.
- **알려진 한계(메모리):** 문자열 길이 상한(원문 4096바이트)과 구간당 점 상한은 **우리가 읽는 필드**에만 닿는다. 모르는 필드를 건너뛰는 Moshi `skipValue()` 는 값 하나(거대한 문자열)·키 이름·숫자 토큰을 통째로 버퍼에 올리므로, 힙이 좁을 때 그런 값이 100MB 급이면 OutOfMemoryError 가 난다(`:core:largeFileTest` 의 힙 64MB 기준). 확인한 파일 구조(4절)에는 그런 값이 없어 받아들인다. 가져오기에서 메모리 부족은 「실패(그 밖의 오류)」로 끝나고 기록 테이블은 되돌아간다(8절).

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
- 구간은 시작 순간 순으로 정렬돼 있다(역전 0). 경로 점도 구간 안에서 정렬돼 있고 모두 구간 시간 안에 있다. 정렬은 관찰일 뿐이라 **파서는 정렬을 가정하지 않는다**(가정하는 곳은 7절의 경로 시간대 상속뿐이고, 거기도 대체값이 있다).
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
- 순간은 UTC 밀리초(`Long`). 현지 오프셋은 분 단위 `Int`. 현지 날짜는 `yyyyMMdd` 정수로 **가져올 때 계산해 저장**한다.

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
- **DB 버전 1 은 첫 출시(0.5) 전까지 스키마를 고칠 수 있다**(기기에 남은 옛 DB 가 없다고 본다). 고치면 `app/schemas/…/1.json` 도 함께 고쳐 커밋한다.
- **버전 2 부터는 파괴적 폴백을 금지한다.** `fallbackToDestructiveMigration*` 를 쓰지 않는다 — 쓰면 사용자의 백업 원본이 조용히 지워진다(이 앱의 존재 이유를 깬다). 스키마를 바꾸는 PR 은 `Migration` 과 그 시험을 함께 낸다.
- 마이그레이션 시험: `MigrationTestHelper`(계측 시험). 스키마 JSON 은 `app/build.gradle.kts` 가 test·androidTest 의 assets 에 연결해 둔다(`app/schemas`). 버전 2 를 만드는 PR 이 첫 마이그레이션 시험을 쓴다(데이터가 든 v1 DB 를 만들어 v2 로 올리고 건수·값·id 가 그대로인지 본다).

### 나중을 위한 자리 (공유 대비 필드)

| 필드 | 0.1 에서 | 비고 |
|---|---|---|
| `id` (UUID v7) | `place`·`visit`·`activity`·`import_record` | **한 번 정하면 바뀌지 않는다.** 다시 가져와 값이 갱신돼도 id 는 그대로다(6절). 나중에 스토리가 `visitId` 로 가리키기 때문이다. |
| `ownerId` | `meta` 에 하나 | 설치 때 만든 UUID v7. 이메일과 무관. 0.2 에서 드라이브 manifest 에 써서 새 폰에서도 같게 한다. 행마다 두지 않는다. |
| `visibility` | `visit`·`activity`, 항상 `private` | 다른 값을 읽어도 비공개로 취급한다. |
| `locationPrecision` | `visit`·`activity`, 항상 `exact` | 나중 값: `dong`, `sigungu`, `hidden`. |
| blur(`sigunguCode`, `dongCode`, `boundaryVersion`) | `place`·`visit`, 0.1 은 NULL | 행정구역 경계 자료를 넣는 버전(색칠 지도)에서 **가져올 때 계산해 저장**한다. NULL 인 옛 행은 그때 한 번 채운다. |
| `isSensitive` | `place`, 0.1 은 0 | 집·회사 추정은 나중 버전. |
| `exifGpsStripped`, `hasOriginal`, `contentHash` | 0.1 에 테이블 없음 | 사진 기능을 넣는 버전에서 `photo` 테이블과 함께 만든다. 쓰지 않는 테이블을 미리 만들면 마이그레이션만 늘어서다. 필드 이름과 뜻은 여기서 고정한다. |
| `schemaVersion` | Room DB 버전 = 1 | 드라이브에 올리는 파일(0.2~)에는 파일마다 정수 `schemaVersion` 을 넣는다. |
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
- 경로 점 키에 **좌표를 넣는다.** 점 시각이 분 단위라(4절) 시각 하나로는 같은 분의 서로 다른 점이 한 줄로 합쳐져 경로가 조용히 사라진다. 경로 점은 시각·좌표가 곧 내용이라, 키가 같으면 같은 점이다. 그래서 경로 점에는 「키는 같고 값이 다르다」가 사실상 없다(남는 값은 물려받은 오프셋과 그로 정한 현지 날짜뿐이다).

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
- **한 파일 가져오기 = 한 트랜잭션.** 중간에 실패·취소·앱 종료가 나면 통째로 되돌아간다. 반쯤 들어간 상태가 없으니 「다시 가져오기」만 하면 된다. 쓰기는 500건씩 묶어 넣는다. 커다란 트랜잭션이 문제를 일으키면(측정으로 확인), 임시 테이블에 넣고 마지막에 합치는 방식으로 바꾼다. **T6 측정(합성 150MB, 에뮬레이터)에서는 문제가 없어 이 방식을 쓰지 않는다**(0.1-plan.md T6 의 측정표). 트랜잭션이 커밋될 때까지 WAL 이 DB 크기만큼 자라므로, 가져오기가 커밋된 뒤 `wal_checkpoint(TRUNCATE)` 로 WAL 을 비운다.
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
- **경로 점의 오프셋:** `timelinePath` 에는 필드가 없다. 스트림에서 **바로 앞에 나온 오프셋 필드 있는 구간의 값**을 물려받는다(구간이 시간순일 때 맞다). 그 구간에 시작·끝 오프셋 필드가 둘 다 있고 다르면 **끝 쪽을 물려받는다**(그 뒤로 이어지는 점은 가장 최근 상태의 시간대에 있다). 끝 필드만 없으면 시작 쪽이다. 앞에 그런 구간이 없으면 점 문자열의 오프셋을 쓴다. 이렇게 해야 다른 시간대에서 찍힌 경로가 엉뚱한 날짜로 가지 않는다.
- **현지 날짜:** 순간 + 현지 오프셋의 날짜. 시작·끝 각각 계산해 저장한다.
- **날짜별 보기:** D 일 화면에는 `startLocalDate ≤ D ≤ endLocalDate` 인 방문·이동을 모두 보인다. 자정을 넘기는 구간은 양쪽 날에 다 나온다.
- **표시 시각:** 그 기록의 현지 시각으로 보인다(구글 타임라인과 같다). 폰의 현재 시간대로 바꾸지 않는다. 오프셋이 폰과 다른 기록에는 `UTC+9` 처럼 작게 붙인다.
- **해석 속도:** 오래 쓴 계정이면 시각 문자열을 아주 많이 해석한다. 29자 고정 꼴은 직접 자릿수를 읽는 빠른 경로로, 그 밖의 꼴은 `java.time.OffsetDateTime.parse` 로 처리한다. 두 경로가 같은 결과를 내는지 단위 시험으로 대조한다. 빠른 경로는 측정해서 느릴 때만 넣어도 된다.

---

## 8. 가져오기 경로

| 경로 | 0.1 | 방식 |
|---|---|---|
| 앱 안에서 파일 고르기 | **넣음** | `ACTION_OPEN_DOCUMENT`(SAF). 권한 불필요. MIME 은 `application/json`·`application/octet-stream`·`text/plain` 을 함께 받는다(파일 앱마다 다르게 붙인다). |
| 공유 시트로 받기 / 다른 앱으로 열기 | **넣음** | `ACTION_SEND`·`ACTION_VIEW` 인텐트 필터, 같은 MIME. 받은 URI 는 그 자리에서 한 번만 읽는다. |
| 보관 폴더 자동 감지 | **0.2 이후 [확정]** | 아래 |

**자동 감지를 0.2 로 미루는 이유.**
- 감지한 뒤 할 일이 0.1 에는 없다. 자동 감지의 값어치는 「내보내기만 하면 드라이브 올리기까지 알아서 끝난다」에 있는데, 드라이브 올리기가 0.2 다. 0.1 에서는 사용자가 앱을 열어야 볼 수 있으니, 파일 고르기와 공유로 충분하다.
- 붙는 일이 많다. 폴더 권한(`ACTION_OPEN_DOCUMENT_TREE` + 지속 권한), 주기적 확인(WorkManager), 새 파일 판정, 권한이 풀렸을 때 처리가 따라온다.
- 전제가 아직 확인되지 않았다. 내보내기 저장 위치를 기억하는지는 실기기로 확인할 항목이다.
- MIME 이 무엇으로 오는지도 실기기에서 확인한다. 위 세 가지에 없는 MIME 이면 필터에 더한다. `*/*` 로 받으면 모든 파일 공유 화면에 앱이 끼어들어서 기본으로는 쓰지 않는다.

**한 번 읽어 네 가지를 한다.** 입력 스트림을 SHA-256 계산 → 읽은 바이트 세기 → gzip 사본 쓰기 → 파서 순으로 겹쳐 한 번만 읽는다.
- 해시: 해시는 파일을 다 읽어야 나오므로 가져오기 전에 묻지 않는다. 같은 해시의 DONE 기록이 이미 있으면 **결과 화면에** 「이미 가져온 적 있는 파일입니다」를 함께 보인다. 합치기는 그대로 탄다(건수 불변이 합치기로 보장돼야 한다. 해시로 건너뛰어 숨기지 않는다).
- gzip 원본 사본: 앱 전용 저장소에 최근 3개까지 둔다. 파서를 고친 뒤 다시 읽거나, 0.2 에서 드라이브에 올릴 원본이 된다. 읽는 동안에는 임시 이름으로 쓰고, **트랜잭션이 커밋된 뒤에만** 사본 이름으로 바꾼다. 실패·취소면 임시 파일을 지운다. 앱이 죽어 남은 임시 파일은 다음 실행 때 지운다.

**구현(T6, `:app` 의 `importer` 패키지).**
- `ImportRunner.start(ImportSource)` → `ImportJob`(진행률 `StateFlow`·취소·결과 `Deferred`). 결과는 예외가 아니라 값이다: `Done`(건수·SHA-256·같은 해시 여부·직전 가져오기의 기간·사본 이름) / `UnsupportedFormat` / `Failed`(종류와 값 없는 위치) / `Cancelled`. 한 번에 하나만 돈다.
- 한 번 읽는 길: `TeeInputStream`(해시·바이트 세기·gzip 사본 쓰기)을 파서가 읽는다. 파서가 문서 끝에서 멈추고 남긴 뒷부분은 해시·사본에 넣으려고 끝까지 읽는다.
- **`import_record` 는 DONE 이면 합치기와 같은 트랜잭션 안에서** 쓰고(데이터와 기록이 함께 들어가거나 함께 없다), FAILED·CANCELLED·미지원 형식은 되돌린 **뒤에 따로** 쓴다. 지원하지 않는 형식(옛 Takeout·아이폰·알 수 없음)은 파서가 알아본 즉시 멈추고 아무것도 합치지 않으며 사본도 남기지 않는다. 기록은 FAILED + `formatKind` 로 남긴다(별도 상태를 늘리지 않았다).
- **「같은 파일」 판정은 DONE 기록의 SHA-256 으로만** 한다. 실패·취소·미지원은 해시를 계산하지 않는다. 같은 해시여도 합치기는 그대로 탄다. 사본은 같은 파일이어도 새로 만든다(최근 3개 규칙이 오래된 것을 치운다).
- 사본: 임시 이름(`<가져오기id>.json.gz.part`) → 커밋 뒤에 `<가져오기id>.json.gz`. gzip 은 커밋 **전에** 끝까지 쓰고 디스크에 밀어 넣어 둔다. 커밋 직후 이름을 바꾸기 전에 죽으면, 다음 실행 때 `recoverLeftovers` 가 그 가져오기의 DONE 기록을 보고 살리고, DONE 이 아니면 지운다. 오래된 사본을 치우면 그 기록의 `originalCopyName` 을 비운다. gzip 은 수준 1(속도 우선)이다.
- **「이 기간이 직전보다 줄었다」는 파이프라인이 판정하지 않는다.** 결과에 이번 기간과 직전 DONE 가져오기의 기간을 함께 실어 두고, 문구는 T8 화면이 정한다.
- **로그를 남기지 않는다.** 배포 소스에 `Log`·`println` 같은 호출이 없다(`ImportLogTest` 가 소스를 훑어 막는다). 오류 결과에는 종류와 값 없는 경로·바이트 위치뿐이다.

**긴 작업 처리.** 0.1 의 가져오기는 화면이 떠 있는 동안 앱 범위 코루틴에서 돈다(화면 회전에도 이어진다). WorkManager·포그라운드 서비스는 쓰지 않는다. 쓰면 알림·포그라운드 서비스 권한이 따라 들어오고, 한 트랜잭션이라 중간에 끊겨도 되돌아가기만 하니 다시 하면 된다. 백그라운드 처리는 자동 올리기와 함께 0.2 에서 넣는다.

---

## 9. 지도

**0.1 의 하루 화면에 지도를 넣는다 [확정].** 그날의 경로(경로 점을 이은 선, 경로 점이 없으면 이동 구간의 시작–끝 직선)와 방문 지점(점)을 보인다. 지도는 목록 위의 보조 영역이다. **지도가 없어도 목록만으로 하루를 볼 수 있어야 한다.**

### 라이브러리: MapLibre Native Android [확정]
- 라이선스 BSD-2-Clause. Mapbox GL Native 오픈소스판에서 갈라져 나오면서 **사용자 추적(텔레메트리)을 걷어냈다.** API 키가 없다.
- 그래도 아래를 T9 에서 코드와 트래픽으로 확인한다.
  - 의존성 트리에 텔레메트리·분석 모듈이 없을 것(차단 목록 검사가 `com.google.android.gms` 같은 것도 잡는다). 13.8.0 의 POM 에는 Play 서비스 의존성이 없고, 위치 엔진도 안드로이드 기본 `LocationManager` 를 쓴다(우리는 쓰지 않는다).
  - 13.8.0 에는 텔레메트리 설정 API 가 없다. 판을 올릴 때 다시 생겼으면 시작할 때 명시적으로 끈다.
  - **기본 저작권 표시 버튼(ⓘ)과 그 대화상자는 끈다**(`attributionEnabled = false`, 로고도 끔). 원래 Mapbox 판의 이 대화상자는 「지도 개선」 링크에 현재 지도 좌표를 붙여 외부 사이트를 열었다. 대신 지도 귀퉁이에 **우리가 직접 만든 저작권 문구**를 둔다. 문구의 링크는 좌표가 없는 고정 주소(제공자·OSM 저작권 페이지)만 연다.
  - 위치 표시 기능(LocationComponent)은 쓰지 않는다. 위치 권한이 필요하다.
  - 라이브러리의 HTTP 로그를 끈다(`HttpRequestUtil.setLogEnabled(false)`, `setPrintRequestUrlOnFailure(false)`). 켜 두면 타일 주소(= 본 지역)가 logcat 에 남는다. 배포 빌드에서는 `Logger.setVerbosity` 로 MapLibre 로그 전체를 끈다.
- 지도 위 선·점은 앱 안에서 GeoJSON 소스로 만들어 넘긴다. 좌표는 렌더러 안에서만 쓰이고 밖으로 나가지 않는다.
- 한글·한자 지명 글꼴은 `localIdeographFontFamily` 로 기기 글꼴을 써서 그린다(큰 CJK 글꼴 파일을 내려받지 않는다).
- 비용: 네이티브 라이브러리라 앱 크기가 ABI 마다 10MB 안팎 늘어난다(13.8.0 의 `libmaplibre.so` 기준). 스토어는 AAB 로 ABI 별로 나눠 배포되니 받아들인다.

### 아티팩트: `org.maplibre.gl:android-sdk-opengl` 13.8.0 [확정]

Maven Central 의 13.8.0 AAR 세 가지를 열어 manifest 를 직접 봤다.

| 아티팩트 | 그리기 | manifest 의 `uses-feature` |
|---|---|---|
| `android-sdk`(기본) | Vulkan | `android.hardware.vulkan.version` **required=true**(Vulkan 1.0) |
| `android-sdk-vulkan` | Vulkan | 같음(기본과 같은 판) |
| **`android-sdk-opengl`** | OpenGL ES | Vulkan 줄 없음 |

- **OpenGL ES 판을 쓴다.** 기본 아티팩트를 그대로 넣으면 병합 manifest 에 「Vulkan 필수」가 들어가 Play 가 Vulkan 없는 기기에 앱을 아예 보여 주지 않는다. minSdk 26 기기 가운데에는 Vulkan 이 없는 기기가 있다. 시험 VM 의 에뮬레이터는 소프트웨어 GPU(`swiftshader`)라 Vulkan 렌더러는 못 그릴 가능성이 크다. 지도는 보조 기능이라 Vulkan 의 성능 이득보다 넓은 기기 지원이 중요하다.
- 셋 모두 `android.hardware.wifi`(required=false)를 선언한다. 필터를 걸지 않으므로 그대로 둔다.
- 셋 모두 권한 다섯 개를 선언한다: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`. 이 가운데 위치 둘과 Wi-Fi 상태를 우리 manifest 에서 지운다(11절 「권한」).
  - 위치 권한은 위치 엔진(우리가 쓰지 않는 LocationComponent)만 쓴다.
  - Wi-Fi 상태는 13.8.0 의 Java 코드에서 쓰는 곳이 없다.
  - `ACCESS_NETWORK_STATE` 는 연결 상태 감지(`ConnectivityReceiver`)가 쓴다. 지우면 그 호출이 보안 예외로 죽을 수 있어 남긴다. 일반 권한이라 사용자 동의가 없고, 개인 데이터에 닿지 않는다.
- 판 번호는 `libs.versions.toml` 에 고정한다. `-globe` 가 붙은 미리보기 판은 쓰지 않는다.
- 위험(남음): OpenGL ES 판도 소프트웨어 GPU 에서는 느리거나 일부가 안 그려질 수 있다. 그때는 그리기 검증만 실기기로 하고, 트래픽 검증은 에뮬레이터로 한다.

### 타일 제공자 [확정 — T9 착수 때 이용 조건 원문 재확인]

| 후보 | 키 | 이용 조건 요지 | 판정 |
|---|---|---|---|
| **OpenFreeMap** 공용 서버 | 없음, 가입 없음, 쿠키 없음 | 지도 보기·요청 수 제한 없음, 상업 이용 가능. OSM 저작권 표시 의무(`© OpenMapTiles Data from OpenStreetMap`). 오프라인 내려받기는 한 번에 타일 3,000개·50MB 까지, 사용자 동작으로만, 앱을 알리는 User-Agent 필수. 이용 조건에 **Cloudflare 를 CDN 으로 쓸 수 있다**고 적혀 있고, 실제 응답도 Cloudflare 가 낸다. | **1순위** |
| **VersaTiles** 공용 서버 | 없음 | 키·요금 없음, 사용자 추적 없음을 내세운다. 이용 약관 원문은 아직 읽지 못했다. OSM 데이터라 OSM 저작권 표시는 어느 쪽이든 필요하다. | 대안(1순위가 막히면 바꾼다) |
| 국내 지역만 담은 PMTiles 를 정적 저장소에 올려 직접 제공 | 없음 | 서버 운영은 아니지만 우리가 저장소를 관리해야 한다. 「서버 없음」의 취지와 조금 어긋난다. | 나중 후보 |
| MapTiler 등 키 필요 서비스, Google·국내 지도 SDK | 필요 | 키를 공개 레포에 둘 수 없고, SDK 의 타일 외 통신을 확인하기 어렵다. | 쓰지 않음 |

- 스타일 주소는 코드 한 곳(`MapConfig`)에만 둔다. 제공자를 바꿀 때 그 한 곳만 고친다.
- **User-Agent 를 앱 이름·버전만으로 줄인다**(예: `simple-handprint/0.1.1`). OpenFreeMap 이 UA 를 요구하는 것은 오프라인 내려받기뿐이라, 0.1 에서 UA 를 바꾸는 이유는 제공자 요구가 아니라 **보내는 정보를 줄이기 위해서**다. MapLibre 13.8.0 의 기본 UA 는 앱 패키지·버전에 더해 MapLibre 판, 안드로이드 버전, CPU ABI 를 싣는다. 우리 `OkHttpClient` 를 `HttpRequestUtil.setOkHttpClient` 로 넘기고, 그 클라이언트의 인터셉터에서 UA 를 바꾼다. 기기 정보·식별자는 넣지 않는다.
- 스타일·글꼴·아이콘(sprite) 파일도 같은 제공자에서 받는다. 인수 시험의 「허용된 주소」 목록에 이 셋과 타일이 들어간다.

### 타일 요청이 드러내는 것
타일 요청에는 좌표·장소 ID·기록 내용이 없다. 그러나 **타일 번호(z/x/y)가 곧 지도로 본 지역**이고, 하루 화면은 그날 다닌 곳을 보여 주므로 **사용자가 그날 있던 대략의 지역, 접속 IP, User-Agent(앱 이름·버전)가 타일 제공자와 그 CDN 에 간다.** 이 사실을 README 「데이터 처리 방식」과 처리방침에 적고, 앱 안에서도 알린다.
- **처음 지도를 띄우기 전에 한 번 안내한다.** 사용자가 확인하기 전에는 타일을 하나도 요청하지 않는다.
  - 안내의 버튼은 「지도 보기」와 「지도 없이 보기」 둘이다. 「지도 없이 보기」는 설정의 「지도 표시」를 끈 것과 같다(안내 문구에 그렇게 적는다). 다시 묻지 않는다. 나중에 설정에서 켜면 그때 안내를 한 번 더 보인다.
- 설정에 「지도 표시」 스위치를 둔다. 끄면 지도 영역 자체를 만들지 않으며, **지도 관련 통신이 0이 된다.** 0.1 에는 지도 말고 통신이 없으므로 0.1 에서는 앱 통신 전체가 0이다. 0.2 부터는 드라이브 통신이 따로 있다.

### 비행기 모드·오프라인
- 목록은 언제나 열린다(지도와 무관하게 로컬 DB 에서 읽는다).
- 지도 영역은 타일을 못 받으면 빈 바탕 위에 선·점만 그리고 「오프라인이라 지도 배경을 받지 못했습니다」를 보인다. 오류 대화상자를 띄우지 않는다.

### 오프라인 타일 캐시 [확정]
- **MapLibre 기본 캐시(본 지역 타일을 앱 전용 저장소에 저장)만 쓴다.** 상한은 50MB 로 둔다. 한 번 본 날은 오프라인에서도 배경이 나올 수 있다.
- **미리 내려받기(오프라인 지역 팩)는 0.1 에 넣지 않는다.** 제공자의 내려받기 한도(한 번에 3,000 타일)를 지키는 화면이 따로 필요하고, 미리 받을 지역을 고르면 그것도 제공자에게 지역을 드러낸다. 사용자 요청이 있으면 나중에 넣는다.
- 캐시도 「본 지역」 기록이다. **「기기 안 데이터 전부 지우기」는 타일 캐시도 지운다.**

---

## 10. 의존성과 라이선스

레포는 MIT 다. 아래는 전부 MIT 와 함께 배포할 수 있는 허용형 라이선스다. Apache-2.0 라이브러리는 배포 때 라이선스 고지가 필요하다 → 0.5(스토어 등록) 전에 「오픈소스 라이선스」 화면을 만든다. 0.1 의 정보 화면에는 이 표의 목록을 그대로 보인다.

| 의존성 | 쓰임 | 라이선스 | 배포 포함 |
|---|---|---|---|
| Kotlin stdlib, kotlinx-coroutines | 언어·비동기 | Apache-2.0 | 예 |
| AndroidX core, activity-compose, lifecycle, navigation-compose | 앱 골격 | Apache-2.0 | 예 |
| Jetpack Compose (BOM), Material 3 | UI | Apache-2.0 | 예 |
| Room (runtime, ktx, compiler via KSP) | 로컬 DB | Apache-2.0 | 예(compiler 는 빌드 전용) |
| Moshi (core만, 리플렉션·codegen 없음), okio | JSON 스트리밍 | Apache-2.0 | 예 |
| MapLibre Native Android (`android-sdk-opengl`), `maplibre-android-gestures` | 하루 화면 지도 | BSD-2-Clause / BSD | 예 |
| MapLibre `android-sdk-geojson`, `android-sdk-turf` (MapLibre 를 따라 들어옴) | 지도 데이터 형식 | Apache-2.0 | 예 |
| OkHttp, Timber, AndroidX fragment (MapLibre 를 따라 들어옴) | 지도 통신·로그·내부 | Apache-2.0 | 예 |
| (데이터) OpenStreetMap / OpenMapTiles | 지도 타일 내용 | ODbL / CC-BY | 화면에 저작권 표시 |
| JUnit 4 | 단위 시험 | EPL-1.0 | 아니오(시험 전용) |
| AndroidX test (runner, ext-junit), Room testing | 계측 시험 | Apache-2.0 | 아니오(시험 전용) |
| Robolectric | Room(진짜 SQLite)을 JVM 에서 시험 — CI 가 합치기 DB 시험을 돌리려고 | MIT | 아니오(시험 전용) |

**넣지 않는 것 (차단 목록).** 아래 그룹이 배포 런타임 의존성에 하나라도 끼면 빌드를 실패시키는 검사를 둔다(직접 넣지 않아도 다른 라이브러리를 따라 들어올 수 있어서다).
- `com.google.firebase`, `com.google.android.gms`, `com.google.android.datatransport`, `com.crashlytics`, `io.sentry`, `com.bugsnag` 등 통계·오류 수집·광고
- GPL·LGPL·AGPL 라이선스 라이브러리

새 의존성을 넣을 때는 이 표에 한 줄을 더하는 것을 PR 조건으로 한다. 따라 들어오는 의존성도 같다(T9 에서 `:app:dependencies` 로 위 표와 대조한다).

---

## 11. 백업·로그·그 밖의 안전 설정

- **안드로이드 자동 백업은 끈다 [확정].** `android:allowBackup="false"`, `dataExtractionRules` 로 클라우드 백업·기기 간 이전을 모두 뺀다. 켜 두면 OS 가 앱 DB(좌표 포함)를 사용자 계정의 백업으로 올린다. 사용자 계정 안이긴 하지만 사용자가 열어 볼 수 없는 곳이라 「폰과 본인 드라이브의 보이는 폴더에만」이라는 약속과 어긋나고, 앱 데이터 백업 용량 한도(25MB)를 넘어 조용히 실패할 가능성도 크다. 우리 백업은 0.2 의 드라이브 올리기가 맡는다.
  - 둘 다 두는 까닭: Android 12(API 31) 이상을 대상으로 하면 `allowBackup="false"` 가 **기기 간 이전은 막지 않는다.** 기기 간 이전은 `dataExtractionRules` 의 `<device-transfer>` 로만 뺄 수 있다. API 30 이하 기기는 `allowBackup="false"` 가 둘 다 막는다.
  - `dataExtractionRules` 파일(`res/xml/data_extraction_rules.xml`)에는 `<cloud-backup>` 과 `<device-transfer>` 각각에 모든 domain(`root`, `file`, `database`, `sharedpref`, `external` 과 기기 보호 저장소의 `device_root`, `device_file`, `device_database`, `device_sharedpref`)을 `exclude` 로 적는다.
- **로그에 값을 남기지 않는다.** 좌표·장소 ID·시각을 `Log` 로 찍지 않는다. 배포 빌드는 R8 규칙으로 `Log.v/d/i` 호출을 지운다. 오류는 종류·JSON 경로·건수만 남긴다. 지도 라이브러리 로그는 9절대로 끈다.
  - 값이 담긴 객체(`Visit`·`Activity`·`PathPoint`·`ExportSummary`·`ImportResult` 등)는 `toString` 이 값·기간을 싣지 않는다. 그래서 무심코 `"$summary"` 를 찍어도 새지 않는다.
  - 지금 배포 소스에는 로그 호출이 **하나도 없다.** `ImportLogTest` 가 `:app`·`:core` 소스에 `Log.`·`println`·`printStackTrace` 등이 생기면 실패한다(허용 목록은 비어 있다 — 로그가 정말 필요해지면 이유와 함께 거기에 적는다). 가져오기를 돌려 로그 줄에 합성 좌표·장소 ID·시각이 없음도 본다(Robolectric `ShadowLog`).
- **평문 통신 금지** 설정(`usesCleartextTraffic=false`). 배포 빌드의 `network_security_config` 는 시스템 인증서만 믿는다. 디버그 빌드만 `debug-overrides` 로 사용자 인증서를 믿게 해 트래픽 확인 프록시를 쓸 수 있게 한다.
- **권한:** 병합된 manifest 의 권한은 **아래 셋 안에 있어야 한다**(`:app:checkPermissions` 의 허용 목록). 목록 밖의 권한이 하나라도 있으면 실패한다. 셋이 모두 있는지는 이 검사가 보지 않는다. `ACCESS_NETWORK_STATE` 는 지도 라이브러리가 가져오므로 골격(T1)에는 아직 없고, 「셋이 모두 있다」는 지도를 넣는 T9 의 완료 기준에서 확인한다.

  | 권한 | 누가 넣나 | 성격 |
  |---|---|---|
  | `android.permission.INTERNET` | 우리(지도 타일) | 일반 권한 |
  | `android.permission.ACCESS_NETWORK_STATE` | MapLibre(연결 감지) | 일반 권한, 사용자 동의 없음, 데이터 접근 없음 |
  | `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | AndroidX core | 앱 내부 전용 서명 권한 |

  - MapLibre 가 넣는 `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_WIFI_STATE` 는 `:app` 의 manifest 에서 `tools:node="remove"` 로 **명시해 지운다.** 지우는 줄은 MapLibre 를 넣는 T9 가 아니라 골격(T1)부터 둔다. 위치 권한이 한 번도 병합 manifest 에 들어가지 않게 하려는 것이다. 이 줄은 지도 엔진이 바뀌어도 그대로 둔다(없는 것을 지우는 줄은 해가 없고, 빌드 때 「지울 선언이 없다」는 경고만 나온다).

    ```xml
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" tools:node="remove" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" tools:node="remove" />
    <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" tools:node="remove" />
    ```
  - 그 밖의 권한, 특히 위치·사진·저장소·알림이 따라 들어오면 빌드 검사에서 실패시킨다. 같은 검사가 **`required="true"` 인 `uses-feature`**(예: Vulkan 필수)도 실패시킨다. Play 의 기기 필터가 조용히 바뀌는 것을 막으려는 것이다.

---

## 12. 버전 규칙

- `versionName = "major.minor.빌드번호"`, `versionCode = 빌드번호`.
- **빌드번호는 앱 전체에서 하나로 계속 늘어난다.** minor 가 바뀌어도 0 으로 돌리지 않는다. 예: `0.1.1` → `0.1.2` → `0.2.3`. Play 는 versionCode 가 늘기만 하면 되고, 이름만 보고도 몇 번째 빌드인지 안다.
- 값은 레포 루트 `version.properties`(major, minor, build) 한 곳에 둔다. `app/build.gradle.kts` 가 읽는다.
- 빌드번호는 시험자나 스토어에 **나가는 빌드마다** 1 올린다. 같은 번호로 다른 내용을 두 번 내보내지 않는다.
- 0.5 가 스토어 첫 등록이다.

---

## 결정 기록

| 번호 | 항목 | 결정 |
|---|---|---|
| D1 | 실제 내보내기 파일로 하는 시험 위치 | 개발 PC 에서 `:core` 로만(힙 상한, 건수만 출력). 시험 VM 은 실제 파일과 비슷한 규모(100MB 이상)의 합성 파일. 마지막 확인은 그 파일을 만든 폰에서 앱으로 직접 가져오기. [0.1-plan.md](0.1-plan.md) 「실제 파일 시험」 |
| D2 | `applicationId` | `com.sgshs.simple.handprint` (2절) |
| D3 | 0.1 에 지도 | 넣는다. MapLibre + 키 없는 무료 벡터 타일(9절) |
| D4 | 안드로이드 자동 백업 | 끈다(11절) |
| D5 | MapLibre 아티팩트와 권한 | `android-sdk-opengl`(Vulkan 필수 아님). 위치 둘·Wi-Fi 상태 권한은 `tools:node="remove"` 로 지우고, 병합 manifest 권한은 11절의 셋뿐(9절·11절) |
| D6 | 합치기 키의 빈틈 | 경로 점 키 = (시각, 좌표). 한 파일 안 키 겹침은 먼저 나온 것을 쓰고 「파일 내 중복」·「키 충돌」로 센다. `hierarchyLevel` 없는 방문은 `-1` 로 넣는다(6절) |
