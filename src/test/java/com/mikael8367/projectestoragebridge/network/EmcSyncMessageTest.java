package com.mikael8367.projectestoragebridge.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EmcSyncMessageTest {

    private static final UUID RECIPIENT = new UUID(0x123456789ABCDEFL, 0x0FEDCBA987654321L);
    private static final UUID OTHER_PLAYER = new UUID(0x1111111111111111L, 0x2222222222222222L);

    @BeforeClass
    public static void bootstrapMinecraft() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void commonPacketClassDoesNotLinkMinecraftClientClasses() throws Exception {
        String resource = "/com/mikael8367/projectestoragebridge/network/EmcSyncMessage.class";
        String constantPool = new String(bytesFromResource(resource), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertFalse("Dedicated-server packet class must not link Minecraft client classes",
            constantPool.contains("net/minecraft/client/Minecraft"));
    }

    @Test
    public void preservesLongEmcBalanceAcrossPacketEncoding() {
        assertPacketRoundTrip(4_741_953L, ItemStack.EMPTY);
    }

    @Test
    public void transfersOnlyTheNewKnowledgeEntryWhenProvided() {
        ItemStack learned = new ItemStack(Items.DIAMOND, 1);
        EmcSyncMessage decoded = roundTrip(new EmcSyncMessage(987_654_321L, learned, RECIPIENT));

        assertEquals(987_654_321L, decoded.getEmc());
        assertEquals(RECIPIENT, decoded.getPlayerId());
        assertTrue(decoded.isForPlayer(RECIPIENT));
        assertTrue(ItemStack.areItemsEqual(learned, decoded.getLearnedStack()));
        assertTrue(ItemStack.areItemStackTagsEqual(learned, decoded.getLearnedStack()));
    }

    @Test
    public void rejectsUpdatesForAnotherPlayer() {
        EmcSyncMessage decoded = roundTrip(new EmcSyncMessage(42L, ItemStack.EMPTY, RECIPIENT));
        assertTrue(decoded.isForPlayer(RECIPIENT));
        assertFalse(decoded.isForPlayer(OTHER_PLAYER));
        assertFalse(decoded.isForPlayer(null));
    }

    @Test
    public void missingRecipientNeverMatchesAnActivePlayer() {
        EmcSyncMessage decoded = roundTrip(new EmcSyncMessage(42L, ItemStack.EMPTY, null));
        assertEquals(null, decoded.getPlayerId());
        assertFalse(decoded.isForPlayer(RECIPIENT));
    }

    private static void assertPacketRoundTrip(long balance, ItemStack learned) {
        EmcSyncMessage decoded = roundTrip(new EmcSyncMessage(balance, learned, RECIPIENT));
        assertEquals(balance, decoded.getEmc());
        assertEquals(RECIPIENT, decoded.getPlayerId());
        assertTrue(decoded.getLearnedStack().isEmpty());
    }

    private static byte[] bytesFromResource(String resource) throws Exception {
        try (java.io.InputStream input = EmcSyncMessage.class.getResourceAsStream(resource)) {
            if (input == null) throw new AssertionError("Could not read common packet bytecode");
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toByteArray();
        }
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
