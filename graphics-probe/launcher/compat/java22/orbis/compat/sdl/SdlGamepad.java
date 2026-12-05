package orbis.compat.sdl;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The console's controller into the console's libSDL3 (orbis_sdl_gamepad_update, built with SDL in
 * graphics-probe/lwjgl/sdl), which presents it to Controlify as a virtual PS4 gamepad. The state comes
 * from the GLFW facade (orbis.graphics.Gamepad). Java 22+: the foreign function API.
 */
public final class SdlGamepad {
    // PS4 pad button bits (the GLFW facade's raw state) in SDL_GamepadButton order: face buttons, back/share (unused),
    // guide (the PS button stays with the system), start (options), stick clicks, shoulders, D-pad directions,
    // reserved extra buttons, then touchpad click.
    private static final int[] BUTTONS = {0x4000, 0x2000, 0x8000, 0x1000, 0, 0, 0x0008,
        0x0002, 0x0004, 0x0400, 0x0800, 0x0010, 0x0040, 0x0080, 0x0020,
        0, 0, 0, 0, 0, 0x100000};

    private static MethodHandle update, error, attachedId;
    private static SymbolLookup sdlLibrary;
    private static String lastReport = "";
    private static Method read;
    private static int retry;
    private static boolean lookupFailureReported;
    /** Reads in a row without a controller; the gamepad is detached only after DETACH_AFTER of them. */
    private static int missing;
    private static final int DETACH_AFTER = 60;
    private static final int[] state = new int[8];

    private SdlGamepad() {}

    /** Called before Controlify polls SDL. Resolves symbols from the same explicit library file Controlify loaded. */
    @SuppressWarnings("restricted")   // native access is the point; the runtime allows it for the game
    public static void tick(ClassLoader game) throws Throwable {
        if (update == null) {
            if (retry-- > 0) return;
            retry = 100;

            if (sdlLibrary == null) {
                String explicitLibrary = System.getProperty("dev.isxander.sdl.library");
                if (explicitLibrary == null || explicitLibrary.isBlank()) {
                    // Fallback for configurations which really did load SDL with System.loadLibrary.
                    sdlLibrary = SymbolLookup.loaderLookup();
                } else {
                    try {
                        // Controlify's FFM backend uses libraryLookup(path, Arena.global()) when this
                        // property is set. loaderLookup() cannot see those handle-scoped symbols.
                        sdlLibrary = SymbolLookup.libraryLookup(Path.of(explicitLibrary), Arena.global());
                        System.out.println("orbis-compat: opening SDL symbols from explicit library path: "
                                + explicitLibrary);
                    } catch (Exception | LinkageError failure) {
                        reportLookupFailure("could not open the configured SDL library: " + failure);
                        return;
                    }
                }
            }

            Optional<MemorySegment> symbol = sdlLibrary.find("orbis_sdl_gamepad_update");
            Optional<MemorySegment> errorSymbol = sdlLibrary.find("SDL_GetError");
            Optional<MemorySegment> idSymbol = sdlLibrary.find("orbis_sdl_gamepad_id");
            if (symbol.isEmpty() || errorSymbol.isEmpty() || idSymbol.isEmpty()) {
                reportLookupFailure("the SDL library does not expose all required Orbis gamepad symbols");
                return;
            }

            read = Class.forName("orbis.graphics.Gamepad", true, game).getMethod("read", int[].class);
            Linker linker = Linker.nativeLinker();
            update = linker.downcallHandle(symbol.get(), FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN,
                    ValueLayout.JAVA_BOOLEAN, ValueLayout.JAVA_INT, ValueLayout.JAVA_SHORT, ValueLayout.JAVA_SHORT,
                    ValueLayout.JAVA_SHORT, ValueLayout.JAVA_SHORT, ValueLayout.JAVA_SHORT, ValueLayout.JAVA_SHORT));
            error = linker.downcallHandle(errorSymbol.get(), FunctionDescriptor.of(ValueLayout.ADDRESS));
            attachedId = linker.downcallHandle(idSymbol.get(), FunctionDescriptor.of(ValueLayout.JAVA_INT));
            System.out.println("orbis-compat: the controller feeds SDL for Controlify");
        }
        boolean connected = (Boolean) read.invoke(null, (Object) state);
        // A controller that drops out for a moment stays attached, at rest, so Controlify does not see
        // it unplugged and plugged in again.
        if (connected) {
            missing = 0;
        } else if (++missing < DETACH_AFTER) {
            connected = true;
            state[1] = 0;
            state[2] = state[3] = state[4] = state[5] = 128;
            state[6] = state[7] = 0;
        }
        int buttons = 0;
        if (connected)
            for (int i = 0; i < BUTTONS.length; i++)
                if (BUTTONS[i] != 0 && (state[1] & BUTTONS[i]) != 0) buttons |= 1 << i;
        boolean fed = (boolean) update.invokeExact(connected, buttons, stick(state[2], connected), stick(state[3], connected),
                stick(state[4], connected), stick(state[5], connected), trigger(state[6], connected), trigger(state[7], connected));
        // One line whenever the controller's state towards SDL changes.
        int id = (int) attachedId.invokeExact();
        String report = !connected ? "no controller" : fed ? "attached as SDL joystick " + id : "not attached: " + sdlError();
        if (!report.equals(lastReport)) {
            lastReport = report;
            System.out.println("orbis-compat: SDL controller feed: " + report);
        }
    }

    private static void reportLookupFailure(String message) {
        if (!lookupFailureReported) {
            lookupFailureReported = true;
            System.err.println("orbis-compat: SDL controller symbol lookup failed: " + message);
        }
    }

    @SuppressWarnings("restricted")   // SDL_GetError returns a C string of unknown length
    private static String sdlError() throws Throwable {
        MemorySegment message = (MemorySegment) error.invokeExact();
        return message.equals(MemorySegment.NULL) ? "" : message.reinterpret(1024).getString(0);
    }

    /** 0..255 with 128 at rest, as SDL's -32768..32767. */
    static short stick(int raw, boolean connected) {
        if (!connected) return 0;
        return (short) Math.max(-32768, Math.min(32767, (raw - 128) * 257));
    }

    /** 0..255 as 0..32767. */
    static short trigger(int raw, boolean connected) {
        if (!connected) return 0;
        return (short) Math.min(32767, Math.max(0, raw) * 32767 / 255);
    }
}