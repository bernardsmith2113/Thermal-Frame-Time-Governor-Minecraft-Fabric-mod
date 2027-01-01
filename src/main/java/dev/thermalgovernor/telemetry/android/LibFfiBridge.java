package dev.thermalgovernor.telemetry.android;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.system.libffi.LibFFI;

import static org.lwjgl.system.MemoryUtil.memAddress;
import static org.lwjgl.system.MemoryUtil.memAllocPointer;
import static org.lwjgl.system.MemoryUtil.memFree;

/**
 * Thin wrapper around LWJGL's libffi bindings, used to call C functions that have no JNI
 * bindings, such as the Android NDK thermal API.
 *
 * <p>libffi itself is a native library. If a launcher does not ship it, {@link #isSupported()}
 * stays {@code false} and the provider reports that thermal telemetry is unavailable instead of
 * pretending to work.</p>
 *
 * <p>Two libffi rules are easy to get wrong and are handled here explicitly:</p>
 * <ul>
 *   <li>{@code ffi_prep_cif} keeps the {@code ffi_type **} array pointer inside the
 *       {@code ffi_cif}. That array is therefore allocated on the native heap and kept until
 *       {@link #close()}.</li>
 *   <li>{@code ffi_call} takes an array of pointers to argument-value storage, not the argument
 *       values themselves. For a {@code void*} argument the array entry must point to a memory
 *       location that holds the pointer value.</li>
 * </ul>
 */
public final class LibFfiBridge {
	private static Boolean supported;

	private final FFICIF cifPointer;
	private final FFICIF cifInt32;
	private final FFICIF cifFloat;
	private final FFICIF cifVoidPointer;

	// Native-heap argument-type vectors. ffi_cif stores these pointers, so they must live as
	// long as the CIF. Null when the function takes no arguments.
	private final PointerBuffer pointerArgTypes;
	private final PointerBuffer int32ArgTypes;
	private final PointerBuffer floatArgTypes;
	private final PointerBuffer voidPointerArgTypes;

	private boolean closed;

	private LibFfiBridge(FFICIF cifPointer, FFICIF cifInt32, FFICIF cifFloat, FFICIF cifVoidPointer,
			PointerBuffer pointerArgTypes, PointerBuffer int32ArgTypes, PointerBuffer floatArgTypes,
			PointerBuffer voidPointerArgTypes) {
		this.cifPointer = cifPointer;
		this.cifInt32 = cifInt32;
		this.cifFloat = cifFloat;
		this.cifVoidPointer = cifVoidPointer;
		this.pointerArgTypes = pointerArgTypes;
		this.int32ArgTypes = int32ArgTypes;
		this.floatArgTypes = floatArgTypes;
		this.voidPointerArgTypes = voidPointerArgTypes;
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
	 * @throws IllegalStateException when libffi is not usable or a call interface cannot be prepared
	 */
	public static LibFfiBridge create() {
		if (!isSupported()) {
			throw new IllegalStateException(unsupportedReason());
		}
		FFICIF pointer = null;
		FFICIF int32 = null;
		FFICIF float32 = null;
		FFICIF voidPointer = null;
		PointerBuffer pointerTypes = null;
		PointerBuffer int32Types = null;
		PointerBuffer floatTypes = null;
		PointerBuffer voidPointerTypes = null;
		try {
			pointer = FFICIF.malloc();
			int32 = FFICIF.malloc();
			float32 = FFICIF.malloc();
			voidPointer = FFICIF.malloc();

			// void* fn(): no arguments.
			pointerTypes = null;
			// int fn(void*): one pointer argument.
			int32Types = pointerTypeVector(1);
			// float fn(void*, int): one pointer argument, one 32-bit int argument.
			floatTypes = pointerTypeVector(2);
			floatTypes.put(1, LibFFI.ffi_type_sint32.address());
			// void fn(void*): one pointer argument.
			voidPointerTypes = pointerTypeVector(1);

			int status = LibFFI.ffi_prep_cif(pointer, LibFFI.FFI_DEFAULT_ABI, LibFFI.ffi_type_pointer, pointerTypes);
			checkStatus("ffi_prep_cif(void*)", status);
			status = LibFFI.ffi_prep_cif(int32, LibFFI.FFI_DEFAULT_ABI, LibFFI.ffi_type_sint32, int32Types);
			checkStatus("ffi_prep_cif(int(void*))", status);
			status = LibFFI.ffi_prep_cif(float32, LibFFI.FFI_DEFAULT_ABI, LibFFI.ffi_type_float, floatTypes);
			checkStatus("ffi_prep_cif(float(void*,int))", status);
			status = LibFFI.ffi_prep_cif(voidPointer, LibFFI.FFI_DEFAULT_ABI, LibFFI.ffi_type_void, voidPointerTypes);
			checkStatus("ffi_prep_cif(void(void*))", status);

			return new LibFfiBridge(pointer, int32, float32, voidPointer,
					pointerTypes, int32Types, floatTypes, voidPointerTypes);
		} catch (Throwable throwable) {
			freeCif(pointer);
			freeCif(int32);
			freeCif(float32);
			freeCif(voidPointer);
			freePointerBuffer(pointerTypes);
			freePointerBuffer(int32Types);
			freePointerBuffer(floatTypes);
			freePointerBuffer(voidPointerTypes);
			if (throwable instanceof IllegalStateException illegalState) {
				throw illegalState;
			}
			throw new IllegalStateException("libffi call interface preparation failed: " + throwable.getMessage(), throwable);
		}
	}

	private static PointerBuffer pointerTypeVector(int argumentCount) {
		PointerBuffer types = memAllocPointer(argumentCount);
		for (int i = 0; i < argumentCount; i++) {
			types.put(i, LibFFI.ffi_type_pointer.address());
		}
		return types;
	}

	private static void checkStatus(String label, int status) {
		if (status != LibFFI.FFI_OK) {
			throw new IllegalStateException(label + " failed with status " + status);
		}
	}

	private void ensureOpen() {
		if (closed) {
			throw new IllegalStateException("LibFfiBridge is closed");
		}
	}

	/** Calls {@code void* fn()} and returns the pointer (0 when null). */
	public long callPointer(long functionAddress) {
		ensureOpen();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer result = stack.malloc(8);
			LibFFI.ffi_call(cifPointer, functionAddress, result, null);
			return result.getLong(0);
		}
	}

