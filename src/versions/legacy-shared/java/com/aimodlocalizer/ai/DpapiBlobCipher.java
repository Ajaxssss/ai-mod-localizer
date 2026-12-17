package com.aimodlocalizer.ai;

/**
 * legacy（Java 17/21）降级实现：旧版档案不编译 JDK 25 FFM 的 DPAPI 实现，
 * {@link #tryCreate()} 恒返回 {@code null}，{@link FileCredentialStore#create} 自动降级为内存凭据存储
 * （API Key 仅本次会话有效，重启需重新输入）。
 */
public final class DpapiBlobCipher implements BlobCipher {

	private DpapiBlobCipher() {
	}

	/**
	 * legacy 档案恒返回 {@code null}（无 DPAPI 支持）。
	 *
	 * @return 恒为 {@code null}
	 */
	public static DpapiBlobCipher tryCreate() {
		return null;
	}

	@Override
	public byte[] seal(byte[] plain) {
		throw new UnsupportedOperationException("DPAPI 仅在 Java 25 / 26.x 档案可用");
	}

	@Override
	public byte[] open(byte[] sealed) {
		throw new UnsupportedOperationException("DPAPI 仅在 Java 25 / 26.x 档案可用");
	}
}
