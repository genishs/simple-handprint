# 합성 표본

`handprint-sample.json` 은 **지어낸 기록**이다. 실제 사람의 위치 기록이 아니다. 앱에 가져올 파일이 없을 때(스토어 심사, 처음 써 보기) 쓴다.

- 기간 2025-03-03 ~ 2025-05-11, 방문 396건, 이동 344건, 경로 점 1,872개.
- 장소 ID 는 모두 `SYNTH` 로 시작하는 가짜 값이고, 좌표·시각·주변 신호도 난수로 만들었다.
- 만드는 명령(같은 씨앗이면 늘 같은 파일이 나온다):

```
./gradlew :core:generateSynthetic -Psize=1MB -Pout=samples/handprint-sample.json -Pseed=20250303
```

옆에 생기는 `handprint-sample.expected.json` 은 시험용이라 올리지 않는다.

**실제 타임라인 파일은 이 레포 어디에도 올리지 않는다.**
