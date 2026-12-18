package com.claimregen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** All claims and pending regenerations, saved to world/data/claimregen.dat. */
public final class ClaimData {
	public record Claim(UUID owner, String ownerName) {}
	public record Snapshot(BlockPos pos, BlockState state, CompoundTag blockEntity) {}

	public static final class Batch {
		public final String dimension;
		public int ticksLeft;
		public final List<Snapshot> snapshots;

		Batch(String dimension, int ticksLeft, List<Snapshot> snapshots) {
			this.dimension = dimension;
			this.ticksLeft = ticksLeft;
			this.snapshots = snapshots;
		}
	}

	/** dimension id -> packed chunk pos -> claim */
	static final Map<String, Map<Long, Claim>> CLAIMS = new HashMap<>();
	static final List<Batch> BATCHES = new ArrayList<>();
	/** dimension id -> packed block positions waiting for regen */
	static final Map<String, Set<Long>> PENDING = new HashMap<>();
	static boolean dirty;

	private ClaimData() {}

	public static String dim(Level level) {
		return level.dimension().identifier().toString();
	}

	public static Claim get(Level level, ChunkPos chunk) {
		Map<Long, Claim> map = CLAIMS.get(dim(level));
		return map == null ? null : map.get(ChunkPos.pack(chunk.x(), chunk.z()));
	}

	public static boolean isClaimed(String dim, BlockPos pos) {
		Map<Long, Claim> map = CLAIMS.get(dim);
		return map != null && map.containsKey(ChunkPos.pack(pos));
	}

	public static boolean hasClaims(String dim) {
		Map<Long, Claim> map = CLAIMS.get(dim);
		return map != null && !map.isEmpty();
	}

	public static void put(Level level, ChunkPos chunk, Claim claim) {
		CLAIMS.computeIfAbsent(dim(level), k -> new HashMap<>()).put(ChunkPos.pack(chunk.x(), chunk.z()), claim);
		dirty = true;
	}

	public static void remove(Level level, ChunkPos chunk) {
		Map<Long, Claim> map = CLAIMS.get(dim(level));
		if (map != null) map.remove(ChunkPos.pack(chunk.x(), chunk.z()));
		dirty = true;
	}

	public static int countOwned(UUID owner) {
		int n = 0;
		for (Map<Long, Claim> map : CLAIMS.values())
			for (Claim c : map.values()) if (c.owner().equals(owner)) n++;
		return n;
	}

	public static List<String> listOwned(UUID owner) {
		List<String> out = new ArrayList<>();
		CLAIMS.forEach((dim, map) -> map.forEach((packed, c) -> {
			if (c.owner().equals(owner)) {
				int cx = ChunkPos.getX(packed), cz = ChunkPos.getZ(packed);
				out.add(dim + " chunk " + cx + ", " + cz + " (blocks " + (cx << 4) + ", " + (cz << 4) + ")");
			}
		}));
		return out;
	}

	public static void addBatch(Batch batch) {
		BATCHES.add(batch);
		Set<Long> set = PENDING.computeIfAbsent(batch.dimension, k -> new HashSet<>());
		for (Snapshot s : batch.snapshots) set.add(s.pos().asLong());
		dirty = true;
	}

	public static boolean isPending(String dim, BlockPos pos) {
		Set<Long> set = PENDING.get(dim);
		return set != null && set.contains(pos.asLong());
	}

	public static void removeBatch(Batch batch) {
		BATCHES.remove(batch);
		Set<Long> set = PENDING.get(batch.dimension);
		if (set != null) for (Snapshot s : batch.snapshots) set.remove(s.pos().asLong());
		dirty = true;
	}

	static void reset() {
		CLAIMS.clear();
		BATCHES.clear();
		PENDING.clear();
		dirty = false;
	}

	private static Path file(MinecraftServer server) {
		return server.getWorldPath(LevelResource.DATA).resolve("claimregen.dat");
	}

	public static void load(MinecraftServer server) {
		reset();
		Path path = file(server);
		if (!Files.exists(path)) return;
		try {
			CompoundTag root = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
			ListTag claims = root.getListOrEmpty("claims");
			for (int i = 0; i < claims.size(); i++) {
				CompoundTag t = claims.getCompoundOrEmpty(i);
				CLAIMS.computeIfAbsent(t.getStringOr("dim", "minecraft:overworld"), k -> new HashMap<>())
						.put(t.getLongOr("chunk", 0L), new Claim(UUID.fromString(t.getStringOr("owner", "")), t.getStringOr("name", "?")));
			}
			ListTag batches = root.getListOrEmpty("batches");
			for (int i = 0; i < batches.size(); i++) {
				CompoundTag b = batches.getCompoundOrEmpty(i);
				ListTag snaps = b.getListOrEmpty("snaps");
				List<Snapshot> list = new ArrayList<>();
				for (int j = 0; j < snaps.size(); j++) {
					CompoundTag s = snaps.getCompoundOrEmpty(j);
					BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, s.getCompoundOrEmpty("state"));
					list.add(new Snapshot(BlockPos.of(s.getLongOr("pos", 0L)), state, s.getCompound("be").orElse(null)));
				}
				addBatch(new Batch(b.getStringOr("dim", "minecraft:overworld"), b.getIntOr("ticks", 0), list));
			}
			dirty = false;
		} catch (Exception e) {
			ClaimRegen.LOGGER.error("Failed to load claimregen.dat", e);
		}
	}

	public static void save(MinecraftServer server) {
		CompoundTag root = new CompoundTag();
		ListTag claims = new ListTag();
		CLAIMS.forEach((dim, map) -> map.forEach((packed, c) -> {
			CompoundTag t = new CompoundTag();
			t.putString("dim", dim);
			t.putLong("chunk", packed);
			t.putString("owner", c.owner().toString());
			t.putString("name", c.ownerName());
			claims.add(t);
		}));
		root.put("claims", claims);
		ListTag batches = new ListTag();
		for (Batch batch : BATCHES) {
			CompoundTag b = new CompoundTag();
			b.putString("dim", batch.dimension);
			b.putInt("ticks", batch.ticksLeft);
			ListTag snaps = new ListTag();
			for (Snapshot s : batch.snapshots) {
				CompoundTag t = new CompoundTag();
				t.putLong("pos", s.pos().asLong());
				t.put("state", NbtUtils.writeBlockState(s.state()));
				if (s.blockEntity() != null) t.put("be", s.blockEntity());
				snaps.add(t);
			}
			b.put("snaps", snaps);
			batches.add(b);
		}
		root.put("batches", batches);
		try {
			Path path = file(server);
			Files.createDirectories(path.getParent());
			Path tmp = path.resolveSibling("claimregen.dat.tmp");
			NbtIo.writeCompressed(root, tmp);
			Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			dirty = false;
		} catch (Exception e) {
			ClaimRegen.LOGGER.error("Failed to save claimregen.dat", e);
		}
	}
}
