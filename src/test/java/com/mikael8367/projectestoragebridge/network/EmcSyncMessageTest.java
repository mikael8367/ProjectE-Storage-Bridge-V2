package com.mikael8367.projectestoragebridge.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EmcSyncMessageTest {

    @Test
    public void preservesLongEmcBalanceAcrossPacketEncoding() {
        long balance = 4_741_953L;
        EmcSyncMessage original = new EmcSyncMessage(balance);
        ByteBuf buffer = Unpooled.buffer();
        try {
            original.toBytes(buffer);
            EmcSyncMessage decoded = new EmcSyncMessage();
            decoded.fromBytes(buffer);
            assertEquals(balance, decoded.getEmc());
        } finally {
            buffer.release();
        }
    }
}
