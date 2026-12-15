package com.aimodlocalizer.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Windows DPAPI（JDK 25 FFM）真实加解密测试：仅 Windows 启用，DPAPI 不可用时跳过。 */
@EnabledOnOs(OS.WINDOWS)
class DpapiBlobCipherTest {

	@Test
	void sealAndOpenRoundTripWithRealDpapi() throws Exception {
		DpapiBlobCipher cipher = DpapiBlobCipher.tryCreate();
		assumeTrue(cipher != null, "DPAPI 不可用（非 x64 或 crypt32.dll 符号缺失），跳过");

		byte[] plain = "{\"service\":\"ai_mod_localizer\",\"account\":\"openai\",\"secret\":\"sk-test-roundtrip\"}"
				.getBytes(StandardCharsets.UTF_8);
		byte[] sealed = cipher.seal(plain);
		assertNotNull(sealed);
		assertFalse(Arrays.equals(plain, sealed), "密文不得等于明文");
		assertFalse(new String(sealed, StandardCharsets.ISO_8859_1).contains("sk-test-roundtrip"));

		byte[] opened = cipher.open(sealed);
		assertArrayEquals(plain, opened, "DPAPI 解密应还原原文");
	}

	@Test
	void tamperedCiphertextFailsToOpen() throws Exception {
		DpapiBlobCipher cipher = DpapiBlobCipher.tryCreate();
		assumeTrue(cipher != null);
		byte[] sealed = cipher.seal("secret-payload".getBytes(StandardCharsets.UTF_8));
		byte[] tampered = sealed.clone();
		tampered[tampered.length / 2] ^= 0x01;
		assertThrows(Exception.class, () -> cipher.open(tampered), "被篡改的密文不得解出原文");
	}

	@Test
	void tryCreateIsSafeOnThisPlatform() {
		// 不 assume：验证 tryCreate() 任何情况下都不抛异常（非 Windows 返回 null）
		DpapiBlobCipher cipher = DpapiBlobCipher.tryCreate();
		if (cipher != null) {
			assertTrue(System.getProperty("os.name", "").toLowerCase().contains("win"));
		}
	}
}
