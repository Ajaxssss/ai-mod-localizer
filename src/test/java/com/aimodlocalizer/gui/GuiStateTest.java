package com.aimodlocalizer.gui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link GuiState} 的快照语义与并发读写一致性测试。 */
class GuiStateTest {

	@Test
	void idleSnapshotByDefault() {
		GuiState state = new GuiState();
		GuiState.Snapshot s = state.snapshot();
		assertEquals(GuiState.Status.IDLE, s.status());
		assertEquals(0, s.totalEntries());
		assertEquals("", s.currentModId());
	}

	@Test
	void startTaskThenBatchProgressThenStatus() {
		GuiState state = new GuiState();
		state.startTask("mymod", "deepseek-chat", 10);
		GuiState.Snapshot s0 = state.snapshot();
		assertEquals(GuiState.Status.RUNNING, s0.status());
		assertEquals("mymod", s0.currentModId());
		assertEquals("deepseek-chat", s0.currentModel());
		assertEquals(10, s0.totalEntries());
		assertEquals(0, s0.completedEntries());

		state.onBatchProgress("mymod", 1, 2, 5, 10, 0);
		GuiState.Snapshot s1 = state.snapshot();
		assertEquals(1, s1.currentBatch());
		assertEquals(2, s1.batchCount());
		assertEquals(5, s1.completedEntries());
		assertEquals(10, s1.totalEntries());

		state.setStatus(GuiState.Status.DONE);
		GuiState.Snapshot s2 = state.snapshot();
		assertEquals(GuiState.Status.DONE, s2.status());
		assertEquals(5, s2.completedEntries(), "setStatus 应保留其余字段");
		assertEquals("deepseek-chat", s2.currentModel());
	}

	@Test
	void progressIsClampedToInvariants() {
		GuiState state = new GuiState();
		state.startTask("m", "x", 10);
		// completed 超过 total 被钳制；负数被钳制；failed 不为负
		state.onBatchProgress("m", 1, 1, 999, 10, -5);
		GuiState.Snapshot s = state.snapshot();
		assertEquals(10, s.completedEntries());
		assertEquals(0, s.failedEntries());
		assertTrue(s.completedEntries() <= s.totalEntries());
	}

	@Test
	void concurrentWriteReadSnapshotsStayConsistent() throws Exception {
		GuiState state = new GuiState();
		int total = 500;
		state.startTask("mod", "model", total);
		ExecutorService pool = Executors.newFixedThreadPool(6);
		List<Future<?>> futures = new ArrayList<>();

		// 3 个写线程并发推进进度
		for (int w = 0; w < 3; w++) {
			futures.add(pool.submit(() -> {
				for (int i = 0; i <= total; i++) {
					state.onBatchProgress("mod", 1, 1, i, total, 0);
				}
			}));
		}
		// 3 个读线程并发读取快照并校验自洽性不变量
		for (int r = 0; r < 3; r++) {
			futures.add(pool.submit(() -> {
				for (int i = 0; i < 2000; i++) {
					GuiState.Snapshot s = state.snapshot();
					assertTrue(s.completedEntries() >= 0 && s.completedEntries() <= s.totalEntries(),
							"撕裂快照: completed=" + s.completedEntries() + " total=" + s.totalEntries());
					assertTrue(s.failedEntries() >= 0);
					assertEquals("mod", s.currentModId());
					assertNotNull(s.status());
				}
			}));
		}

		for (Future<?> f : futures) {
			f.get(30, TimeUnit.SECONDS);
		}
		pool.shutdownNow();
	}

	@Test
	void errorMessageFlagDistinguishesErrorFromNormalMessage() {
		GuiState state = new GuiState();
		assertEquals("", state.message());
		assertTrue(!state.isErrorMessage());

		state.setMessage("设置已保存");
		assertEquals("设置已保存", state.message());
		assertTrue(!state.isErrorMessage());

		state.setError("Batch Size 必须是整数");
		assertEquals("Batch Size 必须是整数", state.message());
		assertTrue(state.isErrorMessage());

		state.setMessage("连接成功");
		assertTrue(!state.isErrorMessage(), "普通消息应清掉错误标志");

		state.setError("连接失败");
		state.clearMessage();
		assertEquals("", state.message());
		assertTrue(!state.isErrorMessage());
	}

	@Test
	void lastErrorsIsDefensiveCopy() {
		GuiState state = new GuiState();
		List<String> src = new ArrayList<>();
		src.add("超时（>60s）");
		state.setLastErrors(src);
		src.add("后续修改不应影响快照");
		assertEquals(1, state.lastErrors().size());
		assertEquals("超时（>60s）", state.lastErrors().get(0));
		state.setLastErrors(null);
		assertTrue(state.lastErrors().isEmpty());
	}

	@Test
	void waitingForModelTracksStartAndClearsOnResponse() {
		GuiState state = new GuiState();
		assertTrue(!state.isWaitingForModel());
		assertEquals(0L, state.waitingSeconds());

		state.startTask("m", "model", 10);
		state.onModelRequest(60);
		assertTrue(state.isWaitingForModel());
		assertEquals(60, state.waitingTimeoutSeconds());
		assertTrue(state.waitingSinceMs() > 0L);
		assertTrue(state.waitingSeconds() >= 0L);

		state.onModelResponse();
		assertTrue(!state.isWaitingForModel());
		assertEquals(0L, state.waitingSeconds());

		state.onModelRequest(45);
		state.startTask("m2", "model", 5); // 新任务开始清掉旧等待
		assertTrue(!state.isWaitingForModel());
	}
}
