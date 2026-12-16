package com.yaskulsky.equivox.gameObjs.blocks;

import java.util.function.Consumer;
import com.yaskulsky.equivox.config.EquivoxConfig;
import com.yaskulsky.equivox.gameObjs.EnumEntropySinkTier;
import com.yaskulsky.equivox.gameObjs.block_entities.EntropySinkBlockEntity;
import com.yaskulsky.equivox.gameObjs.registration.impl.BlockEntityTypeRegistryObject;
import com.yaskulsky.equivox.gameObjs.registries.PEBlockEntityTypes;
import com.yaskulsky.equivox.utils.EMCHelper;
import com.yaskulsky.equivox.utils.MathUtils;
import com.yaskulsky.equivox.utils.WorldHelper;
import com.yaskulsky.equivox.utils.text.PELang;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class EntropySink extends BlockDirection implements PEEntityBlock<EntropySinkBlockEntity> {

	private final EnumEntropySinkTier tier;

	public EntropySink(EnumEntropySinkTier tier, Properties props) {
		super(props);
		this.tier = tier;
	}

	public EnumEntropySinkTier getTier() {
		return tier;
	}

	@Override
	public void setPlacedBy(@NotNull Level level, @NotNull BlockPos pos, @NotNull BlockState state,
			@Nullable LivingEntity placer, @NotNull ItemStack stack) {
		super.setPlacedBy(level, pos, state, placer, stack);
		if (!level.isClientSide() && placer instanceof Player player) {
			EntropySinkBlockEntity sink = WorldHelper.getBlockEntity(EntropySinkBlockEntity.class, level, pos, true);
			if (sink != null) {
				sink.setOwner(player.getUUID());
			}
		}
	}

	@Override
	protected @NotNull InteractionResult useWithoutItem(@NotNull BlockState state, @NotNull Level level,
			@NotNull BlockPos pos, @NotNull Player player, @NotNull BlockHitResult hitResult) {
		if (!level.isClientSide()) {
			EntropySinkBlockEntity sink = WorldHelper.getBlockEntity(EntropySinkBlockEntity.class, level, pos, true);
			if (sink != null) {
				if (sink.getOwner() == null) {
					sink.setOwner(player.getUUID());
					player.sendSystemMessage(Component.literal("Entropy Sink bound to " + player.getName().getString())
							.withStyle(ChatFormatting.GREEN));
				} else {
					String msg = String.format("Entropy Sink: %s / %s FE | Buffer: %s EMC (%d FE/EMC)",
							EMCHelper.formatEmc(sink.getEnergy().getAmountAsLong()),
							EMCHelper.formatEmc(sink.getEnergy().getCapacityAsLong()),
							EMCHelper.formatEmc(sink.getStoredEmc()),
							tier.getFePerEmc());
					player.sendSystemMessage(Component.literal(msg).withStyle(ChatFormatting.AQUA));
				}
			}
		}
		return InteractionResult.SUCCESS;
	}

	public void addTooltip(ItemStack stack, Consumer<Component> tooltip) {
		if (EquivoxConfig.client.statToolTips.get()) {
			int fePerEmc = tier.getFePerEmc();
			int maxFePerTick = tier.getMaxFePerTick();
			long maxEmcPerSec = (long) maxFePerTick * 20L / fePerEmc;
			tooltip.accept(Component.literal("Rate: " + EMCHelper.formatEmc(fePerEmc) + " FE/EMC (up to "
					+ EMCHelper.formatEmc(maxFePerTick) + " FE/t → " + EMCHelper.formatEmc(maxEmcPerSec) + " EMC/s)")
					.withStyle(ChatFormatting.AQUA));
			tooltip.accept(PELang.EMC_MAX_STORAGE.translateColored(ChatFormatting.DARK_PURPLE, ChatFormatting.BLUE,
					EMCHelper.formatEmc(tier.getStorage())));
		}
	}

	@Nullable
	@Override
	public BlockEntityTypeRegistryObject<? extends EntropySinkBlockEntity> getType() {
		return switch (tier) {
			case BASIC -> PEBlockEntityTypes.ENTROPY_SINK;
			case DARK -> PEBlockEntityTypes.ENTROPY_SINK_DARK;
			case RED -> PEBlockEntityTypes.ENTROPY_SINK_RED;
		};
	}

	@Override
	@Deprecated
	public boolean triggerEvent(@NotNull BlockState state, @NotNull Level level, @NotNull BlockPos pos, int id, int param) {
		super.triggerEvent(state, level, pos, id, param);
		return triggerBlockEntityEvent(state, level, pos, id, param);
	}

	@Override
	@Deprecated
	public boolean hasAnalogOutputSignal(@NotNull BlockState state) {
		return true;
	}

	@Deprecated
	public int getAnalogOutputSignal(@NotNull BlockState state, @NotNull Level level, @NotNull BlockPos pos, @NotNull Direction direction) {
		EntropySinkBlockEntity sink = WorldHelper.getBlockEntity(EntropySinkBlockEntity.class, level, pos, true);
		if (sink == null) {
			return 0;
		}
		return MathUtils.scaleToRedstone(sink.getStoredEmc(), sink.getMaximumEmc());
	}
}
