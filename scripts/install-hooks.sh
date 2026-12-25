#!/bin/sh
# 로컬 pre-commit 훅 설치 — 개인 위치기록(private-data/, 타임라인 JSON, 백업 파일) 커밋 차단.
# .git/hooks 는 레포에 커밋되지 않으므로, 클론한 뒤 한 번 실행한다:
#   sh scripts/install-hooks.sh

set -e

hook_path=$(git rev-parse --git-path hooks)/pre-commit
mkdir -p "$(dirname "$hook_path")"

cat > "$hook_path" <<'HOOK_EOF'
#!/bin/sh
# simple-handprint pre-commit — 개인 위치기록 커밋 차단 (scripts/install-hooks.sh 가 설치)

blocked=""

# 삭제(D)는 유출이 아니므로 제외. 한글 경로가 따옴표로 깨지지 않게 quotepath 해제.
files=$(git -c core.quotepath=false diff --cached --name-only --diff-filter=ACMR)

OLD_IFS=$IFS
IFS='
'
for f in $files; do
  lower=$(printf '%s' "$f" | tr 'A-Z' 'a-z')
  base=${lower##*/}
  reason=""

  case "$lower" in
    private-data/*|*/private-data/*)
      reason="private-data/ 폴더 안의 파일 (개인 위치기록)" ;;
  esac

  if [ -z "$reason" ]; then
    case "$base" in
      timeline*.json|*timeline*.json|records.json|location-history*.json|*.json.gz|*.handprint)
        reason="타임라인/위치기록 파일 이름 패턴" ;;
    esac
  fi

  if [ -n "$reason" ]; then
    blocked="$blocked
  - $f  ($reason)"
  fi
done
IFS=$OLD_IFS

if [ -n "$blocked" ]; then
  echo "커밋 거부: 개인 위치기록으로 보이는 파일이 스테이징돼 있습니다." >&2
  printf '%s\n' "$blocked" >&2
  echo "" >&2
  echo "이 파일들은 절대 커밋하면 안 됩니다. 스테이징을 풀어 주세요:" >&2
  echo "  git reset -- <파일>" >&2
  exit 1
fi

exit 0
HOOK_EOF

chmod +x "$hook_path"
echo "pre-commit 훅 설치 완료: $hook_path"
