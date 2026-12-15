package com.aimodlocalizer.ai;

/**
 * 二进制密文封装器抽象：用于 P7 本机持久化凭据（生产实现为 Windows DPAPI {@link DpapiBlobCipher}，测试用假实现）。
 *
 * <p>约定：{@link #seal(byte[])} 的输出只能由同一 Windows 用户在同一台机器上 {@link #open(byte[])} 还原；
 * 任何异常都向上抛出（由 {@link FileCredentialStore} 兜底为「凭据失效，需重新输入」）。</p>
 */
public interface BlobCipher {

	/** 加密明文（如凭据 JSON 的 UTF-8 字节）。 */
	byte[] seal(byte[] plain) throws Exception;

	/** 解密密文；密文损坏/来自其他用户或机器时抛异常。 */
	byte[] open(byte[] sealed) throws Exception;
}
