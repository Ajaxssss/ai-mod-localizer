package com.aimodlocalizer.gui;

/**
 * 线程安全的翻译进度快照（供后台写、渲染线程读）。
 *
 * <p>实现方式：所有状态打包进一个不可变 {@link Snapshot} record，用单个 {@code volatile} 引用原子发布；
 * 后台线程每次更新都会整体替换快照，渲染线程读到的永远是一个自洽的一致快照（不存在“读到一半”的撕裂状态）。
 * 本类不依赖 Minecraft，可单测。</p>
 */
public final class GuiState {

	/** 翻译任务状态。 */
	public enum Status {
		IDLE,
		RUNNING,
		PAUSED,
		CANCELLED,
		DONE,
		FAILED
	}

	/**
	 * 一次进度的不可变快照。
	 *
	 * @param currentModId     当前翻译的 Mod id（无任务时为空串）
	 * @param currentBatch     当前批次序号（1-based；0 表示尚未开始任何批次）
	 * @param batchCount       总批次数（0 表示未知/无批次）
	 * @param totalEntries     总条目数
	 * @param completedEntries 已成功完成条目数（缓存命中 + AI 新译）
	 * @param failedEntries    失败条目数
	 * @param currentModel     当前使用的模型名
	 * @param status           任务状态
	 */
	public record Snapshot(
			String currentModId,
			int currentBatch,
			int batchCount,
			int totalEntries,
			int completedEntries,
			int failedEntries,
			String currentModel,
			Status status) {

		public Snapshot {
			currentModId = currentModId == null ? "" : currentModId;
			currentModel = currentModel == null ? "" : currentModel;
		}

		public static Snapshot idle() {
			return new Snapshot("", 0, 0, 0, 0, 0, "", Status.IDLE);
		}
	}

	private volatile Snapshot snapshot = Snapshot.idle();

	/** 一次性 UI 提示消息（如“连接成功/凭据已删除”），由 Screen 读取后自行清除。 */
	private volatile String message = "";

	public Snapshot snapshot() {
		return snapshot;
	}

	public String message() {
		return message;
	}

	public void setMessage(String message) {
		this.message = message == null ? "" : message;
	}

	public void clearMessage() {
		this.message = "";
	}

	/** 开始一个任务：记录 modId 与模型，清空计数，置 RUNNING。 */
	public void startTask(String modId, String model, int totalEntries) {
		int total = Math.max(0, totalEntries);
		snapshot = new Snapshot(modId, 0, 0, total, 0, 0, model, Status.RUNNING);
	}

	/** 只更新状态（保留其余字段）。 */
	public void setStatus(Status status) {
		Snapshot s = snapshot;
		snapshot = new Snapshot(s.currentModId(), s.currentBatch(), s.batchCount(),
				s.totalEntries(), s.completedEntries(), s.failedEntries(), s.currentModel(), status);
	}

	/** 每批完成后的进度更新（由 TranslationManager 的后台线程调用）。 */
	public void onBatchProgress(String modId, int batchIndex, int batchCount, int completed, int total, int failed) {
		int t = Math.max(0, total);
		int c = Math.max(0, Math.min(completed, t));
		int f = Math.max(0, failed);
		snapshot = new Snapshot(modId, Math.max(0, batchIndex), Math.max(0, batchCount),
				t, c, f, snapshot.currentModel(), snapshot.status());
	}

	/** 更新当前模型名（保留其余字段）。 */
	public void setModel(String model) {
		Snapshot s = snapshot;
		snapshot = new Snapshot(s.currentModId(), s.currentBatch(), s.batchCount(),
				s.totalEntries(), s.completedEntries(), s.failedEntries(), model == null ? "" : model, s.status());
	}

	/** 重置为空闲状态。 */
	public void reset() {
		snapshot = Snapshot.idle();
	}
}
