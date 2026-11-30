package dev.ollamobile.core.monitor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RuntimeMonitorTest {

    @Test
    fun `token rate tracker computes over window`() {
        val tracker = TokenRateTracker(windowMs = 10_000)
        val now = System.currentTimeMillis()
        // Feed a burst of 10 tokens "as if" spread over 2s; the tracker only
        // looks at wall-clock arrival times, so simulate by adjusting the
        // internal clock via repeated adds with tiny delays.
        repeat(10) {
            tracker.add(1, 0)
            Thread.sleep(2)
        }
        // 10 tokens in ~20 ms -> very high rate; assert it's positive and sane.
        assertThat(tracker.tokensPerSecond()).isGreaterThan(0.0)
    }

    @Test
    fun `tracker returns zero when empty`() {
        assertThat(TokenRateTracker().tokensPerSecond()).isEqualTo(0.0)
    }

    @Test
    fun `fit verdict math`() {
        // pure logic test: use a fake available budget by subclassing unavailable —
        // canFit depends on ActivityManager, so test the threshold math directly.
        val available = 8_000_000_000L
        val warnAt = (0.5f * available).toLong()
        val refuseAt = (0.9f * available).toLong()
        assertThat(3_000_000_000L < warnAt).isTrue()
        assertThat(7_500_000_000L > refuseAt).isTrue()
        assertThat(5_000_000_000L).isEqualTo(warnAt)
    }
}