	/** Calls {@code int fn(void*)}. */
	public int callInt32(long functionAddress, long argument) {
		ensureOpen();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer arguments = stack.mallocPointer(1);
			preparePointerArgument(stack, arguments, 0, argument);
			ByteBuffer result = stack.malloc(8);
			LibFFI.ffi_call(cifInt32, functionAddress, result, arguments);
			return result.getInt(0);
		}
	}

	/** Calls {@code float fn(void*, int)}. */
	public float callFloat(long functionAddress, long argument, int forecastSeconds) {
		ensureOpen();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer arguments = stack.mallocPointer(2);
			preparePointerArgument(stack, arguments, 0, argument);
			prepareInt32Argument(stack, arguments, 1, forecastSeconds);
			ByteBuffer result = stack.malloc(8);
			LibFFI.ffi_call(cifFloat, functionAddress, result, arguments);
			return result.getFloat(0);
		}
	}

	/** Calls {@code void fn(void*)}; used for {@code AThermal_releaseManager}. */
	public void callVoidWithPointer(long functionAddress, long argument) {
		ensureOpen();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer arguments = stack.mallocPointer(1);
			preparePointerArgument(stack, arguments, 0, argument);
			LibFFI.ffi_call(cifVoidPointer, functionAddress, null, arguments);
		}
	}

	/**
	 * Stores a pointer value in stack memory and puts the address of that storage into the
	 * {@code avalue} vector at {@code index}. libffi expects {@code avalue[i]} to point to the
	 * argument value, not to be the value itself.
	 */
	static void preparePointerArgument(MemoryStack stack, PointerBuffer avalues, int index, long value) {
		PointerBuffer storage = stack.mallocPointer(1);
		storage.put(0, value);
		avalues.put(index, memAddress(storage));
	}

	/** Stores a 32-bit int argument value and puts the address of its storage into {@code avalues}. */
	static void prepareInt32Argument(MemoryStack stack, PointerBuffer avalues, int index, int value) {
		IntBuffer storage = stack.mallocInt(1);
		storage.put(0, value);
		avalues.put(index, memAddress(storage));
	}

	public void close() {
		if (closed) {
			return;
		}
		closed = true;
		freeCif(cifPointer);
		freeCif(cifInt32);
		freeCif(cifFloat);
		freeCif(cifVoidPointer);
		freePointerBuffer(pointerArgTypes);
		freePointerBuffer(int32ArgTypes);
		freePointerBuffer(floatArgTypes);
		freePointerBuffer(voidPointerArgTypes);
	}

	private static void freeCif(FFICIF cif) {
		if (cif != null) {
			try {
				cif.free();
			} catch (Throwable ignored) {
				// Best effort cleanup.
			}
		}
	}

	private static void freePointerBuffer(PointerBuffer buffer) {
		if (buffer != null) {
			try {
				memFree(buffer);
			} catch (Throwable ignored) {
				// Best effort cleanup.
			}
		}
	}
}
