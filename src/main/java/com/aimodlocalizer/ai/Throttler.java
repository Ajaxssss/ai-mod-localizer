package com.aimodlocalizer.ai;

/**
 * 极简请求节流器：保证相邻两次 {@link #acquire()} 之间至少间隔 {@code minIntervalMillis} 毫秒。
 *
 * <p>用于 AI 翻译请求的限流（避免打爆第三方端点）。Phase 3 只做“最小间隔”式节流，不做完整 token 桶；
 * 后续若需要按 token/每分钟额度限流，可在本类上扩展。</p>
 */
public final class Throttler {

	private final long minIntervalNanos;
	private long lastAcquireNanos;

	/**
	 * @param minIntervalMillis 两次请求的最小间隔（毫秒）；{@code <= 0} 表示不限流
	 */
	public Throttler(long minIntervalMillis) {
		this.minIntervalNanos = Math.max(0L, minIntervalMillis) * 1_000_000L;
	}

	/** 不限流实例（测试常用）。 */
	public static Throttler disabled() {
		return new Throttler(0);
	}

	/** 默认限流：约 200ms 一次请求（5 req/s）。 */
	public static Throttler defaultRate() {
		return new Throttler(200);
	}

	/**
	 * 获取一个请求名额；必要时阻塞到间隔满足为止。
	 *
	 * @throws InterruptedException 等待期间线程被中断
	 */
	public void acquire() throws InterruptedException {
		if (minIntervalNanos <= 0) {
			return;
		}
		synchronized (this) {
			long now = System.nanoTime();
			long elapsed = now - lastAcquireNanos;
			long waitNanos = minIntervalNanos - elapsed;
			if (waitNanos > 0) {
				long waitMillis = (waitNanos + 999_999) / 1_000_000;
				Thread.sleep(waitMillis);
			}
			lastAcquireNanos = System.nanoTime();
		}
	}
}
