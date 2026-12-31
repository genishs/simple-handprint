import com.android.build.api.artifact.SingleArtifact
import java.security.KeyStore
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

// ---- 릴리스 서명(선택, docs/tech/release.md) ----
// 업로드 키와 비밀번호 파일은 레포 밖에 둔다. 여기에는 속성의 이름만 있고, 값(경로)은 사용자 홈의 gradle.properties 에 둔다.
//   handprint.uploadStoreFile        키 저장소 파일
//   handprint.uploadPasswordFile     첫 줄에 비밀번호가 있는 파일
//   handprint.uploadKeyAlias         별칭(없으면 upload)
//   handprint.uploadKeyPasswordFile  키 비밀번호가 저장소 비밀번호와 다를 때만
// 저장소 파일과 비밀번호 파일이 모두 있으면 서명하고, 아니면 서명 없이 빌드한다. -PunsignedRelease 를 주면 두 파일을 보지도 않는다.
class UploadKey(val storeFile: File, val storePassword: String, val alias: String, val keyPassword: String)

fun loadUploadKey(): UploadKey? {
    if (providers.gradleProperty("unsignedRelease").isPresent) return null
    fun path(name: String) = providers.gradleProperty(name).orNull?.takeIf { it.isNotBlank() }
    fun file(path: String?) = path?.let { rootProject.file(it) }?.takeIf { it.isFile }
    fun firstLine(file: File) = file.useLines { it.firstOrNull() }.orEmpty()

    val storePath = path("handprint.uploadStoreFile")
    val passwordPath = path("handprint.uploadPasswordFile")
    if (storePath == null && passwordPath == null) return null
    val store = file(storePath)
    val password = file(passwordPath)
    val keyPasswordPath = path("handprint.uploadKeyPasswordFile")
    val keyPassword = file(keyPasswordPath)
    if (store == null || password == null || (keyPasswordPath != null && keyPassword == null)) {
        // 경로는 빌드 출력에 내지 않는다.
        logger.lifecycle("업로드 키 설정의 파일이 다 있지 않아 릴리스를 서명하지 않는다.")
        return null
    }
    return UploadKey(
        storeFile = store,
        storePassword = firstLine(password),
        alias = path("handprint.uploadKeyAlias") ?: "upload",
        keyPassword = firstLine(keyPassword ?: password),
    )
}

val uploadKey = loadUploadKey()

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

    signingConfigs {
        uploadKey?.let { key ->
            create("upload") {
                storeFile = key.storeFile
                storePassword = key.storePassword
                keyAlias = key.alias
                keyPassword = key.keyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload")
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

// 비밀번호나 별칭이 틀리면 AGP 의 오류 글에 키의 경로가 그대로 나온다. 서명하기 전에 여기서 먼저 열어 보고 경로 없는 글로 멈춘다.
uploadKey?.let { key ->
    val checkUploadKey = tasks.register("checkUploadKey") {
        doLast {
            val opened = runCatching {
                val store = KeyStore.getInstance(key.storeFile, key.storePassword.toCharArray())
                checkNotNull(store.getKey(key.alias, key.keyPassword.toCharArray()))
            }.isSuccess
            if (!opened) throw GradleException("업로드 키를 열지 못했다. 비밀번호 파일의 첫 줄과 별칭을 확인한다.")
        }
    }
    val signingTasks = setOf("validateSigningRelease", "packageRelease", "signReleaseBundle")
    tasks.matching { it.name in signingTasks }.configureEach { dependsOn(checkUploadKey) }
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

// 오픈소스 고지: 릴리스 런타임 의존성이 앱 안 고지 목록(res/raw/oss_libraries.txt)에 모두 있는지 본다(docs/tech/0.3-plan.md T6).
tasks.register<CheckLicenseNotices>("checkLicenseNotices") {
    group = "verification"
    description = "릴리스 의존성에 있는데 앱 안 오픈소스 고지에 없는 것이 있으면 실패한다."
    components.set(runtimeComponentLicenses("releaseRuntimeClasspath"))
    noticeFile.set(layout.projectDirectory.file("src/main/res/raw/oss_libraries.txt"))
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
