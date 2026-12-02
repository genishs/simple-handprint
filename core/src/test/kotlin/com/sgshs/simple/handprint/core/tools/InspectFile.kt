package com.sgshs.simple.handprint.core.tools

import com.sgshs.simple.handprint.core.parse.ExportParseException
import com.sgshs.simple.handprint.core.parse.ExportReader
import java.io.File

/**
 * 실제 내보내기 파일을 **건수만** 출력하며 읽어 본다(0.1-plan.md T4, 결정 D1). `:core:inspectFile -Pfile=<경로>` 가 부른다.
 * 힙 상한(128MB)으로 돈다. 좌표·장소 ID·날짜·시각 같은 값은 출력하지 않는다. 기간은 일수로만 낸다.
 * 출력은 ASCII 만 쓴다(콘솔 인코딩에 기대지 않으려고).
 */
object InspectFile {
    @JvmStatic
    fun main(args: Array<String>) {
        val path = args.firstOrNull() ?: run {
            System.err.println("usage: inspectFile <file>")
            kotlin.system.exitProcess(2)
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file")
            kotlin.system.exitProcess(2)
        }
        val counter = KeyOverlapCounter()
        val started = System.nanoTime()
        try {
            file.inputStream().use { input ->
                val s = ExportReader().read(input, counter)
                val elapsedMs = (System.nanoTime() - started) / 1_000_000
                val o = counter.result()
                println("format=${s.format}")
                println("segments=${s.segments} visits=${s.visits} activities=${s.activities} paths=${s.paths} memories=${s.memories}")
                println("pathPoints=${s.pathPoints}")
                println("spanDays=${s.spanDays ?: "none"}")
                println("skippedSegments=${s.skippedSegments} unknownKinds=${s.unknownKinds} skippedPathPoints=${s.skippedPathPoints} unknownFields=${s.unknownFields} droppedValues=${s.droppedValues}")
                println("visitsNoLevel=${s.visitsNoLevel}")
                println("keyOverlap visit: same=${o.visitSame} different=${o.visitDifferent}")
                println("keyOverlap activity: same=${o.activitySame} different=${o.activityDifferent}")
                println("keyOverlap pathPoint: same=${o.pathPointSame}")
                println("elapsedMs=$elapsedMs")
            }
        } catch (e: ExportParseException) {
            println("error kind=${e.kind} path=${e.jsonPath} byte=${e.bytePosition}")
            kotlin.system.exitProcess(1)
        }
    }
}
