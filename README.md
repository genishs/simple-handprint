# simple-handprint

「footprint(발자취)」를 비튼 이름이다.

구글 지도 타임라인 내보내기 파일을 사용자 본인의 구글 드라이브에 백업하고, 앱 안에서 다시 보는 안드로이드 앱이다. 서버는 없다.

## 오픈소스로 공개하는 이유

이 앱은 위치기록이라는 민감한 데이터를 다룬다. 그래서 코드를 숨기지 않고 공개한다. 누구나 코드를 읽고 검증할 수 있어야 한다. 라이선스는 [MIT](LICENSE) 이다.

## 데이터 처리 방식 (투명성)

- 위치기록과 사진은 **사용자의 폰과 사용자 본인의 구글 드라이브에만** 저장된다.
- 개발자는 서버를 운영하지 않는다. 사용자의 위치기록·사진·드라이브 파일을 **받을 수도, 볼 수도 없다.**
- 드라이브 권한은 「이 앱이 만든 파일만」 접근하는 가장 좁은 범위(`drive.file`)만 쓴다.
- 앱은 **위치 권한을 요청하지 않는다.** 사용자가 직접 내보낸 파일만 읽는다.
- 이 약속을 누구나 코드로 확인할 수 있도록 전체 소스를 공개한다.
- 사용 통계는 아직 쓰지 않는다. 추가하게 되면 좌표가 없는 익명 집계만 쓰고, 이 문서와 처리방침에 먼저 밝힌다.

**English summary:** Your location history and photos stay on your phone and in your own Google Drive only. There is no server, and the developer cannot receive or see your data. The app uses only the narrowest Drive scope (`drive.file`, files created by this app), does not request the location permission, and reads only the export file you provide. The full source is public so anyone can verify this. No usage analytics today; if ever added, only anonymous aggregates without coordinates, announced here and in the privacy policy first.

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
