// :core — 순수 Kotlin/JVM. 안드로이드 SDK 없이 빌드·시험된다(docs/tech/decisions.md 2절).
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

// src/testShared: 합성 파일 생성기와 메모리 표(InMemoryTables)처럼 :app 의 시험도 같은 소스로 쓰는 시험 도구.
// :app 의 test·androidTest 가 이 폴더를 소스로 더한다(app/build.gradle.kts). 복사하지 않고 한 곳에 둔다.
sourceSets.test {
    kotlin.srcDir("src/testShared/kotlin")
}

dependencies {
    implementation(libs.moshi)
    implementation(libs.okio)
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

// 기본 시험에서 큰 파일 시험을 뺀다(느리다). 아래 largeFileTest 가 따로 돌린다. 0.1-plan.md 「합성 대형 파일 메모리 시험」.
tasks.test {
    exclude("**/*LargeFileTest*")
}

// 합성 대형 파일(150MB)을 만들어 읽는 메모리 시험. 힙 상한 64MB — 통째로 읽는 방식이면 여기서 죽는다.
// 백업 파일을 그 규모로 쓰고 읽는 시험(BackupLargeFileTest)도 여기서 돈다.
//   ./gradlew :core:largeFileTest
tasks.register<Test>("largeFileTest") {
    group = "verification"
    description = "150MB 합성 파일을 힙 64MB 로 스트리밍 파싱하는 메모리 시험(기본 test 에서 빠져 있다)."
    val testSourceSet = sourceSets["test"]
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    include("**/*LargeFileTest*")
    maxHeapSize = "64m"
    // 큰 파일은 build/ 아래에 만들고 시험이 지운다. 매번 새로 돌게 한다.
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "failed")
        showStandardStreams = true
    }
}

// 실제 내보내기 파일을 건수만 출력하며 읽어 본다(0.1-plan.md T4, 결정 D1). 값은 출력하지 않는다. 힙 상한 128MB.
//   ./gradlew :core:inspectFile -Pfile=<경로>
// 실제 파일은 레포 밖으로 옮기지 않는다. 경로는 절대 경로이거나 레포 루트 기준이다.
tasks.register<JavaExec>("inspectFile") {
    group = "verification"
    description = "내보내기 파일을 힙 128MB 로 읽고 건수만 출력한다(-Pfile=<경로>)."
    val testSourceSet = sourceSets["test"]
    classpath = testSourceSet.runtimeClasspath
    mainClass.set("com.sgshs.simple.handprint.core.tools.InspectFile")
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    maxHeapSize = "128m"
    val file = providers.gradleProperty("file")
    val rootDirFile = rootProject.projectDir
    doFirst {
        require(file.isPresent) { "-Pfile=<경로> 가 필요하다" }
        args = listOf(rootDirFile.resolve(file.get()).path)
    }
}
