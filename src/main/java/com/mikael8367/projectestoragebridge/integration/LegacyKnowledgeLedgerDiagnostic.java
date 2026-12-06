package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ModInfo;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.common.util.Constants;

/** Read-only inspection of this mod's persisted temporary-knowledge ledger. */
public final class LegacyKnowledgeLedgerDiagnostic {

    private static final String ITEMS_KEY = "temporary_network_knowledge";

    private LegacyKnowledgeLedgerDiagnostic() {
    }

    /**
     * Inspects only the supplied entity NBT. It never writes to it, reads a
     * capability, resolves another player, or accesses a world/chunk.
     */
    public static Snapshot inspect(NBTTagCompound entityData) {
        try {
            return inspectNbt(entityData);
        } catch (RuntimeException malformedNbt) {
            return new Snapshot(0, 0, true);
        }
    }

    private static Snapshot inspectNbt(NBTTagCompound entityData) {
        if (entityData == null) {
            return new Snapshot(0, 0, true);
        }

        if (!entityData.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
            return new Snapshot(0, 0, false);
        }
        if (entityData.getTagId(EntityPlayer.PERSISTED_NBT_TAG) != Constants.NBT.TAG_COMPOUND) {
            return new Snapshot(0, 0, true);
        }

        NBTTagCompound persisted = entityData.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        if (!persisted.hasKey(ModInfo.MOD_ID)) {
            return new Snapshot(0, 0, false);
        }
        if (persisted.getTagId(ModInfo.MOD_ID) != Constants.NBT.TAG_COMPOUND) {
            return new Snapshot(0, 0, true);
        }

        NBTTagCompound modData = persisted.getCompoundTag(ModInfo.MOD_ID);
        if (!modData.hasKey(ITEMS_KEY)) {
            return new Snapshot(0, 0, false);
        }

        NBTBase rawList = modData.getTag(ITEMS_KEY);
        if (!(rawList instanceof NBTTagList)) {
            return new Snapshot(0, 0, true);
        }

        NBTTagList list = (NBTTagList) rawList;
        if (list.getTagType() != 0 && list.getTagType() != Constants.NBT.TAG_COMPOUND) {
            // Keep the raw entry count visible, but never reinterpret a wrong-type list.
            return new Snapshot(list.tagCount(), 0, true);
        }

        int malformedEntries = 0;
        for (int index = 0; index < list.tagCount(); index++) {
            NBTTagCompound record = list.getCompoundTagAt(index);
            if (!isWellFormedStackRecord(record)) {
                malformedEntries++;
            }
        }
        return new Snapshot(list.tagCount(), malformedEntries, false);
    }

    private static boolean isWellFormedStackRecord(NBTTagCompound record) {
        return record.hasKey("id", Constants.NBT.TAG_STRING)
            && record.hasKey("Count", Constants.NBT.TAG_BYTE)
            && record.hasKey("Damage", Constants.NBT.TAG_SHORT)
            && (!record.hasKey("tag") || record.getTagId("tag") == Constants.NBT.TAG_COMPOUND)
            && (!record.hasKey("ForgeCaps") || record.getTagId("ForgeCaps") == Constants.NBT.TAG_COMPOUND);
    }

    public static final class Snapshot {
        private final int recordCount;
        private final int malformedRecordCount;
        private final boolean malformedStructure;

        private Snapshot(int recordCount, int malformedRecordCount, boolean malformedStructure) {
            this.recordCount = recordCount;
            this.malformedRecordCount = malformedRecordCount;
            this.malformedStructure = malformedStructure;
        }

        public int getRecordCount() {
            return recordCount;
        }

        public int getMalformedRecordCount() {
            return malformedRecordCount;
        }

        public boolean hasMalformedStructure() {
            return malformedStructure;
        }
    }
}
