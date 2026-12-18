package com.claimregen;

import com.claimregen.ClaimData.Batch;
import com.claimregen.ClaimData.Snapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class RegenManager {
	/** Remove silently: no drops, no container spill, no neighbour shape updates (so torches, doors etc. stay put). */
	private static final int REMOVE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
			| Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;
	private static final int RESTORE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
	private static final int AUTOSAVE_TICKS = 20 * 60;

	private static int saveTimer;

	private RegenManager() {}

	/** Called from the explosion mixin. Returns the positions vanilla should still handle normally. */
	public static List<BlockPos> captureAndRemove(ServerLevel level, List<BlockPos> positions) {
		String dim = ClaimData.dim(level);
		if (!ClaimData.hasClaims(dim)) return positions;

		List<BlockPos> vanilla = new ArrayList<>(positions.size());
		List<Snapshot> snaps = new ArrayList<>();
		for (BlockPos pos : positions) {
			if (!ClaimData.isClaimed(dim, pos) || ClaimData.isPending(dim, pos)) {
				vanilla.add(pos);
				continue;
			}
			BlockState state = level.getBlockState(pos);
			if (state.isAir()) continue;
			// Let TNT chain-react and fluids behave normally; neither gets restored.
			if (state.is(Blocks.TNT) || state.getBlock() instanceof LiquidBlock) {
				vanilla.add(pos);
				continue;
			}
			CompoundTag beTag = null;
			BlockEntity be = level.getBlockEntity(pos);
			if (be != null) {
				beTag = be.saveWithFullMetadata(level.registryAccess());
				if (be instanceof Container container) container.clearContent();
			}
			snaps.add(new Snapshot(pos.immutable(), state, beTag));
		}
		if (snaps.isEmpty()) return positions;

		// Remove top-down so nothing above gets a chance to fall/pop.
		snaps.sort(Comparator.comparingInt((Snapshot s) -> s.pos().getY()).reversed());
		for (Snapshot s : snaps) level.setBlock(s.pos(), Blocks.AIR.defaultBlockState(), REMOVE_FLAGS);

		ClaimData.addBatch(new Batch(dim, ClaimRegen.REGEN_DELAY_TICKS, snaps));
		return vanilla;
	}

	public static boolean isProtectedEntity(ServerLevel level, Entity entity) {
		if (!(entity instanceof HangingEntity || entity instanceof ArmorStand
				|| entity instanceof ItemEntity || entity instanceof ContainerEntity)) return false;
		return ClaimData.isClaimed(ClaimData.dim(level), entity.blockPosition());
	}

	public static void tick(MinecraftServer server) {
		if (!ClaimData.BATCHES.isEmpty()) {
			for (Batch batch : new ArrayList<>(ClaimData.BATCHES)) {
				if (--batch.ticksLeft > 0) continue;
				ServerLevel level = levelFor(server, batch.dimension);
				if (level == null) { ClaimData.removeBatch(batch); continue; }
				if (!allLoaded(level, batch)) { batch.ticksLeft = 20; continue; } // wait until someone is nearby
				restore(level, batch);
				ClaimData.removeBatch(batch);
			}
		}
		if (++saveTimer >= AUTOSAVE_TICKS) {
			saveTimer = 0;
			if (ClaimData.dirty) ClaimData.save(server);
		}
	}

	/** Regenerate everything pending right now. Returns how many explosions were restored. */
	public static int regenerateAll(MinecraftServer server) {
		int n = 0;
		for (Batch batch : new ArrayList<>(ClaimData.BATCHES)) {
			ServerLevel level = levelFor(server, batch.dimension);
			if (level != null) restore(level, batch);
			ClaimData.removeBatch(batch);
			n++;
		}
		return n;
	}

	private static void restore(ServerLevel level, Batch batch) {
		List<Snapshot> snaps = new ArrayList<>(batch.snapshots);
		snaps.sort(Comparator.comparingInt((Snapshot s) -> s.pos().getY())); // bottom-up
		List<Snapshot> placed = new ArrayList<>();
		for (Snapshot s : snaps) {
			BlockState current = level.getBlockState(s.pos());
			// Never overwrite something a player built in the crater.
			if (!current.isAir() && !current.canBeReplaced()) continue;
			level.setBlock(s.pos(), s.state(), RESTORE_FLAGS);
			if (s.blockEntity() != null) {
				BlockEntity be = level.getBlockEntity(s.pos());
				if (be != null) {
					be.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), s.blockEntity()));
					be.setChanged();
					level.sendBlockUpdated(s.pos(), s.state(), s.state(), Block.UPDATE_ALL);
				}
			}
			placed.add(s);
		}
		unstickPlayers(level, placed);
	}

	/** Players standing inside a regenerated block get bumped up to the nearest free space. */
	private static void unstickPlayers(ServerLevel level, List<Snapshot> placed) {
		if (placed.isEmpty()) return;
		java.util.Set<Long> set = new java.util.HashSet<>();
		for (Snapshot s : placed) set.add(s.pos().asLong());
		for (ServerPlayer player : level.players()) {
			BlockPos feet = player.blockPosition();
			if (!set.contains(feet.asLong()) && !set.contains(feet.above().asLong())) continue;
			BlockPos p = feet;
			for (int i = 0; i < 64 && !(isFree(level, p) && isFree(level, p.above())); i++) p = p.above();
			player.teleportTo(player.getX(), p.getY(), player.getZ());
		}
	}

	private static boolean isFree(ServerLevel level, BlockPos pos) {
		return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
	}

	private static boolean allLoaded(ServerLevel level, Batch batch) {
		for (Snapshot s : batch.snapshots) if (!level.isLoaded(s.pos())) return false;
		return true;
	}

	private static ServerLevel levelFor(MinecraftServer server, String dim) {
		for (ServerLevel level : server.getAllLevels())
			if (ClaimData.dim(level).equals(dim)) return level;
		return null;
	}
}
