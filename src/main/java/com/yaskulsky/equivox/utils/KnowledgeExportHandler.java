package com.yaskulsky.equivox.utils;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.IKnowledgeProvider;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.event.PlayerAttemptLearnEvent;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.block_entities.TransmutationProviderBlockEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Bidirectional virtual item capability for {@link TransmutationProviderBlockEntity}:
 * <ul>
 *   <li>Slots {@code 0 .. exposed.size() - 1} expose the owner's learned EMC items for extraction and matching-item re-insertion.</li>
 *   <li>Slot {@code exposed.size()} is a virtual empty intake slot accepting any sellable EMC item (including unlearned items),
 *       converting it to personal EMC and learning it on commit.</li>
 *   <li>Both {@code insert} and {@code extract} are fully transaction-safe via {@link SnapshotJournal} so AE2/RS simulations
 *       never drain/duplicate EMC or learn items on aborted transactions.</li>
 * </ul>
 */
public final class KnowledgeExportHandler extends SnapshotJournal<KnowledgeExportHandler.Snapshot> implements ResourceHandler<ItemResource> {

	/** Match AE2 ExternalStorageFacade reporting cap (~2^42). */
	private static final long MAX_REPORTED = 1L << 42;

	private final TransmutationProviderBlockEntity provider;
	private final List<PendingLearn> pendingLearned = new ArrayList<>();

	public KnowledgeExportHandler(TransmutationProviderBlockEntity provider) {
		this.provider = provider;
	}

	@Override
	public int size() {
		return provider.getExposedKnowledge().size() + 1;
	}

	@Override
	public ItemResource getResource(int index) {
		ItemInfo info = infoAt(index);
		return info == null ? ItemResource.EMPTY : ItemResource.of(info.createStack());
	}

	@Override
	public long getAmountAsLong(int index) {
		ItemInfo info = infoAt(index);
		ServerPlayer owner = provider.getOnlineOwner();
		if (info == null || owner == null || !provider.isExportActive()) {
			return 0;
		}
		return affordable(owner, info, MAX_REPORTED);
	}

	@Override
	public long getCapacityAsLong(int index, ItemResource resource) {
		int exposedSize = provider.getExposedKnowledge().size();
		if (index < 0 || index > exposedSize) {
			return 0;
		}
		if (resource.isEmpty()) {
			return MAX_REPORTED;
		}
		return isValid(index, resource) ? MAX_REPORTED : 0;
	}

	@Override
	public boolean isValid(int index, ItemResource resource) {
		if (resource.isEmpty() || !provider.isExportActive()) {
			return false;
		}
		List<ItemInfo> exposed = provider.getExposedKnowledge();
		if (index < 0 || index > exposed.size()) {
			return false;
		}
		if (index < exposed.size()) {
			ItemResource expected = ItemResource.of(exposed.get(index).createStack());
			if (!expected.equals(resource)) {
				return false;
			}
		}
		return IEMCProxy.INSTANCE.getSellValue(resource.toStack(1)) > 0;
	}

	@Override
	public int insert(int index, ItemResource resource, int amount, TransactionContext transaction) {
		Objects.requireNonNull(transaction, "transaction");
		if (resource.isEmpty() || amount <= 0 || !provider.isExportActive()) {
			return 0;
		}
		List<ItemInfo> exposed = provider.getExposedKnowledge();
		if (index < 0 || index > exposed.size()) {
			return 0;
		}
		if (index < exposed.size()) {
			ItemResource expected = ItemResource.of(exposed.get(index).createStack());
			if (!expected.equals(resource)) {
				return 0;
			}
		}
		ServerPlayer owner = provider.getOnlineOwner();
		if (owner == null) {
			return 0;
		}
		IKnowledgeProvider knowledge = owner.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
		if (knowledge == null || knowledge.hasFullKnowledge()) {
			return 0;
		}
		ItemStack probe = resource.toStack(1);
		long sellValue = IEMCProxy.INSTANCE.getSellValue(probe);
		if (sellValue <= 0) {
			return 0;
		}
		updateSnapshots(transaction);
		BigInteger gained = BigInteger.valueOf(sellValue).multiply(BigInteger.valueOf(amount));
		knowledge.setEmc(knowledge.getEmc().add(gained));
		ItemInfo rawInfo = ItemInfo.fromStack(probe);
		ItemInfo cleanedInfo = IEMCProxy.INSTANCE.getPersistentInfo(rawInfo);
		if (!knowledge.hasKnowledge(cleanedInfo)) {
			pendingLearned.add(new PendingLearn(rawInfo, cleanedInfo));
		}
		return amount;
	}

