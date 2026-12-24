import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

// :app — 안드로이드 앱. AGP 9 는 Kotlin 지원이 내장돼 kotlin-android 플러그인이 필요 없다.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// 버전은 루트 version.properties 한 곳에서 읽는다(docs/tech/decisions.md 12절).
val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val verMajor = versionProps.getProperty("major").toInt()
val verMinor = versionProps.getProperty("minor").toInt()
val verBuild = versionProps.getProperty("build").toInt()

android {
    namespace = "com.sgshs.simple.handprint"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sgshs.simple.handprint"
        minSdk = 26
        targetSdk = 36
        versionCode = verBuild
        versionName = "$verMajor.$verMinor.$verBuild"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Room 스키마 JSON 은 app/schemas/ 에 내보내 커밋한다(아래 ksp 인자). 마이그레이션 시험이 이것을 쓴다.
    // 합치기 DB 시험(src/sharedTest)은 같은 소스를 두 곳에서 돌린다: JVM(Robolectric, CI 가 돌림)과 에뮬레이터(계측).
    //
    // 시험 도구(합성 파일 생성기·메모리 표)와 합성 고정 표본은 :core 의 것을 복사하지 않고 그대로 소스로 더한다.
    //  - ../core/src/testShared/kotlin : SyntheticExport(합성 내보내기 생성기), InMemoryTables(합치기 규칙의 메모리 표)
    //  - ../core/src/test/resources    : 고정 표본(fixtures/*.fixture.json)과 사이드카
    // Room 스키마 JSON(app/schemas)은 두 시험의 assets 로도 연결한다: 마이그레이션 시험(MigrationTestHelper)이 읽는다(decisions.md 5절 「마이그레이션 방침」).
    sourceSets {
        getByName("test") {
            kotlin.directories.add("src/sharedTest/kotlin")
            kotlin.directories.add("../core/src/testShared/kotlin")
            resources.directories.add("../core/src/test/resources")
            assets.directories.add("$projectDir/schemas")
        }
        getByName("androidTest") {
            kotlin.directories.add("src/sharedTest/kotlin")
            kotlin.directories.add("../core/src/testShared/kotlin")
            resources.directories.add("../core/src/test/resources")
            assets.directories.add("$projectDir/schemas")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    // 하루 지도: WebViewAssetLoader(assets 를 https 출처로 열기)와 WebMessageListener. CesiumJS 는 Gradle 의존성이 아니라 assets 에 들어 있다(docs/tech/decisions.md 10절).
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // 시험 전용(배포에 들어가지 않는다). decisions.md 10절 표.
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // 저장 위치 종단 시험(SaveIntoAppDeviceTest)이 시스템 저장 화면(DocumentsUI)을 손으로 하듯 누른다. 시험 전용.
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    // Compose UI 시험이 빈 ComponentActivity 를 띄우려면 필요하다(디버그 빌드에만 들어간다 — 배포에는 안 들어간다).
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// ---- 약속을 지키는지 빌드가 확인하는 검사 (docs/tech/decisions.md 10·11절) ----

// 의존성 차단 목록: 배포·디버그 런타임 의존성 모두 본다.
tasks.register<CheckDependencyDenylist>("checkDependencyDenylist") {
    group = "verification"
    description = "통계·오류 수집·광고 그룹과 GPL 계열 라이선스 의존성이 없는지 검사한다."
    components.set(runtimeComponentLicenses("debugRuntimeClasspath", "releaseRuntimeClasspath"))
    deniedGroupPrefixes.set(
        listOf(
            "com.google.firebase",
            "com.google.android.gms",
            "com.google.android.datatransport",
            "com.crashlytics",
            "io.sentry",
            "com.bugsnag",
        ),
    )
}

// 병합 manifest 검사: 변형(debug·release)마다 만들고, checkPermissions 하나로 묶는다.
val checkPermissions = tasks.register("checkPermissions") {
    group = "verification"
    description = "병합된 manifest 의 권한이 허용 목록 안에 있고 required=true 인 uses-feature 가 없는지 검사한다."
}

androidComponents {
    onVariants { variant ->
        val capName = variant.name.replaceFirstChar { it.uppercase() }
        val perVariant = tasks.register<CheckPermissions>("check${capName}Permissions") {
            group = "verification"
            variantName.set(variant.name)
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            // 허용 목록(docs/tech/decisions.md 11절): INTERNET(우리, 지도 타일), AndroidX 가 넣는 앱 내부 전용 서명 권한.
            // ACCESS_NETWORK_STATE 는 뺐다(지도 엔진을 WebView + CesiumJS 로 바꾸며 쓰는 코드도 의존성도 없다, 오프라인 판단은 타일 요청 실패로 한다).
            // 목록 밖의 권한이 있으면 실패한다.
            allowedPermissions.set(
                variant.applicationId.map { appId ->
                    setOf(
                        "android.permission.INTERNET",
                        "$appId.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
                    )
                },
            )
        }
        checkPermissions.configure { dependsOn(perVariant) }
    }
}
