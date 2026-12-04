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
     * Report which SDL source revision and exact packaged bytes the game is loading.
     * This distinguishes an out-of-date installed bundle from a bad native export table.
     */
    private static void orbis$reportBundleIdentity(Path library, Path lwjglDirectory) {
        try {
            Path libRoot = lwjglDirectory.getParent();
            Path bundleRoot = libRoot == null ? null : libRoot.getParent();
            if (bundleRoot == null) {
                System.err.println("orbis-compat: cannot resolve graphics bundle root from " + lwjglDirectory);
                return;
            }
            Path buildInfo = bundleRoot.resolve("build-info.json");
            Path manifest = bundleRoot.resolve("graphics-bundle.json");
            if (!Files.isRegularFile(buildInfo) || !Files.isRegularFile(manifest)) {
                System.err.println("orbis-compat: SDL bundle identity files are missing under " + bundleRoot);
                return;
            }
            String buildJson = new String(Files.readAllBytes(buildInfo), StandardCharsets.UTF_8);
            String manifestJson = new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8);
            int sdlSection = buildJson.indexOf("\\"sdl3\\"");
            String version = orbis$jsonStringAfter(buildJson, "\\"version\\"", sdlSection);
            String expected = orbis$jsonStringAfter(manifestJson, "\\"lib/libSDL3.so\\"", 0);
            String actual = orbis$sha256(library);
            boolean matches = expected != null && expected.equalsIgnoreCase(actual);
            System.out.println("orbis-compat: SDL bundle identity: version=" + version
                    + " size=" + Files.size(library) + " sha256=" + actual
                    + " manifest_sha256=" + expected + " manifest_match=" + matches);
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

    /** Ignore bundled desktop SDL binaries; Cyrene supplies the Orbis SDL3 PRX. */
    @Inject(method = "loadFromNativesInJar", at = @At("HEAD"), cancellable = true, remap = false)
    private static void orbis$skipDesktopSdl(List<?> loaders, CallbackInfoReturnable<Optional<?>> info) {
        info.setReturnValue(Optional.empty());
    }
}
