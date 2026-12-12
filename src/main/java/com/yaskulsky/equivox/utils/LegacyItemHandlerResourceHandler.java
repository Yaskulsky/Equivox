package com.yaskulsky.equivox.utils;

import java.util.Objects;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jetbrains.annotations.Nullable;

/**
 * Bridges legacy {@link IItemHandler} implementations to the 26.1 {@link ResourceHandler} item capability
 * with proper {@link TransactionContext} rollback support so simulated/aborted transfers do not mutate or delete items.
 */
public final class LegacyItemHandlerResourceHandler implements ResourceHandler<ItemResource> {

	private final IItemHandler handler;
	@Nullable
	private SlotJournal[] slotJournals;

	private LegacyItemHandlerResourceHandler(IItemHandler handler) {
		this.handler = handler;
	}

	@Nullable
	public static ResourceHandler<ItemResource> of(@Nullable IItemHandler handler) {
		return handler == null ? null : new LegacyItemHandlerResourceHandler(handler);
	}

	@Override
	public int size() {
		return handler.getSlots();
	}

	@Override
	public ItemResource getResource(int index) {
		return ItemResource.of(handler.getStackInSlot(index));
	}

	@Override
	public long getAmountAsLong(int index) {
		return handler.getStackInSlot(index).getCount();
	}

	@Override
	public long getCapacityAsLong(int index, ItemResource resource) {
		int limit = handler.getSlotLimit(index);
		if (resource.isEmpty()) {
			return limit;
		}
		return Math.min(limit, resource.getMaxStackSize());
	}

	@Override
	public boolean isValid(int index, ItemResource resource) {
		if (resource.isEmpty()) {
			return false;
		}
		return handler.isItemValid(index, resource.toStack(1));
	}

	@Override
	public int insert(int index, ItemResource resource, int amount, TransactionContext transaction) {
		Objects.requireNonNull(transaction, "transaction");
		if (index < 0 || index >= handler.getSlots() || resource.isEmpty() || amount <= 0) {
			return 0;
		}
		int limit = handler.getSlotLimit(index);
		if (limit <= 0) {
			return 0;
		}
		int toInsert = Math.min(amount, limit);
		ItemStack probe = resource.toStack(toInsert);
		ItemStack simulatedRemaining = handler.insertItem(index, probe, true);
		int simulatedInserted = toInsert - simulatedRemaining.getCount();
		if (simulatedInserted <= 0) {
			return 0;
		}
		if (handler instanceof IItemHandlerModifiable modifiable) {
			getSlotJournal(modifiable, index).updateSnapshots(transaction);
			ItemStack remaining = handler.insertItem(index, resource.toStack(toInsert), false);
			return toInsert - remaining.getCount();
		}
		ItemStack remaining = handler.insertItem(index, resource.toStack(toInsert), false);
		int inserted = toInsert - remaining.getCount();
		if (inserted > 0) {
			new NonModifiableInsertRollback(index, inserted).updateSnapshots(transaction);
		}
		return inserted;
	}

	@Override
	public int extract(int index, ItemResource resource, int amount, TransactionContext transaction) {
		Objects.requireNonNull(transaction, "transaction");
		if (index < 0 || index >= handler.getSlots() || resource.isEmpty() || amount <= 0) {
			return 0;
		}
		ItemStack current = handler.getStackInSlot(index);
		if (current.isEmpty() || !resource.matches(current)) {
			return 0;
		}
		int toExtract = Math.min(amount, current.getCount());
		ItemStack simulated = handler.extractItem(index, toExtract, true);
		if (simulated.isEmpty() || !resource.matches(simulated)) {
			return 0;
		}
		if (handler instanceof IItemHandlerModifiable modifiable) {
			getSlotJournal(modifiable, index).updateSnapshots(transaction);
			ItemStack extracted = handler.extractItem(index, toExtract, false);
			return extracted.isEmpty() ? 0 : extracted.getCount();
		}
		ItemStack extracted = handler.extractItem(index, toExtract, false);
		if (!extracted.isEmpty()) {
			new NonModifiableExtractRollback(index, extracted.copy()).updateSnapshots(transaction);
			return extracted.getCount();
		}
		return 0;
	}

	private SlotJournal getSlotJournal(IItemHandlerModifiable modifiable, int index) {
		int slots = modifiable.getSlots();
		if (slotJournals == null || slotJournals.length < slots) {
			SlotJournal[] resized = new SlotJournal[slots];
			if (slotJournals != null) {
				System.arraycopy(slotJournals, 0, resized, 0, slotJournals.length);
			}
			slotJournals = resized;
		}
		SlotJournal journal = slotJournals[index];
		if (journal == null) {
			journal = new SlotJournal(modifiable, index);
			slotJournals[index] = journal;
		}
		return journal;
	}

	private static final class SlotJournal extends SnapshotJournal<ItemStack> {

		private final IItemHandlerModifiable handler;
		private final int slot;

		private SlotJournal(IItemHandlerModifiable handler, int slot) {
			this.handler = handler;
			this.slot = slot;
		}

		@Override
		protected ItemStack createSnapshot() {
			return handler.getStackInSlot(slot).copy();
		}

		@Override
		protected void revertToSnapshot(ItemStack snapshot) {
			handler.setStackInSlot(slot, snapshot.copy());
		}
	}

	private final class NonModifiableInsertRollback extends SnapshotJournal<Boolean> {

		private final int slot;
		private final int insertedAmount;

		private NonModifiableInsertRollback(int slot, int insertedAmount) {
			this.slot = slot;
			this.insertedAmount = insertedAmount;
		}

		@Override
		protected Boolean createSnapshot() {
			return Boolean.TRUE;
		}

		@Override
		protected void revertToSnapshot(Boolean snapshot) {
			handler.extractItem(slot, insertedAmount, false);
		}
	}

	private final class NonModifiableExtractRollback extends SnapshotJournal<Boolean> {

		private final int slot;
		private final ItemStack extractedStack;

		private NonModifiableExtractRollback(int slot, ItemStack extractedStack) {
			this.slot = slot;
			this.extractedStack = extractedStack;
		}

		@Override
		protected Boolean createSnapshot() {
			return Boolean.TRUE;
		}

		@Override
		protected void revertToSnapshot(Boolean snapshot) {
			handler.insertItem(slot, extractedStack.copy(), false);
		}
	}
}
