package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import moze_intel.projecte.utils.ItemHelper;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VirtualTemplateMatcherTest {

    @BeforeClass
    public static void bootstrap() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void requestMustMatchCanonicalNbtAndReturnsTheLearnedTemplate() {
        ItemStack learned = new ItemStack(Items.DIAMOND);
        NBTTagCompound learnedTag = new NBTTagCompound();
        learnedTag.setString("variant", "learned");
        learned.setTagCompound(learnedTag);

        ItemStack expectedVisibleStack = ItemHelper.getNormalizedStack(learned.copy());
        expectedVisibleStack.setCount(1);
        ItemStack request = expectedVisibleStack.copy();
        request.setCount(32);
        ItemStack resolved = VirtualTemplateMatcher.findExactMatch(request, Collections.singletonList(learned));

        assertFalse(resolved.isEmpty());
        assertEquals(1, resolved.getCount());
        assertEquals(expectedVisibleStack.getTagCompound(), resolved.getTagCompound());
        assertTrue(ItemStack.areItemStackTagsEqual(expectedVisibleStack, resolved));
    }

    @Test
    public void sameItemAndMetadataWithDifferentNbtIsRejected() {
        ItemStack learned = new ItemStack(Items.DIAMOND);
        NBTTagCompound learnedTag = new NBTTagCompound();
        learnedTag.setString("variant", "learned");
        learned.setTagCompound(learnedTag);

        ItemStack request = new ItemStack(Items.DIAMOND);
        NBTTagCompound requestTag = new NBTTagCompound();
        requestTag.setString("variant", "client-forged");
        request.setTagCompound(requestTag);

        assertTrue(VirtualTemplateMatcher.findExactMatch(request, Collections.singletonList(learned)).isEmpty());
    }

    @Test
    public void differentMetadataVariantIsRejected() {
        ItemStack learned = new ItemStack(Items.DYE, 1, 1);
        ItemStack request = new ItemStack(Items.DYE, 1, 2);

        assertTrue(VirtualTemplateMatcher.findExactMatch(request, Collections.singletonList(learned)).isEmpty());
    }

    @Test
    public void unknownAndInvalidRequestsFailClosed() {
        ItemStack request = new ItemStack(Items.DIAMOND);
        assertTrue(VirtualTemplateMatcher.findExactMatch(request, Collections.<ItemStack>emptyList()).isEmpty());
        assertTrue(VirtualTemplateMatcher.findExactMatch(null, Collections.<ItemStack>emptyList()).isEmpty());
        assertTrue(VirtualTemplateMatcher.findExactMatch(ItemStack.EMPTY, Collections.singletonList(request)).isEmpty());
    }
}
