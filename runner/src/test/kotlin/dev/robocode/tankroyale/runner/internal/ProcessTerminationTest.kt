package dev.robocode.tankroyale.runner.internal

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

class ProcessTerminationTest {

    private val logger = Logger.getLogger(ProcessTerminationTest::class.java.name)

    @Test
    fun `terminateProcess returns true when process exits gracefully`() {
        val process = FakeProcess(waitResults = listOf(true))

        val terminated = terminateProcess(process, logger, "test process", 1, 1)

        assertThat(terminated).isTrue()
        assertThat(process.destroyForciblyCalls).isZero()
        assertThat(process.waitCalls).isEqualTo(1)
    }

    @Test
    fun `terminateProcess force kills process after graceful timeout`() {
        val process = FakeProcess(waitResults = listOf(false, true))

        val terminated = terminateProcess(process, logger, "test process", 1, 1)

        assertThat(terminated).isTrue()
        assertThat(process.destroyForciblyCalls).isEqualTo(1)
        assertThat(process.waitCalls).isEqualTo(2)
    }

    @Test
    fun `terminateProcess forces process after interruption and preserves interrupt flag`() {
        val process = FakeProcess(waitResults = listOf(WaitOutcome.INTERRUPTED, true))

        val terminated = terminateProcess(process, logger, "test process", 1, 1)

        assertThat(terminated).isTrue()
        assertThat(process.destroyForciblyCalls).isEqualTo(1)
        assertThat(process.waitCalls).isEqualTo(2)
        assertThat(Thread.currentThread().isInterrupted).isTrue()
        Thread.interrupted()
    }

    @Test
    fun `terminateProcess returns false when process stays alive after forceful shutdown`() {
        val process = FakeProcess(waitResults = listOf(false, false))

        val terminated = terminateProcess(process, logger, "test process", 1, 1)

        assertThat(terminated).isFalse()
        assertThat(process.destroyForciblyCalls).isEqualTo(1)
        assertThat(process.waitCalls).isEqualTo(2)
        assertThat(process.isAlive).isTrue()
    }

    private class FakeProcess(
        private val waitResults: List<Any>,
    ) : Process() {

        private var nextWaitResultIndex = 0
        private var alive = true

        var destroyForciblyCalls = 0
            private set

        var waitCalls = 0
            private set

        override fun waitFor(): Int {
            alive = false
            return 0
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            waitCalls++
            val result = waitResults.getOrElse(nextWaitResultIndex++) { false }
            return when (result) {
                WaitOutcome.INTERRUPTED -> throw InterruptedException("interrupted")
                true -> {
                    alive = false
                    true
                }
                false -> {
                    alive = true
                    false
                }
                else -> false
            }
        }

        override fun exitValue(): Int {
            check(!alive) { "Process is still alive" }
            return 0
        }

        override fun destroy() {
            alive = false
        }

        override fun destroyForcibly(): Process {
            destroyForciblyCalls++
            return this
        }

        override fun isAlive(): Boolean = alive

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }

    private enum class WaitOutcome {
        INTERRUPTED,
    }
}
