package com.sgshs.simple.handprint.inbox

import com.sgshs.simple.handprint.importer.ImportLimits
import com.sgshs.simple.handprint.importer.sanitizeDisplayName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.security.SecureRandom

/**
 * 「받은 파일함」: 시스템 저장 화면에서 이 앱을 저장 위치로 고른 파일이 쓰이는 앱 전용 폴더([dir], `noBackupFilesDir/inbox`).
 * 자동 백업·기기 간 이전에서 빠지고, 다른 앱은 이 폴더를 읽을 수 없다(제공자도 파일을 내주지 않는다 — [HandprintDocumentsProvider]).
 *
 * 한 파일의 일생(이름은 전부 앱이 정한 무작위 ID 뿐이다 — 사용자 파일 이름은 경로에 쓰지 않는다):
 * 1. [createStaged]: `<id>.part`(비어 있음)와 `<id>.name`(다듬은 표시 이름, 없을 수 있음)을 만든다.
 * 2. [writeOpened]·[writeClosed]: 쓰는 동안 `.part`. 다 쓰고 닫히면 `.ready` 로 **이름을 바꾼다**(같은 폴더 안 원자적 이동) —
 *    그래서 `.ready` 는 언제나 온전히 쓰인 파일이다. 쓰다 실패했거나 [maxBytes] 를 넘으면 지운다.
 *    - 열린 통로가 없는 `.part`(만들기만 하고 안 열었거나, 0 바이트로 닫혔거나, 우리 프로세스가 죽어 통로가 끊긴 것)는 자리를 쥐고 있지 못한다:
 *      자리가 모자라면 새로 만들 때 그런 것부터 치우고([createStaged]), 앱이 시작될 때는 내용이 쓰인 채 끊긴 것만 치운다([discardInterrupted]).
 * 3. [nextReady]: 앱이 열릴 때 가장 오래된 `.ready` 를 꺼내 확인 화면에 올린다(외부 파일의 확인 단계를 그대로 거친다).
 * 4. [release]: 가져오기가 끝났거나 사용자가 버리면 지운다(성공·실패·취소 모두 — 보이지 않는 곳에 위치기록이 남지 않게).
 *
 * 로그를 남기지 않는다(이름·크기·내용 모두). 스레드 안전: 변경은 [lock] 안에서 한다.
 */
