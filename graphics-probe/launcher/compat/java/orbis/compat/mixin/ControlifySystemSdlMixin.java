package orbis.compat.mixin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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
    }

    /** Ignore bundled desktop SDL binaries; Cyrene supplies the Orbis SDL3 PRX. */
    @Inject(method = "loadFromNativesInJar", at = @At("HEAD"), cancellable = true, remap = false)
    private static void orbis$skipDesktopSdl(List<?> loaders, CallbackInfoReturnable<Optional<?>> info) {
        info.setReturnValue(Optional.empty());
    }
}
