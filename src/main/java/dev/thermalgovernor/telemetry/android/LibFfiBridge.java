package dev.thermalgovernor.telemetry.android;

import java.nio.ByteBuffer;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.system.libffi.LibFFI;

import static org.lwjgl.system.MemoryUtil.memAddress;

/**
 * Thin wrapper around LWJGL's libffi bindings, used to call C functions that have no JNI
 * bindings, such as the Android NDK thermal API.
 *
 * <p>libffi itself is a native library. If a launcher does not ship it, {@link #isSupported()}
 * stays {@code false} and the provider reports that thermal telemetry is unavailable instead of
 * pretending to work.</p>
 */
public final class LibFfiBridge {
	private static Boolean supported;

	private final FFICIF cifPointer;
	private final FFICIF cifInt32;
	private final FFICIF cifFloat;
	private final FFICIF cifVoidPointer;

	private LibFfiBridge(FFICIF cifPointer, FFICIF cifInt32, FFICIF cifFloat, FFICIF cifVoidPointer) {
		this.cifPointer = cifPointer;
		this.cifInt32 = cifInt32;
		this.cifFloat = cifFloat;
		this.cifVoidPointer = cifVoidPointer;
	}

	/**
	 * @return whether the libffi native library could be loaded
	 */
	public static boolean isSupported() {
		Boolean cached = supported;
		if (cached != null) {
			return cached;
		}
		boolean result;
		try {
			// Touch LibFFI so its static initializer loads the native library.
			result = LibFFI.FFI_OK == 0;
		} catch (Throwable throwable) {
			result = false;
		}
		supported = result;
		return result;
	}

	public static String unsupportedReason() {
		return "libffi native library is not available in this launcher, so the Android NDK thermal API cannot be called";
	}

	/**
	 * Creates the call interfaces used by the thermal provider.
	 *
	 * @throws IllegalStateException when libffi is not usable
	 */
	public static LibFfiBridge create() {
		if (!isSupported()) {
			throw new IllegalStateException(unsupportedReason());
		}
		FFICIF pointer = FFICIF.malloc();
		FFICIF int32 = FFICIF.malloc();
		FFICIF float32 = FFICIF.malloc();
		FFICIF voidPointer = FFICIF.malloc();
		LibFfiBridge bridge = new LibFfiBridge(pointer, int32, float32, voidPointer);
		bridge.prepare();
		return bridge;
	}

	private void prepare() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			prepare(pointer(), 0, LibFFI.ffi_type_pointer, stack);
			prepare(int32(), 1, LibFFI.ffi_type_sint32, stack);
			prepare(float32(), 2, LibFFI.ffi_type_float, stack);
			// AThermal_releaseManager returns void and takes one pointer argument.
			prepare(voidPointer(), 1, LibFFI.ffi_type_void, stack);
		}
	}

	private static void prepare(FFICIF cif, int argumentCount, FFIType returnType, MemoryStack stack) {
		PointerBuffer argumentTypes = stack.mallocPointer(argumentCount);
		for (int i = 0; i < argumentCount; i++) {
			argumentTypes.put(i, LibFFI.ffi_type_pointer.address());
		}
		int status = LibFFI.ffi_prep_cif(cif, LibFFI.FFI_DEFAULT_ABI, returnType, argumentTypes);
		if (status != LibFFI.FFI_OK) {
			throw new IllegalStateException("ffi_prep_cif failed with status " + status);
		}
	}

	/** Calls {@code void* fn()} and returns the pointer (0 when null). */
	public long callPointer(long functionAddress) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer result = stack.malloc(8);
			LibFFI.ffi_call(cifPointer, functionAddress, result, null);
			return result.getLong(0);
		}
	}

	/** Calls {@code int fn(void*)}. */
	public int callInt32(long functionAddress, long argument) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer arguments = stack.mallocPointer(1);
			arguments.put(0, argument);
			ByteBuffer result = stack.malloc(8);
			LibFFI.ffi_call(cifInt32, functionAddress, result, arguments);
			return result.getInt(0);
		}
	}

	/** Calls {@code float fn(void*, int)}. */
	public float callFloat(long functionAddress, long argument, int forecastSeconds) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer forecast = stack.malloc(4);
			forecast.putInt(0, forecastSeconds);
			PointerBuffer arguments = stack.mallocPointer(2);
			arguments.put(0, argument);
			arguments.put(1, memAddress(forecast));
			ByteBuffer result = stack.malloc(8);
			LibFFI.ffi_call(cifFloat, functionAddress, result, arguments);
			return result.getFloat(0);
		}
	}

	/** Calls {@code void fn(void*)}; used for {@code AThermal_releaseManager}. */
	public void callVoidWithPointer(long functionAddress, long argument) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer arguments = stack.mallocPointer(1);
			arguments.put(0, argument);
			LibFFI.ffi_call(cifVoidPointer, functionAddress, null, arguments);
		}
	}

	private FFICIF pointer() {
		return cifPointer;
	}

	private FFICIF int32() {
		return cifInt32;
	}

	private FFICIF float32() {
		return cifFloat;
	}

	private FFICIF voidPointer() {
		return cifVoidPointer;
	}

	public void close() {
		cifPointer.free();
		cifInt32.free();
		cifFloat.free();
		cifVoidPointer.free();
	}
}
