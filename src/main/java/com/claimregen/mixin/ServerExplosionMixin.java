package com.claimregen.mixin;

import com.claimregen.RegenManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

@Mixin(ServerExplosion.class)
public abstract class ServerExplosionMixin {
	@Shadow @Final private ServerLevel level;

	/** Before vanilla breaks anything, pull the claimed positions out, snapshot them and remove them without drops. */
	@ModifyVariable(method = "interactWithBlocks", at = @At("HEAD"), argsOnly = true)
	private List<BlockPos> claimregen$captureClaimedBlocks(List<BlockPos> positions) {
		return RegenManager.captureAndRemove(this.level, positions);
	}

	/** Item frames, paintings, armor stands, dropped items and chest minecarts in claims ignore explosions. */
	@WrapOperation(method = "hurtEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;ignoreExplosion(Lnet/minecraft/world/level/Explosion;)Z"))
	private boolean claimregen$protectEntities(Entity entity, Explosion explosion, Operation<Boolean> original) {
		return original.call(entity, explosion) || RegenManager.isProtectedEntity(this.level, entity);
	}
}
