package orbis.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Controlify's desktop joystick hints are irrelevant to the Orbis SDL build:
 * its HIDAPI joystick backends are disabled and the console pad is supplied
 * by Cyrene's virtual joystick. Avoid these optional FFM string downcalls,
 * which currently stop the PS4 process during SDL startup.
 */
@Pseudo
@Mixin(targets = "dev.isxander.sdl.ffm.SdlFfmHints", remap = false)
public abstract class ControlifySdlHintsMixin {
    private static boolean orbis$isUnusedDesktopHint(String name) {
        return "SDL_JOYSTICK_GAMEINPUT".equals(name)
                || "SDL_JOYSTICK_HIDAPI".equals(name)
                || "SDL_JOYSTICK_ENHANCED_REPORTS".equals(name)
                || "SDL_JOYSTICK_HIDAPI_STEAM".equals(name)
                || "SDL_JOYSTICK_ROG_CHAKRAM".equals(name)
                || "SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS".equals(name)
                || "SDL_JOYSTICK_LINUX_DEADZONES".equals(name);
    }

    @Inject(method = "SDL_SetHint", at = @At("HEAD"), cancellable = true, remap = false)
    private void orbis$skipUnusedDesktopHint(String name, String value,
            CallbackInfoReturnable<Boolean> result) {
        if (orbis$isUnusedDesktopHint(name)) {
            System.out.println("orbis-compat: skipped desktop SDL joystick hint on Orbis: " + name);
            result.setReturnValue(true);
        }
    }

    @Inject(method = "SDL_SetHintWithPriority", at = @At("HEAD"), cancellable = true, remap = false)
    private void orbis$skipSteamDeviceFilter(String name, String value, int priority,
            CallbackInfoReturnable<Boolean> result) {
        if ("SDL_GAMECONTROLLER_IGNORE_DEVICES".equals(name)) {
            System.out.println("orbis-compat: skipped Steam SDL device filter on Orbis");
            result.setReturnValue(true);
        }
    }
}