class Inbox(
    val dir: File,
    private val maxBytes: Long = ImportLimits.MAX_BYTES,
    private val maxItems: Int = MAX_ITEMS,
    private val staleMs: Long = STALE_MS,
    private val idleGraceMs: Long = IDLE_GRACE_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 다 쓰인 채 가져오기를 기다리는 파일 하나. */
    class Entry(val id: String, val file: File, val displayName: String?)

    private val _version = MutableStateFlow(0)

    /** 받은 파일함이 바뀔 때마다(다 쓰인 파일이 생김·맡김이 풀림·지워짐) 하나씩 오른다. 화면은 이 값이 바뀌면 다음 파일을 다시 올려 본다. */
    val version: StateFlow<Int> get() = _version

    private val lock = Any()
    private val openCounts = HashMap<String, Int>()
    private val overflowed = HashSet<String>()

    // 확인 화면에 올라가 있거나 가져오는 중인 파일의 ID. 같은 파일을 두 번 올리지 않고, 막 버린 파일(지우는 중)을 다시 올리지 않는다.
    private val claimed = HashSet<String>()

    /** [id] 가 우리가 만든 형식(소문자 16진 32자)인가. 경로 조각(`..`·`/`·`\`)이 낄 자리가 없다. */
    fun isValidId(id: String?): Boolean = id != null && ID.matches(id)

    private fun part(id: String) = File(dir, "$id.part")
    private fun ready(id: String) = File(dir, "$id.ready")
    private fun nameFile(id: String) = File(dir, "$id.name")

    /** 쓰는 중이거나 쓰기를 마친 파일이 있는가(조회용). 잘못된 ID 는 항상 `false`. */
    fun exists(id: String?): Boolean = isValidId(id) && (part(id!!).isFile || ready(id).isFile)

    /**
     * 시험 전용: 「쓸 수 있는 파일이다」를 확인한 **직후**에 불린다. 확인과 열기 사이에 다른 통로가 닫히는 순서를 시험이 결정적으로 만들 때 쓴다.
     * 운영 코드는 설정하지 않는다.
     */
    @Volatile
    internal var afterStagedCheck: (() -> Unit)? = null

    /** 쓸 수 있는(아직 `.part` 인) 파일. 없거나 ID 가 잘못이면 `null`. 조회용이다 — 열려면 [openStaged] 를 쓴다(확인과 열기 사이가 비어 있다). */
    fun stagedFile(id: String?): File? = (if (isValidId(id)) part(id!!).takeIf { it.isFile } else null)?.also { afterStagedCheck?.invoke() }

    /**
     * 쓰기 통로를 **원자적으로** 연다: 「아직 `.part` 다」 확인·통로 세기·[opener] 의 열기를 한 번의 [lock] 안에서 한다.
     * 다른 통로가 닫히며 `.part` 가 `.ready` 로 바뀌는 일은 이 사이에 끼어들 수 없다 — 그래서 한 번 다 쓰고 닫힌 문서는 다시 열리지 않는다.
     * [opener] 는 **새 파일을 만들지 않는 방식**으로 열어야 한다(`MODE_CREATE` 없음): 그래도 확인 뒤에 파일이 사라졌다면 빈 `.part` 가 새로 생기는 대신 실패한다.
     * 없거나 ID 가 잘못이거나 [opener] 가 실패하면 [FileNotFoundException] — 이 통로가 센 수는 되돌리고 파일은 그대로 둔다(아무것도 쓰지 않은 통로다).
     */
    fun <T> openStaged(id: String?, opener: (File) -> T): T {
        if (!isValidId(id)) throw FileNotFoundException("열 수 없는 문서입니다")
        synchronized(lock) {
            val p = part(id!!)
            if (!p.isFile) throw FileNotFoundException("열 수 없는 문서입니다")
            afterStagedCheck?.invoke()
            openCounts[id] = (openCounts[id] ?: 0) + 1
            try {
                return opener(p)
            } catch (e: Exception) {
                val left = (openCounts[id] ?: 1) - 1
                if (left > 0) openCounts[id] = left else openCounts.remove(id)
                throw if (e is FileNotFoundException) e else FileNotFoundException("열 수 없는 문서입니다")
            }
        }
    }

    /** 조회용: 쓰는 중이든 마쳤든 이 ID 의 파일. */
    fun fileOf(id: String?): File? = if (isValidId(id)) part(id!!).takeIf { it.isFile } ?: ready(id).takeIf { it.isFile } else null

    /** 표시 이름(다듬은 값). 모르면 `null`. */
    fun nameOf(id: String?): String? = if (isValidId(id)) try {
        nameFile(id!!).takeIf { it.isFile }?.readText(Charsets.UTF_8)?.ifEmpty { null }
    } catch (_: IOException) {
        null
    } else null

    /**
     * 새 파일을 만들고 ID 를 돌려준다. 자리가 없으면([maxItems]) 또는 만들 수 없으면 [FileNotFoundException].
     * 만들기 전에 오래 방치된 쓰다 만 파일을 치우고([purgeStale]), 자리가 모자라면 **열린 통로가 없는 `.part`**(만들고 안 열었거나 0 바이트로 닫은 것)를
     * 오래된 것부터 치워 자리를 만든다. 열린 통로가 있는 것·다 쓰인 `.ready`·방금 만든(유예 [idleGraceMs] 안의) `.part` 는 건드리지 않는다.
     */
    fun createStaged(displayName: String?): String {
        synchronized(lock) {
            purgeStaleLocked()
            if (!dir.isDirectory && !dir.mkdirs()) throw FileNotFoundException("받을 수 없습니다")
            if (countItemsLocked() >= maxItems) evictIdlePartsLocked(countItemsLocked() - maxItems + 1)
            if (countItemsLocked() >= maxItems) throw FileNotFoundException("받은 파일함이 가득 찼습니다")
            val id = newId()
            try {
                if (!part(id).createNewFile()) throw FileNotFoundException("받을 수 없습니다")
                nameFile(id).writeText(sanitizeDisplayName(displayName).orEmpty(), Charsets.UTF_8)
            } catch (e: IOException) {
                part(id).delete()
                nameFile(id).delete()
                throw FileNotFoundException("받을 수 없습니다")
            }
            return id
        }
    }

    /** 쓰기 통로가 하나 열렸다. */
    fun writeOpened(id: String) {
        synchronized(lock) { openCounts[id] = (openCounts[id] ?: 0) + 1 }
    }

    /**
     * 쓰기 통로가 하나 닫혔다. [ok] 가 `false` 면(쓰는 쪽이 오류로 닫음) 쓰다 만 것을 지운다.
     * 열린 통로가 아직 남았으면 아무것도 안 한다. 마지막이 닫힐 때: 크기가 상한을 넘었으면(또는 쓰는 중 넘은 적이 있으면) 지우고,
     * 0 바이트면 `.part` 로 둔 채(곧 다시 열릴 수 있다) 두고, 아니면 `.ready` 로 바꾼다. **그 파일이 `.ready` 로 바뀌었을 때만 `true`.**
     */
    fun writeClosed(id: String, ok: Boolean): Boolean {
        synchronized(lock) {
            val left = (openCounts[id] ?: 1) - 1
            if (left > 0) {
                openCounts[id] = left
                return false
            }
            openCounts.remove(id)
            val p = part(id)
            val over = overflowed.remove(id)
            if (!p.isFile) return false // 전부 지우기 등으로 이미 사라졌다.
            val len = p.length()
            if (!ok || over || len > maxBytes) {
                discardLocked(id)
                return false
            }
            if (len == 0L) return false
            val moved = p.renameTo(ready(id))
            if (moved) _version.update { it + 1 } else discardLocked(id)
            return moved
        }
    }

    /**
     * 쓰는 중에 크기가 상한을 넘었는지 본다(제공자가 주기적으로 부른다). 넘었으면 쓴 내용을 비워(0 바이트로 자름) 디스크를 돌려받고 `true` —
     * 이 ID 는 닫힐 때 무조건 버려진다. 쓰는 쪽이 계속 쓰면 구멍 난(sparse) 파일이 되어 실제 차지하는 공간은 주기 사이에 쓴 만큼뿐이다.
     */
    fun enforceCap(id: String): Boolean {
        synchronized(lock) {
            val p = part(id)
            if (!p.isFile || p.length() <= maxBytes) return overflowed.contains(id)
            overflowed.add(id)
            try {
                RandomAccessFile(p, "rw").use { it.setLength(0) }
            } catch (_: IOException) {
            }
            return true
        }
    }

    /** 가장 먼저 받은(ID 가 시각순) 다 쓰인 파일. 없으면 `null`. 폴더를 읽으므로 IO 스레드에서 부른다. */
    fun nextReady(): Entry? {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(READY) } ?: return null
        val f = files.filter { isValidId(it.name.removeSuffix(READY)) }.minByOrNull { it.name } ?: return null
        val id = f.name.removeSuffix(READY)
        return Entry(id, f, nameOf(id))
    }

    /**
     * [nextReady] 와 같되 **그 파일을 맡는다**: 맡은 파일은 [release]·[unclaim] 전에는 다시 나오지 않는다.
     * (취소한 파일이 아직 지워지는 중일 때 다시 올라오는 일, 같은 파일이 두 번 올라오는 일을 막는다.) 한 번에 한 파일만 맡는다 — 이미 맡은 것이 있으면 `null`.
     */
    fun claimNext(): Entry? {
        synchronized(lock) {
            claimed.removeAll { !ready(it).exists() } // 전부 지우기 등으로 사라진 파일의 맡김은 풀린다.
            if (claimed.isNotEmpty()) return null
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(READY) } ?: return null
            val f = files.filter { isValidId(it.name.removeSuffix(READY)) }.minByOrNull { it.name } ?: return null
            val id = f.name.removeSuffix(READY)
            claimed.add(id)
            return Entry(id, f, nameOf(id))
        }
    }

    /** 맡은 파일을 지우지 않고 놓아 준다(확인 화면에 못 올렸거나 다른 파일로 대체됐을 때). 파일은 남아 다시 올라온다. */
    fun unclaim(id: String) {
        synchronized(lock) { claimed.remove(id) }
        _version.update { it + 1 }
    }

    /** 이 ID 의 파일을 모두 지운다(가져오기가 끝났거나 버렸을 때). 여러 번 불러도 된다. */
    fun release(id: String) {
        if (!isValidId(id)) return
        synchronized(lock) { discardLocked(id) }
    }

    /** 폴더의 모든 것을 지운다(전부 지우기용 — 보통은 [com.sgshs.simple.handprint.data.DataWiper] 가 폴더 내용을 직접 지운다). */
    fun deleteAll() {
        synchronized(lock) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            openCounts.clear()
            overflowed.clear()
            claimed.clear()
        }
        _version.update { it + 1 }
    }

    /** 앱이 시작될 때 부른다: 오래 방치된 `.part`(쓰는 쪽이 사라진 것)와 짝 없는 이름 파일을 지운다. */
    fun purgeStale() {
        synchronized(lock) { purgeStaleLocked() }
    }

    /**
     * 앱(프로세스)이 시작될 때 부른다: **이전 프로세스에서 쓰던 통로는 전부 죽었으므로**, 열린 통로가 없는 `.part` 중 이미 내용이 쓰인 것은
     * 쓰다 끊긴 것이다 — 즉시 지운다(쓰던 앱은 우리 쪽이 죽은 줄 모르고 끝까지 쓰고 성공으로 끝날 수 있다. 그 파일은 받지 못한다).
     * **비어 있는 `.part` 는 얼마나 오래됐든 여기서 지우지 않는다**: 문서를 만들어 준 뒤 우리 프로세스가 죽었고 쓰는 앱이 한참 뒤에 여는 것일 수 있고,
     * 그 열기가 우리를 새로 띄우면 이 정리와 겹친다. 빈 것은 자리가 모자랄 때([createStaged])와 1시간 규칙([purgeStale])이 치운다.
     * 이 프로세스에서 이미 열린 통로가 있는 것은 건드리지 않는다. 지운 개수(내용이 쓰였는데 끊긴 것)를 돌려준다(저장이 끊겼음을 알릴 때 쓸 수 있다).
     */
    fun discardInterrupted(): Int {
        synchronized(lock) {
            var n = 0
            for (f in dir.listFiles() ?: return 0) {
                if (!f.name.endsWith(PART)) continue
                val id = f.name.removeSuffix(PART)
                if (!isValidId(id) || openCounts.containsKey(id)) continue
                if (f.length() > 0) {
                    discardLocked(id)
                    n++
                }
            }
            return n
        }
    }

    /** 열린 통로가 없고 유예를 넘긴 `.part` 를 오래된 것부터 [need] 개까지 치운다. */
    private fun evictIdlePartsLocked(need: Int) {
        val now = clock()
        val idle = (dir.listFiles() ?: return)
            .filter { it.name.endsWith(PART) && isValidId(it.name.removeSuffix(PART)) && !openCounts.containsKey(it.name.removeSuffix(PART)) }
            .filter { now - it.lastModified() > idleGraceMs }
            .sortedWith(compareBy({ it.lastModified() }, { it.name }))
        for (f in idle.take(need)) discardLocked(f.name.removeSuffix(PART))
    }

    private fun purgeStaleLocked() {
        val files = dir.listFiles() ?: return
        val now = clock()
        for (f in files) {
            val n = f.name
            val id = n.substringBeforeLast('.', "")
            val ext = n.substringAfterLast('.', "")
            when {
                !isValidId(id) -> f.deleteRecursively() // 우리가 만든 이름이 아니다.
                ext == "part" && !openCounts.containsKey(id) && now - f.lastModified() > staleMs -> discardLocked(id)
                ext == "name" && !part(id).exists() && !ready(id).exists() -> f.delete()
            }
        }
    }

    private fun countItemsLocked(): Int =
        dir.listFiles()?.count { it.name.endsWith(PART) || it.name.endsWith(READY) } ?: 0

    private fun discardLocked(id: String) {
        part(id).delete()
        ready(id).delete()
        nameFile(id).delete()
        overflowed.remove(id)
        claimed.remove(id)
        _version.update { it + 1 }
    }

    /** 앞 12자는 만든 시각(밀리초, 16진)이라 이름순이 곧 받은 순서다. 뒤 20자는 무작위(추측 방지). 합쳐 32자 16진. */
    private fun newId(): String {
        val b = ByteArray(10)
        random.nextBytes(b)
        return "%012x".format(clock() and 0xFFFF_FFFF_FFFFL) + b.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PART = ".part"
        const val READY = ".ready"

        /** 한꺼번에 받아 둘 수 있는 파일 수(쓰는 중 + 기다리는 것). */
        const val MAX_ITEMS = 4

        /** 쓰다 만 `.part` 를 방치된 것으로 보는 시간. */
        const val STALE_MS = 60L * 60 * 1000

        /**
         * 열린 통로가 없는 `.part` 를 「버려졌다」고 보기까지의 유예. 만들기([createStaged])와 열기([openStaged]) 사이는 보통 밀리초지만,
         * 막 만든 것을 다른 저장이 밀어내지 않게 넉넉히 둔다. 이 시간이 지난 빈 `.part` 는 자리가 모자랄 때 치워진다.
         */
        const val IDLE_GRACE_MS = 30L * 1000

        private val ID = Regex("[0-9a-f]{32}")
        private val random = SecureRandom()
    }
}
