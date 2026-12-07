package com.mikael8367.projectestoragebridge.integration;

import java.util.ArrayList;
import java.util.List;

/** Retires each resolved ownership claim before attempting the next one. */
final class TemporaryKnowledgeCleanup {
    interface Resolver<T> { boolean resolve(T entry); }
    interface Ledger<T> { void save(List<T> remaining); }

    private TemporaryKnowledgeCleanup() { }

    static <T> void process(List<T> entries, Resolver<T> resolver, Ledger<T> ledger) {
        List<T> remaining = new ArrayList<>(entries);
        int index = 0;
        while (index < remaining.size()) {
            if (!resolver.resolve(remaining.get(index))) {
                index++;
                continue;
            }
            remaining.remove(index);
            // Do not try another item until the successful resolution is recorded.
            // If saving throws, leave later items untouched and let the caller retry.
            ledger.save(new ArrayList<>(remaining));
        }
    }
}
