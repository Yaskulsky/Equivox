package com.yaskulsky.equivox.events;

import com.yaskulsky.equivox.PECore;
import com.yaskulsky.equivox.gameObjs.StellarCondenserBalance;
import com.yaskulsky.equivox.gameObjs.block_entities.StellarCondenserBlockEntity;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/**
 * Routes mob-death "echo" EMC to the nearest owned Stellar Condenser in range.
 * Uses chunk block-entity maps (4-9 chunks) instead of scanning every BlockPos,
 * and only credits the single nearest condenser so stacking condensers cannot bypass caps/cooldowns.
 */
@EventBusSubscriber(modid = PECore.MODID)
public class StellarCondenserEvents {

	@SubscribeEvent
	public static void onLivingDeath(LivingDeathEvent event) {
		LivingEntity dead = event.getEntity();
		if (dead.level().isClientSide() || !(dead instanceof Mob)) {
			return;
		}
		if (!(dead.level() instanceof ServerLevel level)) {
			return;
		}
		Vec3 center = dead.position();
		AABB box = dead.getBoundingBox().inflate(StellarCondenserBalance.RADIUS);
		int minChunkX = SectionPos.blockToSectionCoord(Mth.floor(box.minX));
		int maxChunkX = SectionPos.blockToSectionCoord(Mth.floor(box.maxX));
		int minChunkZ = SectionPos.blockToSectionCoord(Mth.floor(box.minZ));
		int maxChunkZ = SectionPos.blockToSectionCoord(Mth.floor(box.maxZ));

		double radiusSq = (double) StellarCondenserBalance.RADIUS * StellarCondenserBalance.RADIUS;
		StellarCondenserBlockEntity nearest = null;
		double nearestDistSq = Double.MAX_VALUE;

		for (int cx = minChunkX; cx <= maxChunkX; cx++) {
			for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				for (BlockEntity be : chunk.getBlockEntities().values()) {
					if (!(be instanceof StellarCondenserBlockEntity stellar) || stellar.getOwner() == null) {
						continue;
					}
					double distSq = be.getBlockPos().distToCenterSqr(center);
					if (distSq <= radiusSq && distSq < nearestDistSq) {
						nearestDistSq = distSq;
						nearest = stellar;
					}
				}
			}
		}

		if (nearest != null) {
			nearest.tryGrantDeathEcho(level, dead, level.getGameTime());
		}
	}
}