	@Override
	public int extract(int index, ItemResource resource, int amount, TransactionContext transaction) {
		Objects.requireNonNull(transaction, "transaction");
		if (resource.isEmpty() || amount <= 0) {
			return 0;
		}
		ItemInfo info = infoAt(index);
		ServerPlayer owner = provider.getOnlineOwner();
		if (info == null || owner == null || !provider.isExportActive()) {
			return 0;
		}
		ItemStack prototype = info.createStack();
		ItemResource expected = ItemResource.of(prototype);
		if (!expected.equals(resource)) {
			return 0;
		}
		IKnowledgeProvider knowledge = owner.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
		if (knowledge == null || !knowledge.hasKnowledge(info)) {
			return 0;
		}
		long unitEmc = IEMCProxy.INSTANCE.getValue(info);
		if (unitEmc <= 0) {
			return 0;
		}
		BigInteger unit = BigInteger.valueOf(unitEmc);
		int can = knowledge.getEmc().divide(unit).min(BigInteger.valueOf(amount)).intValue();
		if (can <= 0) {
			return 0;
		}
		updateSnapshots(transaction);
		knowledge.setEmc(knowledge.getEmc().subtract(unit.multiply(BigInteger.valueOf(can))));
		return can;
	}

	@Override
	protected Snapshot createSnapshot() {
		ServerPlayer owner = provider.getOnlineOwner();
		BigInteger emc = BigInteger.ZERO;
		if (owner != null) {
			IKnowledgeProvider knowledge = owner.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
			if (knowledge != null) {
				emc = knowledge.getEmc();
			}
		}
		return new Snapshot(emc, pendingLearned.size());
	}

	@Override
	protected void revertToSnapshot(Snapshot snapshot) {
		while (pendingLearned.size() > snapshot.pendingLearnCount()) {
			pendingLearned.remove(pendingLearned.size() - 1);
		}
		ServerPlayer owner = provider.getOnlineOwner();
		if (owner == null) {
			return;
		}
		IKnowledgeProvider knowledge = owner.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
		if (knowledge != null) {
			knowledge.setEmc(snapshot.emc());
		}
	}

	@Override
	protected void onRootCommit(Snapshot originalState) {
		List<PendingLearn> toLearn = pendingLearned.isEmpty() ? List.of() : new ArrayList<>(pendingLearned);
		pendingLearned.clear();

		ServerPlayer owner = provider.getOnlineOwner();
		if (owner == null) {
			return;
		}
		IKnowledgeProvider knowledge = owner.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
		if (knowledge == null) {
			return;
		}
		knowledge.syncEmc(owner);
		PlayerHelper.updateScore(owner, PlayerHelper.SCOREBOARD_EMC, knowledge.getEmc());

		for (PendingLearn entry : toLearn) {
			if (!knowledge.hasKnowledge(entry.cleaned())
					&& !NeoForge.EVENT_BUS.post(new PlayerAttemptLearnEvent(owner, entry.raw(), entry.cleaned())).isCanceled()) {
				if (knowledge.addKnowledge(entry.cleaned())) {
					knowledge.syncKnowledgeChange(owner, entry.cleaned(), true);
				}
			}
		}
	}

	@Nullable
	private ItemInfo infoAt(int index) {
		List<ItemInfo> exposed = provider.getExposedKnowledge();
		if (index < 0 || index >= exposed.size()) {
			return null;
		}
		return exposed.get(index);
	}

	private static long affordable(@NotNull ServerPlayer player, @NotNull ItemInfo info, long max) {
		IKnowledgeProvider knowledge = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
		if (knowledge == null) {
			return 0;
		}
		long unitEmc = IEMCProxy.INSTANCE.getValue(info);
		if (unitEmc <= 0) {
			return 0;
		}
		BigInteger unit = BigInteger.valueOf(unitEmc);
		return knowledge.getEmc().divide(unit).min(BigInteger.valueOf(max)).longValue();
	}

	public record Snapshot(BigInteger emc, int pendingLearnCount) {
	}

	private record PendingLearn(ItemInfo raw, ItemInfo cleaned) {
	}
}
