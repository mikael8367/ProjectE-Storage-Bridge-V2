package com.mikael8367.projectestoragebridge.integration;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Prevents nested virtual withdrawals for the same player during one transaction. */
final class VirtualWithdrawalGuard {

    private static final Set<UUID> IN_PROGRESS = new HashSet<>();

    private VirtualWithdrawalGuard() {
    }

    static synchronized boolean tryAcquire(UUID playerId) {
        return playerId != null && IN_PROGRESS.add(playerId);
    }

    static synchronized void release(UUID playerId) {
        if (playerId != null) {
            IN_PROGRESS.remove(playerId);
        }
    }
}
