package com.aimodlocalizer.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P7：{@link FileCredentialStore} 测试（用假 {@link BlobCipher}，纯 Java 不依赖 Windows）。
 * 覆盖：存取往返、重启重建读回、文件内容绝无明文、篡改摘要隔离为 .corrupt.bak、落盘失败内存兜底、clear 删除文件。
 */
class FileCredentialStoreTest {

	/** 假 cipher：把字节反转并 XOR 0x5A 作为「密文」，可模拟解密失败/加密失败。 */
	static class FakeCipher implements BlobCipher {
		volatile boolean failSeal = false;
		volatile boolean failOpen = false;

		@Override
		public byte[] seal(byte[] plain) throws Exception {
			if (failSeal) {
				throw new IllegalStateException("fake seal failure");
			}
			byte[] out = new byte[plain.length];
			for (int i = 0; i < plain.length; i++) {
				out[i] = (byte) (plain[plain.length - 1 - i] ^ 0x5A);
			}
			return out;
		}

		@Override
		public byte[] open(byte[] sealed) throws Exception {
			if (failOpen) {
				throw new IllegalStateException("fake DPAPI decrypt failure");
			}
			byte[] out = new byte[sealed.length];
			for (int i = 0; i < sealed.length; i++) {
				out[i] = (byte) (sealed[sealed.length - 1 - i] ^ 0x5A);
			}
			return out;
		}
	}

	@Test
	void storeGetClearRoundTrip(@TempDir Path dir) {
		Path file = dir.resolve("credentials.dat");
		FileCredentialStore store = new FileCredentialStore(file, new FakeCipher());
		assertTrue(store.isPersistent());
		assertTrue(store.get("ai_mod_localizer", "openai").isEmpty());

		store.store("ai_mod_localizer", "openai", "sk-secret-123");
		assertEquals("sk-secret-123", store.get("ai_mod_localizer", "openai").orElseThrow());
		assertTrue(Files.isRegularFile(file));
		assertTrue(store.isPersistedOk(), store.lastError());

		store.clear("ai_mod_localizer", "openai");
		assertTrue(store.get("ai_mod_localizer", "openai").isEmpty());
		assertFalse(Files.exists(file), "clear 后内存为空应删除凭据文件");
	}

	@Test
	void fileNeverContainsPlaintextSecretOrJson(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("credentials.dat");
		FileCredentialStore store = new FileCredentialStore(file, new FakeCipher());
		store.store("ai_mod_localizer", "openai", "sk-plain-secret-XYZ");
		byte[] bytes = Files.readAllBytes(file);
		String text = new String(bytes, StandardCharsets.ISO_8859_1);
		assertFalse(text.contains("sk-plain-secret"), "文件绝不得含明文 key");
		assertFalse(text.toLowerCase().contains("openai"), "密文不应含明文账号/JSON 结构");
		assertFalse(text.contains("secret"));
		// 魔数在文件头
		assertTrue(new String(bytes, 0, FileCredentialStore.MAGIC.length(), StandardCharsets.US_ASCII)
				.equals(FileCredentialStore.MAGIC));
	}

	@Test
	void newStoreAfterRestartReadsPersistedCredential(@TempDir Path dir) {
		Path file = dir.resolve("credentials.dat");
		new FileCredentialStore(file, new FakeCipher()).store("ai_mod_localizer", "openai", "sk-restart");

		// 模拟重启：全新 store 实例（同 cipher 等价同 Windows 用户）
		FileCredentialStore reopened = new FileCredentialStore(file, new FakeCipher());
		assertEquals("sk-restart", reopened.get("ai_mod_localizer", "openai").orElseThrow());
		assertTrue(reopened.lastError().isEmpty());
	}

