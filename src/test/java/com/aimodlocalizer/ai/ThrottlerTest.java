package com.aimodlocalizer.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link Throttler} 最小节流行为测试。 */
class ThrottlerTest {

	@Test
	void firstAcquireIsImmediate() throws Exception {
		Throttler throttler = new Throttler(200);
		long start = System.nanoTime();
		throttler.acquire();
		long elapsedMs = (System.nanoTime() - start) / 1_000_000;
		assertTrue(elapsedMs < 150, "首次应几乎立即放行，实际耗时 " + elapsedMs + "ms");
	}

	@Test
	void enforcesMinimumInterval() throws Exception {
		Throttler throttler = new Throttler(200);
		throttler.acquire(); // 首次立即放行
		long start = System.nanoTime();
		throttler.acquire(); // 第二次应被节流到约 200ms 后
		long elapsedMs = (System.nanoTime() - start) / 1_000_000;
		assertTrue(elapsedMs >= 180, "第二次应被节流到 >=180ms，实际耗时 " + elapsedMs + "ms");
	}

	@Test
	void disabledNeverBlocks() throws Exception {
		Throttler throttler = Throttler.disabled();
		long start = System.nanoTime();
		for (int i = 0; i < 100; i++) {
			throttler.acquire();
		}
		long elapsedMs = (System.nanoTime() - start) / 1_000_000;
		assertTrue(elapsedMs < 150, "disabled 不应节流，实际耗时 " + elapsedMs + "ms");
	}
}
