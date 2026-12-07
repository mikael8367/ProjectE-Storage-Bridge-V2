package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.Assert.*;

public class TemporaryKnowledgeCleanupTest {
    @Test
    public void partialCleanupDoesNotRemoveNewlyRelearnedKnowledgeOnRetry() {
        Set<String> knowledge = new HashSet<>(Arrays.asList("diamond", "gold"));
        List<String> journal = new ArrayList<>(Arrays.asList("diamond", "gold"));
        TemporaryKnowledgeCleanup.process(new ArrayList<>(journal), entry -> {
            if (entry.equals("gold")) return false;
            knowledge.remove(entry);
            return true;
        }, remaining -> { journal.clear(); journal.addAll(remaining); });
        assertEquals(Arrays.asList("gold"), journal);
        knowledge.add("diamond"); // learned permanently between attempts
        TemporaryKnowledgeCleanup.process(new ArrayList<>(journal), entry -> {
            knowledge.remove(entry);
            return true;
        }, remaining -> { journal.clear(); journal.addAll(remaining); });
        assertTrue(knowledge.contains("diamond"));
        assertTrue(journal.isEmpty());
    }

    @Test
    public void failedPersistenceStopsBeforeTouchingLaterEntries() {
        List<String> touched = new ArrayList<>();
        try {
            TemporaryKnowledgeCleanup.process(Arrays.asList("one", "two"), entry -> {
                touched.add(entry);
                return true;
            }, remaining -> { throw new IllegalStateException("save failed"); });
            fail("expected failure");
        } catch (IllegalStateException expected) {
            assertEquals(Arrays.asList("one"), touched);
        }
    }

    @Test
    public void unresolvedEntriesRemainInJournal() {
        List<String> journal = new ArrayList<>(Arrays.asList("one", "two", "three"));
        TemporaryKnowledgeCleanup.process(new ArrayList<>(journal), entry -> !entry.equals("two"),
            remaining -> { journal.clear(); journal.addAll(remaining); });
        assertEquals(Arrays.asList("two"), journal);
    }
}
