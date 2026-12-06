# 스파이크: 저장 위치로 이 앱을 고르면 파일이 곧바로 들어온다

브랜치 `spike/save-into-app`(PR 아님). 구글 타임라인 「내보내기」의 저장 위치 목록에 이 앱을 올리고, 거기 저장된 파일을 가져오기 확인 화면으로 곧바로 잇는다.
앱은 위치 권한을 받지 않고 새 `uses-permission` 도 없다(`checkPermissions` 변경 없음 — 제공자의 `android:permission` 은 `uses-permission` 이 아니다).

## 흐름

1. 구글 쪽 「내보내기」 → 시스템 저장 화면(`ACTION_CREATE_DOCUMENT`) → 위치 목록의 「simple-handprint」 선택 → 저장.
2. 저장 화면이 [`HandprintDocumentsProvider`](../../app/src/main/kotlin/com/sgshs/simple/handprint/inbox/HandprintDocumentsProvider.kt) 에 `createDocument` → `openDocument("w")` 를 부른다.
3. 파일은 앱 전용 받은 파일함(`noBackupFilesDir/inbox/`)에 `<id>.part` 로 쓰이고, 쓰는 쪽이 닫으면(`ParcelFileDescriptor.open(..., onCloseListener)`) `<id>.ready` 로 이름이 바뀐다.
4. 앱을 열면(또는 열려 있으면) 가장 먼저 받은 `.ready` 하나가 **외부 파일과 같은 확인 화면**에 올라간다(`ImportEntry.propose`). 「가져오기」를 눌러야 시작한다.
5. 끝나면(성공·실패·취소·JSON 아님 모두) 받은 파일함에서 지운다. 「전부 지우기」도 받은 파일함을 비운다.

## 왜 (a) 확인 화면인가

- (b) 곧바로 백그라운드 가져오기는 쓰지 않았다. 결과를 사용자가 볼 길이 없고(알림은 Android 13+ `POST_NOTIFICATIONS` 권한이 필요하다),
  저장 화면은 다른 앱도 띄울 수 있어 **누가 시켰든 사용자가 위치만 고르면 가짜 기록이 들어간다**. T8 의 확인 단계는 그것을 막으려는 것이라 그대로 둔다. 비용은 탭 한 번이다.
- 백그라운드에서 화면을 띄우는 것은 Android 10+ 가 막는다. 그래서 파일은 받아 두고 **앱이 열릴 때** 올린다.

## 안전

- 밖에 보이는 것은 「받은 파일」 폴더 하나이고 목록은 **언제나 빈 것처럼** 보인다. 가져온 기록·원본 사본·DB 는 이 제공자에 닿지 않는다.
- 호출은 `MANAGE_DOCUMENTS`(서명 권한)를 가진 시스템 문서 화면만 할 수 있다(셸 `content query` 도 거절됨, 에뮬레이터로 확인).
- 문서 ID 는 폴더 `inbox` 와 앱이 만든 **소문자 16진 32자**뿐이다(앞 12자는 시각, 뒤 20자는 무작위). `..`·경로·다른 ID 는 `FileNotFoundException`. 사용자 파일 이름은 경로에 쓰지 않는다(이름은 다듬어서 `<id>.name` 에만 둔다).
- 읽기 전용 열기는 거절한다. 쓰기 통로는 방금 만든 `.part` 하나에만 열리고, 닫힌 파일은 다시 못 연다.
- 크기 상한 2GiB: 쓰는 동안 2초마다 점검해 넘으면 내용을 비우고(디스크 회수) 닫을 때 버린다. 닫을 때도 한 번 더 확인한다.
- 받아 둘 수 있는 파일은 최대 4개. 방치된 `.part`(1시간)는 만들 때·앱 시작 때 치운다.
- 로그 호출 없음(`ImportLogTest` 통과). 받은 파일함은 `noBackupFilesDir` 라 백업에서 빠진다.
