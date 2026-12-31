package com.sgshs.simple.handprint

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 시험 환경은 시험마다 앱을 내린다([HandprintApp.onTerminate]). [HandprintApp.onCreate] 가 백그라운드에 맡긴 일이 그때도 돌고 있으면
 * 내려진 앱의 설정·폴더를 뒤늦게 읽다 죽고, 그 실패가 아무 시험에나 붙는다. 내리기는 그 일이 끝난 뒤에 돌아온다.
 */
@RunWith(AndroidJUnit4::class)
class StartupTeardownTest {
    @Test
    fun terminatingWaitsForTheWorkStartedWithTheApp() {
        val app = ApplicationProvider.getApplicationContext<HandprintApp>()
        val running = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        app.startupJobs.add(
            app.appScope.launch(Dispatchers.IO) {
                running.countDown()
                // 취소를 받지 않는 디스크 읽기 흉내.
                Thread.sleep(300)
                finished.set(true)
            },
        )
        assertTrue(running.await(10, TimeUnit.SECONDS))

        app.onTerminate()

        assertTrue("도는 일을 두고 돌아왔다", finished.get())
        assertTrue(app.startupJobs.all { it.isCompleted })
    }
}
