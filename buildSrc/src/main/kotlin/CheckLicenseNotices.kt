import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * 앱 안의 오픈소스 고지가 릴리스에 실제로 들어가는 것과 어긋나지 않는지 본다(docs/tech/0.3-plan.md T6).
 * 고지 화면이 읽는 바로 그 파일([noticeFile])을 읽는다. 실패하는 경우:
 * - 릴리스 런타임 의존성인데 목록의 어느 좌표에도 걸리지 않는다.
 * - 목록의 좌표인데 더 이상 의존성에 없다(화면이 없는 것을 말하게 된다).
 * - 앱에 전문이 없는 라이선스를 적었거나, POM 의 라이선스가 목록에 적은 것과 다르다(POM 에 라이선스가 없는 것은 알리기만 한다).
 */
abstract class CheckLicenseNotices : DefaultTask() {
    /** 「group:name:version」 → POM 의 라이선스 이름들(세미콜론으로 이음, 없으면 빈 문자열). */
    @get:Input
    abstract val components: MapProperty<String, String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val noticeFile: RegularFileProperty

    private class Entry(val name: String, val license: String, val coordinates: List<String>)

    @TaskAction
    fun check() {
        val problems = ArrayList<String>()
        val entries = ArrayList<Entry>()
        noticeFile.get().asFile.readLines(Charsets.UTF_8).forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val parts = line.split('|').map { it.trim() }
            val coordinates = parts.getOrNull(2)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            if (parts.size != 3 || parts[0].isEmpty() || coordinates.isEmpty()) {
                problems += "고지 목록 ${index + 1}번째 줄의 꼴이 다르다(이름 | 라이선스 | 좌표): $line"
            } else {
                if (parts[1] !in BUNDLED_LICENSES) problems += "전문이 앱에 없는 라이선스다: 「${parts[0]}」 ${parts[1]}"
                entries += Entry(parts[0], parts[1], coordinates)
            }
        }

        val all = components.get()
        val used = HashSet<String>()
        val missing = ArrayList<String>()
        val undeclared = ArrayList<String>()
        for ((component, pomLicenses) in all) {
            val (group, artifact) = component.split(':')
            val keys = listOf(group, "$group:$artifact")
            val entry = entries.firstOrNull { e -> e.coordinates.any { it in keys } }
            if (entry == null) {
                missing += component
                continue
            }
            used += entries.flatMap { it.coordinates }.filter { it in keys }
            if (pomLicenses.isBlank()) {
                undeclared += component
            } else if (entry.license == "Apache-2.0" && !pomLicenses.split(';').all { APACHE_2.containsMatchIn(it) }) {
                problems += "라이선스가 다르다: $component 의 POM 은 「$pomLicenses」, 목록은 ${entry.license}"
            }
        }
        if (missing.isNotEmpty()) problems += "고지 목록에 없는 릴리스 의존성: ${missing.sorted().joinToString()}"
        val stale = entries.flatMap { it.coordinates }.filter { it !in used }
        if (stale.isNotEmpty()) problems += "의존성에 없는데 목록에 남은 좌표: ${stale.sorted().joinToString()}"

        logger.lifecycle("고지 검사: 릴리스 의존성 ${all.size}개, 고지 ${entries.size}줄")
        if (undeclared.isNotEmpty()) logger.lifecycle("  POM 에 라이선스가 없는 것(목록의 표기를 따른다): ${undeclared.sorted().joinToString()}")
        if (problems.isNotEmpty()) {
            throw GradleException(
                problems.joinToString("\n  ", prefix = "오픈소스 고지가 의존성과 어긋난다.\n  ") +
                    "\n  app/src/main/res/raw/oss_libraries.txt 를 고친다.",
            )
        }
    }

    private companion object {
        val BUNDLED_LICENSES = setOf("Apache-2.0")
        val APACHE_2 = Regex("""(?i)apache.*2""")
    }
}
