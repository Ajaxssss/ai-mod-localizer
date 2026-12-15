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

	/** UI 提示消息（如“连接成功/凭据已删除/配置非法”），切屏时由 {@link #clearMessage()} 清除。 */
	private volatile String message = "";
	/** 当前消息是否为错误（true 时界面用红色渲染）。 */
	private volatile boolean messageError = false;
	/** 最近一次翻译任务的错误明细（失败/超时/校验原因，最多保留若干条，供任务页展示）。 */
	private volatile java.util.List<String> lastErrors = java.util.List.of();
	/** Phase 5：后台扫描进行中标志（M1：界面显示「正在扫描 Mod…」）。 */
	private volatile boolean scanning = false;
	/** Phase 5：自动化通知横幅（「发现 N 个新 Mod… / 仅通知模式…」，列表页顶部展示；切屏/处理后清除）。 */
	private volatile String notice = "";
	/** 「正在等待模型响应」的计时起点（毫秒时间戳；0 = 当前未在等待）。用于任务页显示「已等待 Ns（单次超时 60s）」。 */
	private volatile long waitingSinceMs = 0L;
	/** 当前在途请求的单次超时秒数（0 = 未知）。 */
	private volatile int waitingTimeoutSeconds = 0;

	public Snapshot snapshot() {
		return snapshot;
	}

	public String message() {
		return message;
	}

	public void setMessage(String message) {
		this.message = message == null ? "" : message;
		this.messageError = false;
	}

	/** 设置一条错误消息（界面以红色显示），并清除普通消息标志。 */
	public void setError(String message) {
		this.message = message == null ? "" : message;
		this.messageError = true;
	}

	/** 当前消息是否为错误消息。 */
	public boolean isErrorMessage() {
		return messageError && !message.isEmpty();
	}

	public void clearMessage() {
		this.message = "";
		this.messageError = false;
	}

	public java.util.List<String> lastErrors() {
		return lastErrors;
	}

	public boolean isScanning() {
		return scanning;
	}

	public void setScanning(boolean scanning) {
		this.scanning = scanning;
	}

	/** Phase 5 自动化通知横幅文本（无则空串）。 */
	public String notice() {
		return notice;
	}

	public void setNotice(String notice) {
		this.notice = notice == null ? "" : notice;
	}

	public void clearNotice() {
		this.notice = "";
	}

	public void setLastErrors(java.util.List<String> errors) {
		this.lastErrors = errors == null ? java.util.List.of() : java.util.List.copyOf(errors);
	}

	/** 开始一个任务：记录 modId 与模型，清空计数，置 RUNNING。 */
	public void startTask(String modId, String model, int totalEntries) {
		int total = Math.max(0, totalEntries);
		waitingSinceMs = 0L;
		waitingTimeoutSeconds = 0;
		snapshot = new Snapshot(modId, 0, 0, total, 0, 0, model, Status.RUNNING);
	}

	// ------------------------------------------------------------------
	// 「正在等待模型响应」可见性（修复「翻译任务卡住无提示」）
	// ------------------------------------------------------------------

	/** 一次模型请求开始：记录等待起点与单次超时秒数。 */
	public void onModelRequest(int timeoutSeconds) {
		waitingTimeoutSeconds = Math.max(0, timeoutSeconds);
		waitingSinceMs = System.currentTimeMillis();
	}

	/** 一次模型请求结束（成功/超时/失败/取消/拆批）：清除等待计时。 */
	public void onModelResponse() {
		waitingSinceMs = 0L;
	}

	/** 当前是否有在途模型请求在等待响应。 */
	public boolean isWaitingForModel() {
		return waitingSinceMs > 0L;
	}

	/** 等待起点（毫秒时间戳；未等待时为 0）。 */
	public long waitingSinceMs() {
		return waitingSinceMs;
	}

	/** 当前在途请求的单次超时秒数（未知为 0）。 */
	public int waitingTimeoutSeconds() {
		return waitingTimeoutSeconds;
	}

	/** 已等待的秒数（未在等待时为 0）。 */
	public long waitingSeconds() {
		long since = waitingSinceMs;
		return since <= 0L ? 0L : Math.max(0L, (System.currentTimeMillis() - since) / 1000L);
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