	@Test
	void tamperedCiphertextIsQuarantinedAndMemoryCleared(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("credentials.dat");
		FileCredentialStore store = new FileCredentialStore(file, new FakeCipher());
		store.store("ai_mod_localizer", "openai", "sk-a");
		byte[] bytes = Files.readAllBytes(file);
		bytes[bytes.length - 1] ^= 0xFF; // 篡改密文（摘要不符）
		Files.write(file, bytes);

		FileCredentialStore reopened = new FileCredentialStore(file, new FakeCipher());
		assertFalse(reopened.get("ai_mod_localizer", "openai").isPresent(), "损坏凭据不得读出");
		assertFalse(reopened.lastError().isEmpty());
		assertFalse(Files.exists(file), "原凭据文件应被移走隔离");
		assertTrue(Files.isRegularFile(reopened.corruptBackupPath()), "应保留 .corrupt.bak");
		assertFalse(reopened.lastError().contains("sk-a"), "错误信息不得含明文 key");
	}

	@Test
	void badMagicOrDecryptFailureAlsoQuarantines(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("credentials.dat");
		FileCredentialStore good = new FileCredentialStore(file, new FakeCipher());
		good.store("ai_mod_localizer", "openai", "sk-b");
		// 同文件换「不同用户」的 cipher → 解密失败
		FileCredentialStore otherUser = new FileCredentialStore(file, new FakeCipher() {
			@Override
			public byte[] open(byte[] sealed) {
				throw new IllegalStateException("DPAPI 解密失败（不同用户）");
			}
		});
		assertTrue(otherUser.get("ai_mod_localizer", "openai").isEmpty());
		assertTrue(Files.isRegularFile(otherUser.corruptBackupPath()));
		assertFalse(Files.exists(file));

		// 坏魔数
		Files.writeString(file, "NOTMAGIC-1234567890-abcdefghijklmnopqrstuvwxyz");
		FileCredentialStore badMagic = new FileCredentialStore(file, new FakeCipher());
		assertTrue(badMagic.get("x", "y").isEmpty());
		assertFalse(Files.exists(file));
	}

	@Test
	void persistFailureStillKeepsMemoryWorking(@TempDir Path dir) {
		Path file = dir.resolve("credentials.dat");
		FakeCipher cipher = new FakeCipher();
		FileCredentialStore store = new FileCredentialStore(file, cipher);
		cipher.failSeal = true; // 使落盘失败
		store.store("ai_mod_localizer", "openai", "sk-in-memory");
		assertFalse(store.isPersistedOk());
		assertFalse(store.lastError().isEmpty());
		assertFalse(store.lastError().contains("sk-in-memory"), "错误信息不得含 key");
		assertEquals("sk-in-memory", store.get("ai_mod_localizer", "openai").orElseThrow(), "落盘失败仍应内存可用");
		assertFalse(Files.exists(file));
	}

	@Test
	void multipleAccountsAndSortedPersistence(@TempDir Path dir) {
		Path file = dir.resolve("credentials.dat");
		FileCredentialStore store = new FileCredentialStore(file, new FakeCipher());
		store.store("ai_mod_localizer", "openai", "k1");
		store.store("other_service", "acct", "k2");
		FileCredentialStore reopened = new FileCredentialStore(file, new FakeCipher());
		assertEquals("k1", reopened.get("ai_mod_localizer", "openai").orElseThrow());
		assertEquals("k2", reopened.get("other_service", "acct").orElseThrow());
		reopened.clear("ai_mod_localizer", "openai");
		assertTrue(Files.exists(file), "仍有其它凭据时不应删除文件");
		FileCredentialStore again = new FileCredentialStore(file, new FakeCipher());
		assertTrue(again.get("ai_mod_localizer", "openai").isEmpty());
		assertEquals("k2", again.get("other_service", "acct").orElseThrow());
	}

	@Test
	void createFallsBackToInMemoryWhenDpapiUnavailable(@TempDir Path dir) {
		// 在非 Windows CI/测试环境 tryCreate() 返回 null → 工厂返回内存实现（不崩溃、isPersistent=false）
		CredentialStore s = FileCredentialStore.create(dir.resolve("credentials.dat"));
		assertTrue(s instanceof InMemoryCredentialStore || s instanceof FileCredentialStore);
		if (DpapiBlobCipher.tryCreate() == null) {
			assertFalse(s.isPersistent());
			s.store("ai_mod_localizer", "openai", "k");
			assertEquals("k", s.get("ai_mod_localizer", "openai").orElseThrow());
			assertNotEquals(null, s.lastError());
		}
	}
}
