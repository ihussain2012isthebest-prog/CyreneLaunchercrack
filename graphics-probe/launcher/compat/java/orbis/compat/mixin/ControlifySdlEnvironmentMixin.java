package orbis.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * There is no Steam process environment on PS4. Controlify's cleanup call is
 * therefore unnecessary and is skipped rather than crossing the SDL FFM
 * environment-string boundary during startup.
 */
@Pseudo
@Mixin(targets = "dev.isxander.sdl.ffm.SdlFfmStdinc", remap = false)
public abstract class ControlifySdlEnvironmentMixin {
    @Inject(method = "SDL_unsetenv_unsafe", at = @At("HEAD"), cancellable = true, remap = false)
    private void orbis$skipSteamEnvironmentCleanup(String name,
            CallbackInfoReturnable<Integer> result) {
        if ("SDL_GAMECONTROLLER_ALLOW_STEAM_VIRTUAL_GAMEPAD".equals(name)) {
            System.out.println("orbis-compat: skipped Steam SDL environment cleanup on Orbis");
            result.setReturnValue(0);
        }
    }
}
