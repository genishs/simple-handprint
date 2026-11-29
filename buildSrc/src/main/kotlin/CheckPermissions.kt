import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 병합된 AndroidManifest.xml 을 검사한다(docs/tech/decisions.md 11절).
 *
 * - `uses-permission` 이 허용 목록 밖에 하나라도 있으면 실패한다.
 *   허용 목록에 있는 권한이 빠져 있는 것은 실패가 아니다(없다고 해가 되지 않는다).
 *   「셋이 모두 있다」는 지도를 넣는 T9 의 완료 기준에서 따로 확인한다.
 * - `required="true"` 인 `uses-feature` 가 있으면 실패한다. `required` 를 적지 않은 것도
 *   기본값이 true 이므로 같다. Play 의 기기 필터가 조용히 바뀌는 것을 막으려는 검사다.
 */
abstract class CheckPermissions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    /** 허용하는 권한 이름. applicationId 가 들어가는 이름은 미리 풀어서 넘긴다. */
    @get:Input
    abstract val allowedPermissions: SetProperty<String>

    @get:Input
    abstract val variantName: Property<String>

    @TaskAction
    fun check() {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = factory.newDocumentBuilder().parse(mergedManifest.get().asFile)
        val android = "http://schemas.android.com/apk/res/android"
        val allowed = allowedPermissions.get()

        val permissions = listOf("uses-permission", "uses-permission-sdk-23")
            .flatMap { tag -> doc.getElementsByTagName(tag).elements() }
            .map { it.getAttributeNS(android, "name") }
            .sorted()
        val unexpected = permissions.filter { it !in allowed }

        val badFeatures = doc.getElementsByTagName("uses-feature").elements()
            .filter { it.getAttributeNS(android, "required") != "false" }
            .map {
                val name = it.getAttributeNS(android, "name")
                if (name.isNotEmpty()) name else "glEsVersion=" + it.getAttributeNS(android, "glEsVersion")
            }

        logger.lifecycle("[${variantName.get()}] 병합 manifest 권한 ${permissions.size}개: ${permissions.joinToString()}")
        if (unexpected.isNotEmpty() || badFeatures.isNotEmpty()) {
            val msg = buildString {
                appendLine("병합된 manifest(${variantName.get()})가 약속을 어겼다.")
                if (unexpected.isNotEmpty()) {
                    appendLine("  허용 목록 밖의 권한: ${unexpected.joinToString()}")
                    appendLine("  허용 목록: ${allowed.sorted().joinToString()}")
                }
                if (badFeatures.isNotEmpty()) {
                    appendLine("  required=true 인 uses-feature: ${badFeatures.joinToString()}")
                }
                append("  원인이 되는 의존성을 확인하거나, 필요하면 app manifest 에서 tools:node=\"remove\" 로 지운다.")
            }
            throw GradleException(msg)
        }
    }

    private fun NodeList.elements(): List<Element> =
        (0 until length).mapNotNull { item(it) as? Element }
}
