package com.sgshs.simple.handprint.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AppIdentityTest {
    @Test
    fun applicationIdIsFixed() {
        // 스토어 등록 뒤에는 바꿀 수 없는 값이라, 실수로 바뀌면 시험이 막는다.
        assertEquals("com.sgshs.simple.handprint", AppIdentity.APPLICATION_ID)
    }
}
