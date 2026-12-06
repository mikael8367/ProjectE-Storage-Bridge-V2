package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ModInfo;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LegacyKnowledgeLedgerDiagnosticTest {

    @BeforeClass
    public static void bootstrapMinecraft() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void missingLedgerIsAnEmptyValidSnapshot() {
        LegacyKnowledgeLedgerDiagnostic.Snapshot snapshot =
            LegacyKnowledgeLedgerDiagnostic.inspect(new NBTTagCompound());

        assertEquals(0, snapshot.getRecordCount());
        assertEquals(0, snapshot.getMalformedRecordCount());
        assertFalse(snapshot.hasMalformedStructure());
    }

    @Test
    public void countsLegacyRecordsWithoutMutatingPlayerNbt() {
        NBTTagCompound root = ledgerRoot();
        NBTTagList entries = new NBTTagList();
        entries.appendTag(new ItemStack(Blocks.STONE).writeToNBT(new NBTTagCompound()));
        entries.appendTag(new ItemStack(Blocks.DIRT).writeToNBT(new NBTTagCompound()));
        root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
            .getCompoundTag(ModInfo.MOD_ID).setTag("temporary_network_knowledge", entries);
        NBTTagCompound before = root.copy();

        LegacyKnowledgeLedgerDiagnostic.Snapshot snapshot = LegacyKnowledgeLedgerDiagnostic.inspect(root);

        assertEquals(2, snapshot.getRecordCount());
        assertEquals(0, snapshot.getMalformedRecordCount());
        assertFalse(snapshot.hasMalformedStructure());
        assertEquals(before, root);
    }

    @Test
    public void wrongContainerAndWrongListElementTypeAreReportedMalformed() {
        NBTTagCompound wrongPersistedType = new NBTTagCompound();
        wrongPersistedType.setString(EntityPlayer.PERSISTED_NBT_TAG, "not-a-compound");
        assertTrue(LegacyKnowledgeLedgerDiagnostic.inspect(wrongPersistedType).hasMalformedStructure());

        NBTTagCompound wrongListType = ledgerRoot();
        wrongListType.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
            .getCompoundTag(ModInfo.MOD_ID).setString("temporary_network_knowledge", "not-a-list");
        assertTrue(LegacyKnowledgeLedgerDiagnostic.inspect(wrongListType).hasMalformedStructure());

        NBTTagCompound wrongListElement = ledgerRoot();
        NBTTagList strings = new NBTTagList();
        strings.appendTag(new NBTTagString("not-an-item-stack"));
        wrongListElement.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
            .getCompoundTag(ModInfo.MOD_ID).setTag("temporary_network_knowledge", strings);
        assertTrue(LegacyKnowledgeLedgerDiagnostic.inspect(wrongListElement).hasMalformedStructure());
    }

    @Test
    public void malformedItemRecordIsCountedButNotDeserializedIntoWorldState() {
        NBTTagCompound root = ledgerRoot();
        NBTTagList entries = new NBTTagList();
        NBTTagCompound invalidStack = new NBTTagCompound();
        invalidStack.setString("id", "psb_test:missing_item");
        invalidStack.setString("Count", "wrong-tag-type");
        invalidStack.setShort("Damage", (short) 0);
        entries.appendTag(invalidStack);
        root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
            .getCompoundTag(ModInfo.MOD_ID).setTag("temporary_network_knowledge", entries);
        NBTTagCompound before = root.copy();

        LegacyKnowledgeLedgerDiagnostic.Snapshot snapshot = LegacyKnowledgeLedgerDiagnostic.inspect(root);

        assertEquals(1, snapshot.getRecordCount());
        assertEquals(1, snapshot.getMalformedRecordCount());
        assertFalse(snapshot.hasMalformedStructure());
        assertEquals(before, root);
    }

    private static NBTTagCompound ledgerRoot() {
        NBTTagCompound root = new NBTTagCompound();
        NBTTagCompound persisted = new NBTTagCompound();
        NBTTagCompound modData = new NBTTagCompound();
        modData.setTag("temporary_network_knowledge", new NBTTagList());
        persisted.setTag(ModInfo.MOD_ID, modData);
        root.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
        return root;
    }
}
