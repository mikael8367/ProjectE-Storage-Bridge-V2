package com.mikael8367.projectestoragebridge.integration;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prevents a ProjectE/third-party callback from re-entering the same player's
 * manual conversion before the first EMC transaction has committed.
 */
final class ManualConversionGuard {

    private final Set<UUID> activePlayers =
        Collections.newSetFromMap(new ConcurrentHashMap<UUID, Boolean>());

    boolean tryAcquire(UUID playerId) {
        return playerId != null && activePlayers.add(playerId);
    }

    void release(UUID playerId) {
        if (playerId != null) {
            activePlayers.remove(playerId);
        }
    }
}
