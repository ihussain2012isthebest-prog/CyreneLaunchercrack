package orbis.compat.mixin;

import java.util.Optional;
import java.util.ServiceLoader;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Controlify 3.5+ bundles desktop SDL3 binaries, none of which can run on Orbis. Skip that
 * resource path so SDLNativesLoader falls through to the PS4 system SDL3 library supplied by
 * Cyrene's native bundle (which also exports orbis_sdl_gamepad_update).
 */
@Pseudo
@Mixin(targets = "dev.isxander.controlify.driver.sdl.SDLNativesLoader", remap = false)
public abstract class ControlifySystemSdlMixin {
    @Inject(method = "loadFromNativesInJar", at = @At("HEAD"), cancellable = true, remap = false)
    private static void orbis$skipDesktopSdl(ServiceLoader<?> loaders, CallbackInfoReturnable<Object> info) {
        info.setReturnValue(Optional.empty());
    }
}
