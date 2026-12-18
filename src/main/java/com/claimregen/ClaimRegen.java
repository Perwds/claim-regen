package com.claimregen;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ClaimRegen implements ModInitializer {
	public static final String MOD_ID = "claimregen";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** 5 minutes. */
	public static final int REGEN_DELAY_TICKS = 5 * 60 * 20;
	/** Claims per player (operators are not limited). */
	public static final int MAX_CLAIMS_PER_PLAYER = 64;

	@Override
	public void onInitialize() {
		ServerLifecycleEvents.SERVER_STARTED.register(ClaimData::load);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			ClaimData.save(server);
			ClaimData.reset();
		});
		ServerTickEvents.END_SERVER_TICK.register(RegenManager::tick);
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> ClaimCommands.register(dispatcher));
	}
}
