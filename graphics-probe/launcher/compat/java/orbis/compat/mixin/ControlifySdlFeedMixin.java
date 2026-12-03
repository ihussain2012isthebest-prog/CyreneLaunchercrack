package orbis.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import orbis.compat.GamepadFeed;

/**
 * Controlify 4 polls SDL from SDLControllerBackend. Feed the console's controller into
 * Cyrene's SDL3 virtual gamepad immediately before SDL events are polled.
 */
@Pseudo
@Mixin(targets = "dev.isxander.controlify.impl.controllermanager.SDLControllerBackend", remap = false)
public abstract class ControlifySdlFeedMixin {
    @Inject(method = "pollEvents", at = @At("HEAD"), remap = false)
    private void orbis$feedController(CallbackInfo info) {
        GamepadFeed.tick(this);
    }
}
