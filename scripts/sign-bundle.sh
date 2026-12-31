#!/bin/sh
# 서명 없는 릴리스 번들(AAB)을 업로드 키로 서명하고 확인한다. Android SDK 는 필요 없고 JDK 만 있으면 된다(docs/tech/release.md).
#
#   sh scripts/sign-bundle.sh <번들.aab> <키 저장소> <비밀번호 파일> <별칭> [키 비밀번호 파일]
#
# 비밀번호 파일은 첫 줄이 비밀번호다. 키 비밀번호가 저장소 비밀번호와 다를 때만 다섯 번째 인자를 준다.
# 서명한 번들은 입력과 같은 폴더에 「<이름>-signed.aab」 로 만든다. 입력은 바꾸지 않고, 있는 파일은 덮어쓰지 않는다.
# 경로와 비밀번호는 화면에 내지 않는다(JDK 도구의 출력에는 경로가 섞이므로 그대로 내보내지 않는다).
set -eu

fail() {
    printf '실패: %s\n' "$1" >&2
    exit 1
}

{ [ "$#" -ge 4 ] && [ "$#" -le 5 ]; } ||
    fail '인자: <번들.aab> <키 저장소> <비밀번호 파일> <별칭> [키 비밀번호 파일]'
bundle=$1
keystore=$2
storepass=$3
alias=$4
keypass=${5:-$3}

{ [ -f "$bundle" ] && [ -r "$bundle" ]; } || fail '번들 파일을 읽을 수 없다.'
{ [ -f "$keystore" ] && [ -r "$keystore" ]; } || fail '키 저장소 파일을 읽을 수 없다.'
{ [ -f "$storepass" ] && [ -s "$storepass" ]; } || fail '비밀번호 파일이 없거나 비어 있다.'
{ [ -f "$keypass" ] && [ -s "$keypass" ]; } || fail '키 비밀번호 파일이 없거나 비어 있다.'
case $bundle in
    *.aab) signed=${bundle%.aab}-signed.aab ;;
    *) fail '번들 파일의 이름은 .aab 로 끝나야 한다.' ;;
esac
[ ! -e "$signed" ] || fail '서명한 번들(-signed.aab)이 이미 있다. 옮기거나 지운 뒤 다시 한다.'

# JAVA_HOME 이 있으면 그 JDK, 없으면 PATH 의 것.
find_tool() {
    if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/$1" ]; then
        printf '%s\n' "$JAVA_HOME/bin/$1"
    else
        command -v "$1"
    fi
}
jar_cmd=$(find_tool jar) || fail 'JDK 의 jar 를 찾지 못했다.'
jarsigner_cmd=$(find_tool jarsigner) || fail 'JDK 의 jarsigner 를 찾지 못했다.'
keytool_cmd=$(find_tool keytool) || fail 'JDK 의 keytool 을 찾지 못했다.'

# 아래에서 글을 읽어 판정하므로 도구의 언어를 영어로 고정한다. 입력을 막아 비밀번호를 묻고 멈추는 일이 없게 한다.
run_jarsigner() { "$jarsigner_cmd" -J-Duser.language=en -J-Duser.country=US "$@" </dev/null 2>&1; }
run_keytool() { "$keytool_cmd" -J-Duser.language=en -J-Duser.country=US "$@" </dev/null 2>/dev/null; }
# keytool 출력에서 첫 번째 인증서의 SHA-256 지문만 뽑는다(이름 같은 다른 줄은 내지 않는다).
cert_sha256() { sed -n 's/^[[:space:]]*SHA256:[[:space:]]*\([0-9A-F:]\{95\}\).*$/\1/p' | head -n 1; }
file_sha256() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum <"$1" | cut -d ' ' -f 1
    else
        shasum -a 256 <"$1" | cut -d ' ' -f 1
    fi
}

entries=$("$jar_cmd" tf "$bundle" 2>/dev/null) || fail '번들을 읽지 못했다(zip 이 아니거나 깨졌다).'
printf '%s\n' "$entries" | grep -q '^BundleConfig\.pb' || fail '앱 번들(AAB)이 아니다.'
if printf '%s\n' "$entries" | grep -Eq '^META-INF/[^/]+\.(SF|RSA|DSA|EC)'; then
    fail '이미 서명된 번들이다. 서명 없는 번들을 준다(-PunsignedRelease).'
fi

key_fingerprint=$(run_keytool -list -v -keystore "$keystore" -storepass:file "$storepass" -alias "$alias" | cert_sha256) || true
[ -n "$key_fingerprint" ] || fail '키를 열지 못했다. 비밀번호 파일의 첫 줄과 별칭을 확인한다.'

partial=$signed.partial
[ ! -e "$partial" ] || fail '앞서 만들다 만 파일(.partial)이 있다. 지운 뒤 다시 한다.'
trap 'rm -f "$partial"' EXIT
trap 'exit 1' HUP INT TERM

run_jarsigner -keystore "$keystore" -storepass:file "$storepass" -keypass:file "$keypass" \
    -signedjar "$partial" "$bundle" "$alias" >/dev/null ||
    fail '서명하지 못했다. 키 비밀번호와 별칭, 저장 공간을 확인한다.'

verified=$(run_jarsigner -verify "$partial") || fail '서명 확인(jarsigner -verify)이 실패했다.'
printf '%s\n' "$verified" | grep -q '^jar verified' || fail '서명 확인(jarsigner -verify)이 통과하지 못했다.'
if printf '%s\n' "$verified" | grep -q 'unsigned entries'; then
    fail '서명되지 않은 항목이 있다.'
fi

signed_fingerprint=$(run_keytool -printcert -jarfile "$partial" | cert_sha256) || true
[ "$signed_fingerprint" = "$key_fingerprint" ] || fail '번들의 인증서가 준 키의 인증서와 다르다.'

mv "$partial" "$signed"

printf '서명과 확인을 마쳤다.\n'
printf '업로드 인증서 SHA-256: %s\n' "$signed_fingerprint"
printf '받은 번들 SHA-256(서명 전): %s\n' "$(file_sha256 "$bundle")"
printf '서명한 번들 SHA-256: %s\n' "$(file_sha256 "$signed")"
printf '서명한 번들은 입력 파일 이름 뒤에 -signed 를 붙인 파일이다.\n'
