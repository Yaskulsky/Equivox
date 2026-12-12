package com.yaskulsky.equivox.utils;

import com.yaskulsky.equivox.gameObjs.block_entities.WrappedItemHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.testframework.junit.EphemeralTestServerProvider;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EphemeralTestServerProvider.class)
@DisplayName("Test LegacyItemHandlerResourceHandler transaction safety")
class LegacyItemHandlerResourceHandlerTest {

	@BeforeAll
	static void bootstrapServer(MinecraftServer server) {
		Assertions.assertNotNull(server);
	}

	@Test
	@DisplayName("Simulated/aborted extract must not delete items from the underlying handler")
	void testAbortedExtractRollsBack() {
		ItemStackHandler backing = new ItemStackHandler(4);
		backing.setStackInSlot(0, new ItemStack(Items.DIAMOND, 16));
		ResourceHandler<ItemResource> wrapper = LegacyItemHandlerResourceHandler.of(
				new WrappedItemHandler(backing, WrappedItemHandler.WriteMode.OUT));
		Assertions.assertNotNull(wrapper);

		ItemResource diamond = ItemResource.of(Items.DIAMOND);
		try (Transaction tx = Transaction.openRoot()) {
			int simulated = wrapper.extract(0, diamond, 10, tx);
			Assertions.assertEquals(10, simulated);
			Assertions.assertEquals(6, backing.getStackInSlot(0).getCount());
			// Intentionally do NOT commit (abort / simulate)
		}

		// Slot must be completely restored after abort
		Assertions.assertEquals(16, backing.getStackInSlot(0).getCount());

		// Subsequent committed extract must succeed and leave 6
		try (Transaction tx = Transaction.openRoot()) {
			int extracted = wrapper.extract(0, diamond, 10, tx);
			Assertions.assertEquals(10, extracted);
			tx.commit();
		}
		Assertions.assertEquals(6, backing.getStackInSlot(0).getCount());
	}

	@Test
	@DisplayName("Extract with mismatched resource must return 0 and not touch slot")
	void testExtractMismatchedResource() {
		ItemStackHandler backing = new ItemStackHandler(2);
		backing.setStackInSlot(0, new ItemStack(Items.DIAMOND, 8));
		ResourceHandler<ItemResource> wrapper = LegacyItemHandlerResourceHandler.of(backing);
		Assertions.assertNotNull(wrapper);

		try (Transaction tx = Transaction.openRoot()) {
			int extracted = wrapper.extract(0, ItemResource.of(Items.COAL), 8, tx);
			Assertions.assertEquals(0, extracted);
			tx.commit();
		}
		Assertions.assertEquals(8, backing.getStackInSlot(0).getCount());
		Assertions.assertTrue(backing.getStackInSlot(0).is(Items.DIAMOND));
	}

	@Test
	@DisplayName("Simulated/aborted insert must not duplicate or persist items")
	void testAbortedInsertRollsBack() {
		ItemStackHandler backing = new ItemStackHandler(2);
		ResourceHandler<ItemResource> wrapper = LegacyItemHandlerResourceHandler.of(backing);
		Assertions.assertNotNull(wrapper);

		ItemResource diamond = ItemResource.of(Items.DIAMOND);
		try (Transaction tx = Transaction.openRoot()) {
			int inserted = wrapper.insert(0, diamond, 12, tx);
			Assertions.assertEquals(12, inserted);
			Assertions.assertEquals(12, backing.getStackInSlot(0).getCount());
			// Abort
		}
		Assertions.assertTrue(backing.getStackInSlot(0).isEmpty());

		try (Transaction tx = Transaction.openRoot()) {
			int inserted = wrapper.insert(0, diamond, 12, tx);
			Assertions.assertEquals(12, inserted);
			tx.commit();
		}
		Assertions.assertEquals(12, backing.getStackInSlot(0).getCount());
	}

	@Test
	@DisplayName("ResourceHandlerUtil.move transfers items cleanly even when target has limited space")
	void testMoveWithPartialTargetSpace() {
		ItemStackHandler sourceBacking = new ItemStackHandler(2);
		sourceBacking.setStackInSlot(0, new ItemStack(Items.DIAMOND, 64));
		ResourceHandler<ItemResource> source = LegacyItemHandlerResourceHandler.of(
				new WrappedItemHandler(sourceBacking, WrappedItemHandler.WriteMode.OUT));

		ItemStacksResourceHandler target = new ItemStacksResourceHandler(1);
		target.set(0, ItemResource.of(Items.DIAMOND), 60); // Only 4 slots of space left

		try (Transaction tx = Transaction.openRoot()) {
			int moved = ResourceHandlerUtil.move(source, target, r -> true, 16, tx);
			Assertions.assertEquals(4, moved);
			tx.commit();
		}

		Assertions.assertEquals(60, sourceBacking.getStackInSlot(0).getCount());
		Assertions.assertEquals(64, target.getAmountAsInt(0));
	}

	@Test
	@DisplayName("Nested transaction abort rolls back inner mutation without affecting outer commit")
	void testNestedTransactions() {
		ItemStackHandler backing = new ItemStackHandler(1);
		backing.setStackInSlot(0, new ItemStack(Items.DIAMOND, 20));
		ResourceHandler<ItemResource> wrapper = LegacyItemHandlerResourceHandler.of(backing);
		Assertions.assertNotNull(wrapper);

		ItemResource diamond = ItemResource.of(Items.DIAMOND);
		try (Transaction outer = Transaction.openRoot()) {
			Assertions.assertEquals(5, wrapper.extract(0, diamond, 5, outer));
			try (Transaction inner = Transaction.open(outer)) {
				Assertions.assertEquals(10, wrapper.extract(0, diamond, 10, inner));
				Assertions.assertEquals(5, backing.getStackInSlot(0).getCount());
				// Abort inner
			}
			Assertions.assertEquals(15, backing.getStackInSlot(0).getCount());
			outer.commit();
		}
		Assertions.assertEquals(15, backing.getStackInSlot(0).getCount());
	}
}
