import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.provider.Provider
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.w3c.dom.Element
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 주어진 설정(configuration)들로 풀린 외부 모듈과 그 POM 의 라이선스 이름을 모은다.
 * 값은 「group:name:version」 → 「라이선스 이름;…」 이다. 프로젝트 모듈(`:core`)은 뺀다.
 */
fun Project.runtimeComponentLicenses(vararg configurationNames: String): Provider<Map<String, String>> =
    provider {
        val ids = configurationNames
            .flatMap { configurations.getByName(it).incoming.resolutionResult.allComponents }
            .map { it.id }
            .filterIsInstance<ModuleComponentIdentifier>()
            .distinct()

        val result = dependencies.createArtifactResolutionQuery()
            .forComponents(ids)
            .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
            .execute()

        val licenses = sortedMapOf<String, String>()
        ids.forEach { licenses["${it.group}:${it.module}:${it.version}"] = "" }
        result.resolvedComponents.forEach { component ->
            val id = component.id as ModuleComponentIdentifier
            val pom = component.getArtifacts(MavenPomArtifact::class.java)
                .filterIsInstance<ResolvedArtifactResult>()
                .firstOrNull()?.file
            if (pom != null) {
                licenses["${id.group}:${id.module}:${id.version}"] = pomLicenseNames(pom)
            }
        }
        licenses
    }

private fun pomLicenseNames(pom: File): String {
    val factory = DocumentBuilderFactory.newInstance().apply {
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }
    val doc = factory.newDocumentBuilder().parse(pom)
    val nodes = doc.getElementsByTagName("license")
    return (0 until nodes.length).mapNotNull { i ->
        val node = nodes.item(i) as? Element ?: return@mapNotNull null
        node.getElementsByTagName("name").item(0)?.textContent?.trim()
    }.joinToString("; ")
}
