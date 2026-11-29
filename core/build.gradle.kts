// :core — 순수 Kotlin/JVM. 안드로이드 SDK 없이 빌드·시험된다(docs/tech/decisions.md 2절).
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
}

// 합성 데이터 생성기(시험 코드 안)를 돌리는 작업. 0.1-plan.md T3.
//   ./gradlew :core:generateSynthetic -Psize=150MB -Pout=core/build/synthetic/large.fixture.json [-Pseed=42]
//   ./gradlew :core:generateSynthetic -Pfixtures=core/src/test/resources/fixtures   (고정 표본 다시 쓰기)
// 경로는 레포 루트 기준이다. 큰 파일은 커밋하지 않는다(build/ 아래에 만든다).
// 파일 이름에 timeline·.json.gz 를 넣지 않는다(.gitignore 와 pre-commit 훅이 막는다).
tasks.register<JavaExec>("generateSynthetic") {
    group = "verification"
    description = "합성 내보내기 파일을 만든다(-Psize=150MB -Pout=<파일>, 또는 -Pfixtures=<폴더>)."
    val testSourceSet = sourceSets["test"]
    classpath = testSourceSet.runtimeClasspath
    mainClass.set("com.sgshs.simple.handprint.core.synthetic.SyntheticMain")
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    // 큰 파일을 스트리밍으로 쓰는지 가르려고 힙을 일부러 작게 둔다. 힙이 모자라면 스트리밍이 아닌 것이다.
    maxHeapSize = "64m"
    val fixtures = providers.gradleProperty("fixtures")
    val size = providers.gradleProperty("size")
    val out = providers.gradleProperty("out")
    val seed = providers.gradleProperty("seed")
    val rootDirFile = rootProject.projectDir
    doFirst {
        val a = mutableListOf<String>()
        if (fixtures.isPresent) {
            a += listOf("--fixtures", rootDirFile.resolve(fixtures.get()).path)
        } else {
            require(size.isPresent && out.isPresent) { "-Psize=150MB 와 -Pout=<파일> 이 필요하다(또는 -Pfixtures=<폴더>)" }
            a += listOf("--size", size.get(), "--out", rootDirFile.resolve(out.get()).path)
            if (seed.isPresent) a += listOf("--seed", seed.get())
        }
        args = a
    }
}
