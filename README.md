# simple-handprint

「footprint(발자취)」를 비튼 이름이다.

구글 지도 타임라인 내보내기 파일을 사용자 본인의 구글 드라이브에 백업하고, 앱 안에서 다시 보는 안드로이드 앱이다. 서버는 없다.

## 오픈소스로 공개하는 이유

이 앱은 위치기록이라는 민감한 데이터를 다룬다. 그래서 코드를 숨기지 않고 공개한다. 누구나 코드를 읽고 검증할 수 있어야 한다. 라이선스는 [MIT](LICENSE) 이다.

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
