package org.oryxel.viabedrockutility.mixin.impl.entity;

import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.entity.CustomSeatOffsetTracker;
import org.oryxel.viabedrockutility.payload.handler.CustomEntityPayloadHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public class EntityMixin {
    @Shadow
    private Vec3 position;

    @Shadow public float moveDist;

    @Inject(method = "setPos(DDD)V", at = @At("HEAD"))
    private void injectSetPos(double x, double y, double z, CallbackInfo ci) {
        if (!(((Object)this) instanceof Display.ItemDisplay) || !ViaBedrockUtility.getInstance().isViaBedrockPresent()) {
            return;
        }

        float distanceMoved = (float) new Vec3(x, y, z).distanceTo(new Vec3(this.position.x, y, this.position.z));
        this.moveDist += distanceMoved;
    }

    @Inject(
            method = "positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void viaBedrockUtility$positionCustomSeatRider(Entity passenger, Entity.MoveFunction callback, CallbackInfo ci) {
        if (!ViaBedrockUtility.getInstance().isViaBedrockPresent()) {
            return;
        }
        final CustomEntityPayloadHandler handler = ViaBedrockUtility.getInstance().getPayloadHandler();
        if (handler == null) {
            return;
        }
        final CustomSeatOffsetTracker.SeatOffset seat = handler.getCustomSeatOffsetTracker().get(passenger.getUUID());
        if (seat == null) {
            return;
        }

        final Entity vehicle = (Entity) (Object) this;
        final float vehicleYaw = (vehicle instanceof LivingEntity living) ? living.yBodyRot : vehicle.getYRot();
        final Vec3 worldPos = CustomSeatOffsetTracker.computeWorldPosition(
                vehicle.getX(), vehicle.getY(), vehicle.getZ(), vehicleYaw, seat);
        callback.accept(passenger, worldPos.x, worldPos.y, worldPos.z);
        if (seat.lockRotation()) {
            final float lockedYaw = CustomSeatOffsetTracker.resolveLockedYaw(vehicleYaw, seat);
            passenger.setYRot(lockedYaw);
            passenger.setYHeadRot(lockedYaw);
            if (passenger instanceof LivingEntity livingPassenger) {
                livingPassenger.setYBodyRot(lockedYaw);
            }
        }
        ci.cancel();
    }
}
