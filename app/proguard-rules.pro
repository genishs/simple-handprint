# 배포 빌드에서 Log.v/d/i 호출을 지운다. 좌표·장소 ID·시각이 로그에 남지 않게 하려는 약속이다
# (docs/tech/decisions.md 11절). proguard-android-optimize.txt 를 함께 써야 이 규칙이 동작한다.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
