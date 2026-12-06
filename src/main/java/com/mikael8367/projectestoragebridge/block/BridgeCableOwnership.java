package com.mikael8367.projectestoragebridge.block;

import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;

/** Small fail-closed policy for persistent cable ownership. */
final class BridgeCableOwnership {

    private BridgeCableOwnership() {
    }

    /**
     * Returns a placement owner only when every trust condition is supplied by
     * the server-side placement callback. Item-stack NBT is deliberately absent
     * from this API.
     */
    static UUID ownerForPlacement(boolean serverWorld, boolean serverPlayer,
                                  boolean fakePlayer, boolean sameWorld, UUID playerId) {
        if (!serverWorld || !serverPlayer || fakePlayer || !sameWorld || playerId == null) {
            return null;
        }
        return playerId;
    }

    /**
     * A network has one usable owner only when it has at least one bridge cable
     * and every bridge cable is owned by the same real placer. Missing ownership
     * or mixed owners makes resolution ambiguous and therefore returns null.
     */
    static UUID uniqueOwner(Iterable<UUID> owners) {
        if (owners == null) {
            return null;
        }
        UUID unique = null;
        boolean found = false;
        for (UUID candidate : owners) {
            if (candidate == null) {
                return null;
            }
            if (!found) {
                unique = candidate;
                found = true;
            } else if (!unique.equals(candidate)) {
                return null;
            }
        }
        return found ? unique : null;
    }

    static void writeOwner(NBTTagCompound tag, String key, UUID owner) {
        if (tag == null || key == null) {
            return;
        }
        if (owner == null) {
            tag.removeTag(key);
        } else {
            tag.setString(key, owner.toString());
        }
    }

    static UUID readOwner(NBTTagCompound tag, String key) {
        if (tag == null || key == null || !tag.hasKey(key, net.minecraftforge.common.util.Constants.NBT.TAG_STRING)) {
            return null;
        }
        try {
            return UUID.fromString(tag.getString(key));
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
