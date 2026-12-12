package com.yaskulsky.equivox.utils;

import java.util.Objects;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jetbrains.annotations.Nullable;

/**
 * Bridges legacy {@link IFluidHandler} implementations to the 26.1 {@link ResourceHandler} fluid capability
 * with {@link TransactionContext} rollback support.
 */
public final class LegacyFluidHandlerResourceHandler implements ResourceHandler<FluidResource> {

	private final IFluidHandler handler;

	private LegacyFluidHandlerResourceHandler(IFluidHandler handler) {
		this.handler = handler;
	}

	@Nullable
	public static ResourceHandler<FluidResource> of(@Nullable IFluidHandler handler) {
		return handler == null ? null : new LegacyFluidHandlerResourceHandler(handler);
	}

	@Nullable
	public static ResourceHandler<FluidResource> ofItem(@Nullable IFluidHandlerItem handler) {
		return of(handler);
	}

	@Override
	public int size() {
		return handler.getTanks();
	}

	@Override
	public FluidResource getResource(int index) {
		return FluidResource.of(handler.getFluidInTank(index));
	}

	@Override
	public long getAmountAsLong(int index) {
		return handler.getFluidInTank(index).getAmount();
	}

	@Override
	public long getCapacityAsLong(int index, FluidResource resource) {
		return handler.getTankCapacity(index);
	}

	@Override
	public boolean isValid(int index, FluidResource resource) {
		if (resource.isEmpty()) {
			return false;
		}
		return handler.isFluidValid(index, resource.toStack(1));
	}

	@Override
	public int insert(int index, FluidResource resource, int amount, TransactionContext transaction) {
		Objects.requireNonNull(transaction, "transaction");
		if (index < 0 || index >= handler.getTanks() || resource.isEmpty() || amount <= 0) {
			return 0;
		}
		int simulated = handler.fill(resource.toStack(amount), IFluidHandler.FluidAction.SIMULATE);
		if (simulated <= 0) {
			return 0;
		}
		int filled = handler.fill(resource.toStack(amount), IFluidHandler.FluidAction.EXECUTE);
		if (filled > 0) {
			new FluidRollbackJournal(resource.toStack(filled), true).updateSnapshots(transaction);
		}
		return filled;
	}

	@Override
	public int extract(int index, FluidResource resource, int amount, TransactionContext transaction) {
		Objects.requireNonNull(transaction, "transaction");
		if (index < 0 || index >= handler.getTanks() || resource.isEmpty() || amount <= 0) {
			return 0;
		}
		FluidStack current = handler.getFluidInTank(index);
		if (current.isEmpty() || !resource.matches(current)) {
			return 0;
		}
		FluidStack simulated = handler.drain(resource.toStack(amount), IFluidHandler.FluidAction.SIMULATE);
		if (simulated.isEmpty() || !resource.matches(simulated)) {
			return 0;
		}
		FluidStack extracted = handler.drain(resource.toStack(amount), IFluidHandler.FluidAction.EXECUTE);
		if (!extracted.isEmpty()) {
			new FluidRollbackJournal(extracted.copy(), false).updateSnapshots(transaction);
			return extracted.getAmount();
		}
		return 0;
	}

	private final class FluidRollbackJournal extends SnapshotJournal<Boolean> {

		private final FluidStack stack;
		private final boolean wasInsert;

		private FluidRollbackJournal(FluidStack stack, boolean wasInsert) {
			this.stack = stack;
			this.wasInsert = wasInsert;
		}

		@Override
		protected Boolean createSnapshot() {
			return Boolean.TRUE;
		}

		@Override
		protected void revertToSnapshot(Boolean snapshot) {
			if (wasInsert) {
				handler.drain(stack.copy(), IFluidHandler.FluidAction.EXECUTE);
			} else {
				handler.fill(stack.copy(), IFluidHandler.FluidAction.EXECUTE);
			}
		}
	}
}
