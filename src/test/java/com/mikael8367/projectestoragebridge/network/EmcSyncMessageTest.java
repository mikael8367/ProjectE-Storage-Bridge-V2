package com.mikael8367.projectestoragebridge.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EmcSyncMessageTest {

    @BeforeClass
    public static void bootstrapMinecraft() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void preservesLongEmcBalanceAcrossPacketEncoding() {
        long balance = 4_741_953L;
        assertPacketRoundTrip(balance, ItemStack.EMPTY);
    }

    @Test
    public void transfersOnlyTheNewKnowledgeEntryWhenProvided() {
        ItemStack learned = new ItemStack(Items.DIAMOND, 1);
        EmcSyncMessage decoded = roundTrip(new EmcSyncMessage(987_654_321L, learned));

        assertEquals(987_654_321L, decoded.getEmc());
        assertTrue(ItemStack.areItemsEqual(learned, decoded.getLearnedStack()));
        assertTrue(ItemStack.areItemStackTagsEqual(learned, decoded.getLearnedStack()));
    }

    private static void assertPacketRoundTrip(long balance, ItemStack learned) {
        EmcSyncMessage decoded = roundTrip(new EmcSyncMessage(balance, learned));
        assertEquals(balance, decoded.getEmc());
        assertTrue(decoded.getLearnedStack().isEmpty());
    }

    private static EmcSyncMessage roundTrip(EmcSyncMessage original) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            original.toBytes(buffer);
            EmcSyncMessage decoded = new EmcSyncMessage();
            decoded.fromBytes(buffer);
            return decoded;
        } finally {
            buffer.release();
        }
    }
}
