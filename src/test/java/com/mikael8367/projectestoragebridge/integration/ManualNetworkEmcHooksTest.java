package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ManualNetworkEmcHooksTest {

    @BeforeClass
    public static void bootstrapMinecraft() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void onlyPositiveEmcItemsInBridgeNetworksUseDirectConversion() {
        assertTrue(ManualNetworkEmcHooks.shouldConvertDirectly(true, 256L));
        assertFalse(ManualNetworkEmcHooks.shouldConvertDirectly(false, 256L));
        assertFalse(ManualNetworkEmcHooks.shouldConvertDirectly(true, 0L));
        assertFalse(ManualNetworkEmcHooks.shouldConvertDirectly(true, -1L));
    }

    @Test
    public void nbtItemsAreRejectedFromVirtualEmcAndDirectConversion() {
        ItemStack plain = new ItemStack(Items.DIAMOND, 1);
        assertTrue(VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(plain));

        ItemStack tagged = new ItemStack(Items.DIAMOND, 1);
        NBTTagCompound data = new NBTTagCompound();
        data.setString("payload", "valuable-data");
        tagged.setTagCompound(data);
        assertFalse(VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(tagged));

        assertFalse(VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(ItemStack.EMPTY));
        assertFalse(VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(null));
    }

    @Test
    public void acceptsOnlyRemaindersWithinSubmittedCount() {
        assertTrue(ManualNetworkEmcHooks.isValidRemainder(0, 64));
        assertTrue(ManualNetworkEmcHooks.isValidRemainder(32, 64));
        assertTrue(ManualNetworkEmcHooks.isValidRemainder(64, 64));
        assertFalse(ManualNetworkEmcHooks.isValidRemainder(-1, 64));
        assertFalse(ManualNetworkEmcHooks.isValidRemainder(65, 64));
    }

    @Test
    public void rejectsNegativeSubmittedCount() {
        assertFalse(ManualNetworkEmcHooks.isValidRemainder(0, -1));
    }

    @Test
    public void acceptsOnlyExactExtractedItemVariantAndAmount() {
        ItemStack template = new ItemStack(Items.DIAMOND, 1);
        ItemStack extracted = new ItemStack(Items.DIAMOND, 5);

        assertTrue(ManualNetworkEmcHooks.isExactExtraction(extracted, template, 5));
        assertFalse(ManualNetworkEmcHooks.isExactExtraction(extracted, template, 4));
        assertFalse(ManualNetworkEmcHooks.isExactExtraction(
            new ItemStack(Items.EMERALD, 5), template, 5
        ));
    }

    @Test
    public void exactExtractionMustPreserveNbt() {
        ItemStack template = new ItemStack(Items.DIAMOND, 1);
        NBTTagCompound expected = new NBTTagCompound();
        expected.setString("variant", "alpha");
        template.setTagCompound(expected);

        ItemStack sameVariant = new ItemStack(Items.DIAMOND, 2);
        sameVariant.setTagCompound(expected.copy());
        ItemStack differentVariant = new ItemStack(Items.DIAMOND, 2);
        NBTTagCompound other = new NBTTagCompound();
        other.setString("variant", "beta");
        differentVariant.setTagCompound(other);

        assertTrue(ManualNetworkEmcHooks.isExactExtraction(sameVariant, template, 2));
        assertFalse(ManualNetworkEmcHooks.isExactExtraction(differentVariant, template, 2));
    }
}
