package dev.thermalgovernor.telemetry.android;

import java.nio.ByteBuffer;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.SharedLibrary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.system.MemoryUtil.memAddress;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memGetInt;
import static org.lwjgl.system.MemoryUtil.memGetLong;
import static org.lwjgl.system.MemoryUtil.memUTF8;

class LibFfiBridgeTest {

	@Test
	void pointerArgumentIsStoredBehindAnAvaluePointer() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long manager = 0x1122334455667788L;
			PointerBuffer avalues = stack.mallocPointer(1);
			LibFfiBridge.preparePointerArgument(stack, avalues, 0, manager);

			long slot = avalues.get(0);
			assertNotEquals(0L, slot, "avalue entry must be a valid storage address");
			assertNotEquals(manager, slot, "avalue entry must not be the pointer value itself");
			assertEquals(manager, memGetLong(slot), "storage must contain the pointer value");
		}
	}

	@Test
	void int32ArgumentIsStoredBehindAnAvaluePointer() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer avalues = stack.mallocPointer(2);
			long manager = 0x0011223344556677L;
			LibFfiBridge.preparePointerArgument(stack, avalues, 0, manager);
			LibFfiBridge.prepareInt32Argument(stack, avalues, 1, 10);

			assertEquals(manager, memGetLong(avalues.get(0)));
			assertNotEquals(10L, avalues.get(1), "avalue entry must not be the int value itself");
			assertEquals(10, memGetInt(avalues.get(1)), "storage must contain the int value");
		}
	}

	@Test
	void nativeCallReceivesPointerArgumentValue() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		assumeTrue(os.contains("linux"), "native libc check only runs on Linux test hosts");
		assumeTrue(LibFfiBridge.isSupported(), "libffi native library is not available in this test environment");

		SharedLibrary libc = Library.loadNative("test", "libc.so.6");
		try {
			long atoi = libc.getFunctionAddress("atoi");
			assumeTrue(atoi != 0L, "atoi symbol not found");
			LibFfiBridge bridge = LibFfiBridge.create();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				// Churn the stack so a dangling ffi_type** vector would be overwritten.
				try (MemoryStack churn = MemoryStack.stackPush()) {
					churn.malloc(256).putInt(0, 0x5A5A5A5A);
				}
				ByteBuffer text = memUTF8("12345");
				try {
					int result = bridge.callInt32(atoi, memAddress(text));
					assertEquals(12345, result, "libffi must pass the pointer to the string as int fn(void*) argument");
				} finally {
					memFree(text);
				}
			} finally {
				bridge.close();
			}
		} finally {
			libc.close();
		}
	}

	@Test
	void floatingPointCallReceivesPointerAndReturnsFloat() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		assumeTrue(os.contains("linux"), "native libm check only runs on Linux test hosts");
		assumeTrue(LibFfiBridge.isSupported(), "libffi native library is not available in this test environment");

		SharedLibrary libm = Library.loadNative("test", "libm.so.6");
		try {
			long nanf = libm.getFunctionAddress("nanf");
			assumeTrue(nanf != 0L, "nanf symbol not found");
			LibFfiBridge bridge = LibFfiBridge.create();
			try {
				ByteBuffer tag = memUTF8("123");
				try {
					float result = bridge.callFloat(nanf, memAddress(tag), 0);
					assertTrue(Float.isNaN(result), "libffi must return the native float result");
				} finally {
					memFree(tag);
				}
			} finally {
				bridge.close();
			}
		} finally {
			libm.close();
		}
	}

	@Test
	void closeIsIdempotentAndCallsAfterCloseFail() {
		assumeTrue(LibFfiBridge.isSupported(), "libffi native library is not available in this test environment");
		LibFfiBridge bridge = LibFfiBridge.create();
		bridge.close();
		bridge.close();
		assertThrows(IllegalStateException.class, () -> bridge.callPointer(0L));
		assertThrows(IllegalStateException.class, () -> bridge.callInt32(0L, 0L));
		assertThrows(IllegalStateException.class, () -> bridge.callFloat(0L, 0L, 0));
		assertThrows(IllegalStateException.class, () -> bridge.callVoidWithPointer(0L, 0L));

		// A new bridge can still be created after cleanup.
		LibFfiBridge second = LibFfiBridge.create();
		second.close();
	}
}
