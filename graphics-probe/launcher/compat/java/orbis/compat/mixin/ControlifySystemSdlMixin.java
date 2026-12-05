package orbis.compat.mixin;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Controlify 4 uses SDL's FFM bindings. On Orbis, Linker.defaultLookup() fails because the
 * runtime has no default native-library handle. Point the bindings directly at Cyrene's
 * packaged SDL3 PRX before Controlify creates its SDL instance. The LWJGL native directory
 * is selected from the validated graphics bundle by GpuLaunch, so this also works with a
 * non-default bundle root.
 */
@Pseudo
@Mixin(targets = "dev.isxander.controlify.impl.driver.sdl.SDLNativesLoader", remap = false)
public abstract class ControlifySystemSdlMixin {
    @Inject(method = "load", at = @At("HEAD"), remap = false)
    private static void orbis$configureExplicitSdlPath(CallbackInfoReturnable<Object> info) {
        String lwjglDirectory = System.getProperty("org.lwjgl.librarypath");
        if (lwjglDirectory == null || lwjglDirectory.isEmpty()) {
            System.err.println("orbis-compat: cannot locate SDL3: org.lwjgl.librarypath is not set");
            return;
        }
        Path directory = Paths.get(lwjglDirectory).toAbsolutePath().normalize();
        Path library = directory.getParent() == null ? null : directory.getParent().resolve("libSDL3.so");
        if (library == null || !Files.isRegularFile(library)) {
            System.err.println("orbis-compat: SDL3 library not found beside LWJGL natives: " + library);
            return;
        }
        System.setProperty("dev.isxander.sdl.library", library.toString());
        System.out.println("orbis-compat: configured SDL FFM explicit library path: " + library);
        orbis$reportBundleIdentity(library, directory);
    }

    /**
     * Verify the deployed SDL bytes using the runtime manifest. build-info.json is intentionally
     * excluded from the installed package as build-only metadata; graphics-bundle.json is retained.
     */
    private static void orbis$reportBundleIdentity(Path library, Path lwjglDirectory) {
        try {
            Path libRoot = lwjglDirectory.getParent();
            Path bundleRoot = libRoot == null ? null : libRoot.getParent();
            if (bundleRoot == null) {
                System.err.println("orbis-compat: cannot resolve graphics bundle root from " + lwjglDirectory);
                return;
            }
            Path manifest = bundleRoot.resolve("graphics-bundle.json");
            if (!Files.isRegularFile(manifest)) {
                System.err.println("orbis-compat: graphics-bundle.json is missing under " + bundleRoot);
                return;
            }
            String manifestJson = new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8);
            String expected = orbis$jsonStringAfter(manifestJson, "\"lib/libSDL3.so\"", 0);
            String actual = orbis$sha256(library);
            boolean matches = expected != null && expected.equalsIgnoreCase(actual);
            System.out.println("orbis-compat: SDL bundle identity: size=" + Files.size(library)
                    + " sha256=" + actual + " manifest_sha256=" + expected
                    + " manifest_match=" + matches);
            if (!matches) {
                System.err.println("orbis-compat: loaded SDL3 does not match graphics-bundle.json");
            }
        } catch (Throwable failure) {
            System.err.println("orbis-compat: cannot verify SDL bundle identity: " + failure);
        }
    }

    private static String orbis$jsonStringAfter(String json, String marker, int start) {
        int field = json.indexOf(marker, Math.max(0, start));
        if (field < 0) return null;
        int colon = json.indexOf(':', field + marker.length());
        if (colon < 0) return null;
        int opening = json.indexOf('"', colon + 1);
        if (opening < 0) return null;
        int closing = json.indexOf('"', opening + 1);
        if (closing < 0) return null;
        return json.substring(opening + 1, closing);
    }

    private static String orbis$sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[8192];
        try (InputStream input = Files.newInputStream(path)) {
            int count;
            while ((count = input.read(buffer)) >= 0) {
                if (count > 0) digest.update(buffer, 0, count);
            }
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) {
            String hex = Integer.toHexString(value & 0xff);
            if (hex.length() == 1) result.append('0');
            result.append(hex);
        }
        return result.toString();
    }

    /**
     * Controlify enables HIDAPI by default. This port reads the physical PS4 controller through
     * the Orbis input bridge and presents it to SDL as a virtual joystick, so the desktop HIDAPI
     * backends must stay off on this platform.
     */
    @ModifyArg(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlHints;SDL_SetHint(Ljava/lang/String;Ljava/lang/String;)Z",
                    ordinal = 1),
            index = 1,
            remap = false)
    private static String orbis$disableUnsupportedHidapi(String requestedValue) {
        System.out.println("orbis-compat: forcing SDL_JOYSTICK_HIDAPI=0 for Orbis virtual controller input");
        return "0";
    }

    /** Log each hint name before Controlify crosses into the native SDL function. */
    @ModifyArg(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlHints;SDL_SetHint(Ljava/lang/String;Ljava/lang/String;)Z"),
            index = 0,
            remap = false)
    private static String orbis$traceSdlHint(String name) {
        System.out.println("orbis-compat: Controlify SDL hint: " + name);
        return name;
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlHints;SDL_SetHint(Ljava/lang/String;Ljava/lang/String;)Z",
                    shift = At.Shift.AFTER),
            remap = false)
    private static void orbis$afterSdlHint(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL hint call returned");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlHints;SDL_SetHintWithPriority(Ljava/lang/String;Ljava/lang/String;I)Z",
                    shift = At.Shift.BEFORE),
            remap = false)
    private static void orbis$beforePriorityHint(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL priority hint begin");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlHints;SDL_SetHintWithPriority(Ljava/lang/String;Ljava/lang/String;I)Z",
                    shift = At.Shift.AFTER),
            remap = false)
    private static void orbis$afterPriorityHint(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL priority hint returned");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlStdinc;SDL_unsetenv_unsafe(Ljava/lang/String;)I",
                    shift = At.Shift.BEFORE),
            remap = false)
    private static void orbis$beforeEnvironmentUnset(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL environment cleanup begin");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlStdinc;SDL_unsetenv_unsafe(Ljava/lang/String;)I",
                    shift = At.Shift.AFTER),
            remap = false)
    private static void orbis$afterEnvironmentUnset(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL environment cleanup returned");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlInit;SDL_Init(I)Z",
                    shift = At.Shift.BEFORE),
            remap = false)
    private static void orbis$beforeSdlInit(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL_Init joystick/gamepad/events begin");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlInit;SDL_Init(I)Z",
                    shift = At.Shift.AFTER),
            remap = false)
    private static void orbis$afterSdlInit(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL_Init joystick/gamepad/events returned");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlInit;SDL_InitSubSystem(I)Z",
                    shift = At.Shift.BEFORE),
            remap = false)
    private static void orbis$beforeAudioInit(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL audio subsystem init begin");
    }

    @Inject(
            method = "startSdl",
            at = @At(value = "INVOKE",
                    target = "Ldev/isxander/sdl/SdlInit;SDL_InitSubSystem(I)Z",
                    shift = At.Shift.AFTER),
            remap = false)
    private static void orbis$afterAudioInit(CallbackInfo info) {
        System.out.println("orbis-compat: Controlify SDL audio subsystem init returned");
    }

    /** Ignore bundled desktop SDL binaries; Cyrene supplies the Orbis SDL3 PRX. */
    @Inject(method = "loadFromNativesInJar", at = @At("HEAD"), cancellable = true, remap = false)
    private static void orbis$skipDesktopSdl(List<?> loaders, CallbackInfoReturnable<Optional<?>> info) {
        info.setReturnValue(Optional.empty());
    }
}