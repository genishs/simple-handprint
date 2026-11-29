import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

/**
 * 배포 런타임 의존성에 차단 목록이 끼었는지 본다(docs/tech/decisions.md 10절).
 *
 * - 통계·오류 수집·광고 계열 그룹(`deniedGroupPrefixes`)이 하나라도 있으면 실패한다.
 * - POM 의 라이선스 이름에 GPL·LGPL·AGPL 이 들어 있으면 실패한다.
 *   POM 에 라이선스가 적혀 있지 않은 것은 이 검사가 판단할 수 없으므로 「미표기」로 알리기만 한다.
 */
abstract class CheckDependencyDenylist : DefaultTask() {
    /** 「group:name:version」 → 라이선스 이름들(세미콜론으로 이음, 없으면 빈 문자열). */
    @get:Input
    abstract val components: MapProperty<String, String>

    @get:Input
    abstract val deniedGroupPrefixes: SetProperty<String>

    @TaskAction
    fun check() {
        val denied = deniedGroupPrefixes.get()
        val copyleft = Regex("""(?i)\b(A|L)?GPL\b|GNU\s+(Lesser\s+|Affero\s+)?General\s+Public""")
        val all = components.get()

        val byGroup = all.keys.filter { coord ->
            val group = coord.substringBefore(':')
            denied.any { group == it || group.startsWith("$it.") }
        }
        val byLicense = all.filter { (_, lic) -> copyleft.containsMatchIn(lic) }.keys
        val unknown = all.filterValues { it.isBlank() }.keys

        logger.lifecycle("검사한 런타임 의존성 ${all.size}개, 라이선스 미표기 ${unknown.size}개")
        if (unknown.isNotEmpty()) {
            logger.lifecycle("  라이선스 미표기(이 검사로는 판단 불가): ${unknown.sorted().joinToString()}")
        }
        if (byGroup.isNotEmpty() || byLicense.isNotEmpty()) {
            val msg = buildString {
                appendLine("차단 목록에 걸리는 의존성이 있다.")
                if (byGroup.isNotEmpty()) appendLine("  차단 그룹: ${byGroup.sorted().joinToString()}")
                if (byLicense.isNotEmpty()) appendLine("  GPL 계열 라이선스: ${byLicense.sorted().joinToString()}")
                append("  이 라이브러리를 쓰지 않거나, 다른 의존성이 끌고 오는 것이면 그 의존성을 바꾼다.")
            }
            throw GradleException(msg)
        }
    }
}
