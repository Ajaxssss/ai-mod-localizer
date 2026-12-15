package com.aimodlocalizer.ai;

import java.util.Optional;

/**
 * 敏感凭据（API key 等）存储抽象。
 *
 * <p>目的：API key 绝不落明文 JSON、绝不写进日志。生产实现应优先走操作系统凭据库——Windows 用
 * <b>DPAPI</b>（{@code CryptProtectData}/{@code CryptUnprotectData}），macOS 用 Keychain，Linux 用
 * libsecret / 0600 权限文件。Phase 3 只要求把接口留好 + 提供内存实现，DPAPI 太重就先不接入。</p>
 *
 * <h2>Windows DPAPI 后续接入点（供后续阶段实现）</h2>
 * <pre>
 * // 用 JNA 或 Panama/FFM 调用 crypt32.dll 的 CryptProtectData / CryptUnprotectData，
 * // 把加密后的 byte[] base64 存到 run/config 下的 .aiml-credentials 文件（权限仅当前用户）。
 * public final class WindowsCredentialStore implements CredentialStore {
 *     public Optional&lt;String&gt; get(String service, String account) { /* CryptUnprotectData 解密 * / }
 *     public void store(String service, String account, String secret) { /* CryptProtectData 加密后落盘 * / }
 * }
 * </pre>
 * 注意：DPAPI 的密文与“当前 Windows 用户”绑定，换用户/重装系统后无法解密，因此需提供“凭据失效→重新输入”的兜底。
 */
public interface CredentialStore {

	/**
	 * 读取凭据。
	 *
	 * @param service 服务标识（如 {@code ai-mod-localizer}）
	 * @param account 账号/提供商标识（如 {@code openai}）
	 * @return 凭据；不存在时返回 {@link Optional#empty()}
	 */
	Optional<String> get(String service, String account);

	/**
	 * 写入凭据（覆盖同名旧值）。
	 *
	 * @param service 服务标识
	 * @param account 账号/提供商标识
	 * @param secret  敏感值（API key）
	 */
	void store(String service, String account, String secret);

	/**
	 * 清除凭据。
	 */
	void clear(String service, String account);

	// ------------------------------------------------------------------
	// Phase 5 P7：持久化能力查询（默认不持久化，旧实现无需改动）
	// ------------------------------------------------------------------

	/**
	 * 本实现是否把凭据加密持久化到本机（重启后可读回）。
	 * 默认 {@code false}（如 {@link InMemoryCredentialStore} 仅会话内存）。
	 */
	default boolean isPersistent() {
		return false;
	}

	/**
	 * 最近一次读取/落盘失败的说明（人类可读，绝不含明文或密文凭据）；无错误时为空串。
	 */
	default String lastError() {
		return "";
	}

	/**
	 * 预热：提前把持久化凭据读入内存（可阻塞，应在后台线程调用）。默认 no-op。
	 */
	default void preload() {
	}
}
