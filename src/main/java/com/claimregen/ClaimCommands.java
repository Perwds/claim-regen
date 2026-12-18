package com.claimregen;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.util.List;

public final class ClaimCommands {
	private ClaimCommands() {}

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("claim")
				.executes(ClaimCommands::claim)
				.then(Commands.literal("info").executes(ClaimCommands::info))
				.then(Commands.literal("list").executes(ClaimCommands::list))
				.then(Commands.literal("regennow")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(ClaimCommands::regenNow)));
		d.register(Commands.literal("unclaim").executes(ClaimCommands::unclaim));
	}

	private static boolean isOp(CommandSourceStack src) {
		return Commands.LEVEL_GAMEMASTERS.check(src.permissions());
	}

	private static int claim(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer player = src.getPlayerOrException();
		ChunkPos chunk = player.chunkPosition();
		ClaimData.Claim existing = ClaimData.get(player.level(), chunk);
		if (existing != null) {
			if (existing.owner().equals(player.getUUID())) src.sendFailure(Component.literal("You already own this chunk."));
			else src.sendFailure(Component.literal("This chunk is already claimed by " + existing.ownerName() + "."));
			return 0;
		}
		int owned = ClaimData.countOwned(player.getUUID());
		if (!isOp(src) && owned >= ClaimRegen.MAX_CLAIMS_PER_PLAYER) {
			src.sendFailure(Component.literal("You've hit the claim limit (" + ClaimRegen.MAX_CLAIMS_PER_PLAYER + ")."));
			return 0;
		}
		ClaimData.put(player.level(), chunk, new ClaimData.Claim(player.getUUID(), player.getPlainTextName()));
		src.sendSuccess(() -> Component.literal("Claimed chunk " + chunk.x() + ", " + chunk.z()
				+ ". Explosions here will regenerate after 5 minutes.").withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	private static int unclaim(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer player = src.getPlayerOrException();
		ChunkPos chunk = player.chunkPosition();
		ClaimData.Claim existing = ClaimData.get(player.level(), chunk);
		if (existing == null) {
			src.sendFailure(Component.literal("This chunk isn't claimed."));
			return 0;
		}
		if (!existing.owner().equals(player.getUUID()) && !isOp(src)) {
			src.sendFailure(Component.literal("This chunk belongs to " + existing.ownerName() + "."));
			return 0;
		}
		ClaimData.remove(player.level(), chunk);
		src.sendSuccess(() -> Component.literal("Unclaimed chunk " + chunk.x() + ", " + chunk.z() + ".").withStyle(ChatFormatting.YELLOW), false);
		return 1;
	}

	private static int info(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer player = src.getPlayerOrException();
		ChunkPos chunk = player.chunkPosition();
		ClaimData.Claim existing = ClaimData.get(player.level(), chunk);
		String msg = existing == null
				? "Chunk " + chunk.x() + ", " + chunk.z() + " is not claimed."
				: "Chunk " + chunk.x() + ", " + chunk.z() + " is claimed by " + existing.ownerName() + ".";
		src.sendSuccess(() -> Component.literal(msg), false);
		return 1;
	}

	private static int list(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer player = src.getPlayerOrException();
		List<String> owned = ClaimData.listOwned(player.getUUID());
		if (owned.isEmpty()) {
			src.sendSuccess(() -> Component.literal("You have no claims. Stand in a chunk and run /claim."), false);
			return 0;
		}
		src.sendSuccess(() -> Component.literal("Your claims (" + owned.size() + "):").withStyle(ChatFormatting.GOLD), false);
		for (String line : owned) src.sendSuccess(() -> Component.literal(" - " + line), false);
		return owned.size();
	}

	private static int regenNow(CommandContext<CommandSourceStack> ctx) {
		int n = RegenManager.regenerateAll(ctx.getSource().getServer());
		ctx.getSource().sendSuccess(() -> Component.literal("Regenerated " + n + " explosion(s)."), true);
		return n;
	}
}
