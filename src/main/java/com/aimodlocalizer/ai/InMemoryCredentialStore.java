package com.aimodlocalizer.ai;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版 {@link CredentialStore}（进程存活期内有效，<b>不落盘</b>）。
 *
 * <p><b>安全警告</b>：本实现只把凭据保存在内存 {@code ConcurrentHashMap} 中，进程退出即丢失，也不会写入
 * 任何文件——这是 Phase 3 的保底方案，符合“不落明文”的最低要求。生产环境应替换为 Windows DPAPI 实现，
 * 接入点见 {@link CredentialStore} 类注释。</p>
 */
public final class InMemoryCredentialStore implements CredentialStore {

	private final ConcurrentHashMap<String, String> secrets = new ConcurrentHashMap<>();

	private static String key(String service, String account) {
		return service + "\u0000" + account;
	}

	@Override
	public Optional<String> get(String service, String account) {
		String value = secrets.get(key(service, account));
		return value == null ? Optional.empty() : Optional.of(value);
	}

	@Override
	public void store(String service, String account, String secret) {
		secrets.put(key(service, account), secret == null ? "" : secret);
	}

	@Override
	public void clear(String service, String account) {
		secrets.remove(key(service, account));
	}
}
