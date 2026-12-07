package com.mikael8367.projectestoragebridge.integration;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Executes an ordered, source-by-source EMC debit. It treats an extract's
 * return value and the source's observed balance change as independent evidence.
 * A short extraction is compensated only through that same source, and only
 * when the source adapter can verify the exact pre/post state. This is synchronous
 * verification, not a crash-safe transaction or a guarantee against unrelated callbacks.
 */
final class VirtualEmcDebit {
    interface Source {
        String description();
        long readBalance();
        long extract(long requested, long expectedBefore);

        /** True only when this adapter's compensation callback has been audited as safe. */
        default boolean canRestore() { return false; }

        /** True only when post-throw reads and compensation are safe for this exact source. */
        default boolean canRecoverAfterThrow() { return false; }

        /** True only when an exact full debit may be committed after a throw, with no callback side effects. */
        default boolean canCommitAfterThrow() { return false; }

        boolean restore(long amount, long expectedAfter, long expectedBefore);
    }

    static final class Step {
        final Source source;
        final long amount;

        Step(Source source, long amount) {
            this.source = source;
            this.amount = amount;
        }
    }

    static final class Result {
        private final boolean debited;
        private final boolean rollbackVerified;
        private final boolean attempted;
        private final String reason;
        private final List<RuntimeException> failures;
        private final List<Change> committedChanges;
        private final List<RuntimeException> rollbackFailures = new ArrayList<>();
        private boolean rolledBack;
        private boolean rollbackAttempted;
        private boolean debitPreservedAfterFailedRollback;

        private Result(boolean debited, boolean rollbackVerified, boolean attempted,
                       String reason, List<RuntimeException> failures) {
            this(debited, rollbackVerified, attempted, reason, failures,
                Collections.<Change>emptyList());
        }

        private Result(boolean debited, boolean rollbackVerified, boolean attempted,
                       String reason, List<RuntimeException> failures,
                       List<Change> committedChanges) {
            this.debited = debited;
            this.rollbackVerified = rollbackVerified;
            this.attempted = attempted;
            this.reason = reason;
            this.failures = new ArrayList<>(failures);
            this.committedChanges = new ArrayList<>(committedChanges);
        }

        boolean isDebited() { return debited; }
        boolean isRollbackVerified() { return rollbackVerified; }
        boolean wasAttempted() { return attempted; }
        boolean isRolledBack() { return rolledBack; }
        synchronized boolean wasRollbackAttempted() { return rollbackAttempted; }
        synchronized boolean isDebitPreservedAfterFailedRollback() { return debitPreservedAfterFailedRollback; }
        String getReason() { return reason; }
        List<RuntimeException> getFailures() { return Collections.unmodifiableList(failures); }
        synchronized List<RuntimeException> getRollbackFailures() {
            return Collections.unmodifiableList(new ArrayList<>(rollbackFailures));
        }

        /**
         * Compensates a verified, already-committed debit only if every source still
         * has the exact post-debit balance. This is used when the caller cannot
         * complete item delivery. It never writes over a concurrent EMC change and
         * it can be executed only once.
         */
        synchronized boolean rollbackCommittedIfUnchanged() {
            if (!debited || rolledBack || rollbackAttempted || committedChanges.isEmpty()) {
                return false;
            }

            // Preflight every source before changing any of them. An external balance
            // mutation blocks the whole compensation; no partial refund is guessed.
            for (Change change : committedChanges) {
                if (!change.source.canRestore()) {
                    rollbackFailures.add(new IllegalStateException(
                        "Committed source cannot be safely restored: " + change.source.description()));
                    return false;
                }
                try {
                    long actual = change.source.readBalance();
                    if (actual != change.after) {
                        rollbackFailures.add(new IllegalStateException(
                            "Committed source changed before compensation: " + change.source.description()
                                + "; expected=" + change.after + ", actual=" + actual));
                        return false;
                    }
                } catch (RuntimeException error) {
                    rollbackFailures.add(error);
                    return false;
                }
            }

            rollbackAttempted = true;
            for (int index = committedChanges.size() - 1; index >= 0; index--) {
                Change change = committedChanges.get(index);
                if (!safeRestore(change.source, change.amount, change.after,
                    change.before, rollbackFailures)) {
                    // A multi-source compensation may have already refunded later
                    // sources. Re-debit only the exact amount restored from each source
                    // so a failed rollback cannot be mistaken for a full-price debit.
                    debitPreservedAfterFailedRollback = restoreCommittedDebitState(index);
                    if (!debitPreservedAfterFailedRollback) {
                        rollbackFailures.add(new IllegalStateException(
                            "Could not re-establish every committed EMC debit after partial compensation; item delivery is unsafe."));
                    }
                    return false;
                }
            }
            rolledBack = true;
            return true;
        }

        /** Re-debits any amount restored before a later compensation failed. */
        private boolean restoreCommittedDebitState(int failedRestoreIndex) {
            long[] currentBalances = new long[committedChanges.size()];
            for (int index = 0; index < committedChanges.size(); index++) {
                Change change = committedChanges.get(index);
                try {
                    long current = change.source.readBalance();
                    // Only sources already visited by the reverse compensation loop
                    // may be fully restored. Sources not yet visited must remain at
                    // their exact post-debit balance. The currently failing source may
                    // contain a measured partial restore; no other external mutation
                    // is interpreted as a refund created by this compensation.
                    if (index > failedRestoreIndex) {
                        if (current != change.before) {
                            rollbackFailures.add(new IllegalStateException(
                                "Previously restored source changed before debit preservation: "
                                    + change.source.description() + "; expected=" + change.before
                                    + ", actual=" + current));
                            return false;
                        }
                    } else if (index < failedRestoreIndex) {
                        if (current != change.after) {
                            rollbackFailures.add(new IllegalStateException(
                                "Not-yet-restored source changed during compensation: "
                                    + change.source.description() + "; expected=" + change.after
                                    + ", actual=" + current));
                            return false;
                        }
                    } else if (current < change.after || current > change.before) {
                        rollbackFailures.add(new IllegalStateException(
                            "The failed source left the safe compensation range: "
                                + change.source.description() + "; debitAfter=" + change.after
                                + ", current=" + current + ", debitBefore=" + change.before));
                        return false;
                    }
                    currentBalances[index] = current;
                } catch (RuntimeException error) {
                    rollbackFailures.add(error);
                    return false;
                }
            }

            for (int index = 0; index < committedChanges.size(); index++) {
                Change change = committedChanges.get(index);
                long current = currentBalances[index];
                long toReDebit = index > failedRestoreIndex
                    ? change.amount
                    : (index == failedRestoreIndex ? current - change.after : 0L);
                if (toReDebit == 0L) {
                    continue;
                }
                try {
                    long reported = change.source.extract(toReDebit, current);
                    long after = change.source.readBalance();
                    if (reported != toReDebit || after != change.after) {
                        rollbackFailures.add(new IllegalStateException(
                            "Could not re-establish exact committed debit at " + change.source.description()
                                + "; requested=" + toReDebit + ", reported=" + reported
                                + ", expectedAfter=" + change.after + ", actualAfter=" + after));
                        return false;
                    }
                } catch (RuntimeException error) {
                    rollbackFailures.add(new IllegalStateException(
                        "Re-debit failed after partial compensation at " + change.source.description(), error));
                    return false;
                }
            }

            for (Change change : committedChanges) {
                try {
                    if (change.source.readBalance() != change.after) {
                        rollbackFailures.add(new IllegalStateException(
                            "Committed debit did not return to its exact post-debit balance: "
                                + change.source.description()));
                        return false;
                    }
                } catch (RuntimeException error) {
                    rollbackFailures.add(error);
                    return false;
                }
            }
            return true;
        }
    }

    private static final class Change {
        final Source source;
        final long amount;
        final long before;
        final long after;

        Change(Source source, long amount, long before, long after) {
            this.source = source;
            this.amount = amount;
            this.before = before;
            this.after = after;
        }
    }

    private VirtualEmcDebit() { }

    static Result execute(List<Step> steps, long totalCost) {
        if (steps == null || totalCost <= 0L) {
            return rejected("invalid debit request", true, false, Collections.<RuntimeException>emptyList());
        }
        BigInteger planned = BigInteger.ZERO;
        for (Step step : steps) {
            if (step == null || step.source == null || step.amount <= 0L) {
                return rejected("invalid debit step", true, false, Collections.<RuntimeException>emptyList());
            }
            planned = planned.add(BigInteger.valueOf(step.amount));
        }
        if (!planned.equals(BigInteger.valueOf(totalCost))) {
            return rejected("source plan does not equal requested cost", true, false, Collections.<RuntimeException>emptyList());
        }

        List<Change> changes = new ArrayList<>();
        List<RuntimeException> failures = new ArrayList<>();
        boolean attempted = false;
        boolean untrustedCallbackTouched = false;
        for (int stepIndex = 0; stepIndex < steps.size(); stepIndex++) {
            Step step = steps.get(stepIndex);
            // Even a balance read can invoke unknown third-party code.
            untrustedCallbackTouched |= !step.source.canRecoverAfterThrow()
                && !step.source.canCommitAfterThrow();
            final long before;
            try {
                before = step.source.readBalance();
            } catch (RuntimeException error) {
                failures.add(error);
                boolean rolledBack = rollbackUnlessUntrusted(changes, failures, untrustedCallbackTouched);
                return rejected("cannot read " + step.source.description(), rolledBack, attempted, failures);
            }
            if (before < step.amount || before < 0L) {
                boolean rolledBack = rollbackUnlessUntrusted(changes, failures, untrustedCallbackTouched);
                return rejected("insufficient or corrupt balance at " + step.source.description()
                    + "; before=" + before + ", planned=" + step.amount, rolledBack, attempted, failures);
            }

            final long reported;
            attempted = true;
            try {
                reported = step.source.extract(step.amount, before);
            } catch (RuntimeException error) {
                // A callback's return value is unavailable. Recover its current mutation
                // only when this exact adapter is audited for identity/balance reads and
                // same-source restoration, or commit a narrowly whitelisted final source.
                // For a custom provider, even reading its post-throw balance is an arbitrary
                // callback and cannot prove its full side effects; do not infer a debit or
                // issue an item merely because it may have mutated by the requested amount.
                failures.add(error);
                long measured = Long.MIN_VALUE;
                boolean currentRestored = false;
                if (step.source.canCommitAfterThrow()) {
                    try {
                        long after = step.source.readBalance();
                        BigInteger delta = BigInteger.valueOf(before).subtract(BigInteger.valueOf(after));
                        if (stepIndex == steps.size() - 1 && delta.equals(BigInteger.valueOf(step.amount))
                            && priorChangesStillExact(changes, failures)) {
                            // A narrowly whitelisted final source may commit an exact debit
                            // even though its setter threw after mutation. Never infer a debit
                            // from a net account delta or accept a partial source change.
                            List<Change> committed = new ArrayList<>(changes);
                            committed.add(new Change(step.source, step.amount, before, after));
                            return new Result(true, true, true,
                                "exact final source debit verified after setter exception",
                                failures, committed);
                        }
                        measured = delta.signum() >= 0 && delta.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) <= 0
                            ? delta.longValue() : Long.MIN_VALUE;
                        failures.add(new IllegalStateException("Post-throw debit was not a committable exact final-source change at "
                            + step.source.description() + "; before=" + before + ", after=" + after
                            + ", requested=" + step.amount + ", observedDelta=" + delta));
                    } catch (RuntimeException readError) {
                        failures.add(readError);
                    }
                } else if (step.source.canRecoverAfterThrow() && step.source.canRestore()) {
                    try {
                        long after = step.source.readBalance();
                        BigInteger delta = BigInteger.valueOf(before).subtract(BigInteger.valueOf(after));
                        if (delta.signum() >= 0 && delta.compareTo(BigInteger.valueOf(step.amount)) <= 0) {
                            measured = delta.longValue();
                            currentRestored = measured == 0L && after == before
                                || measured > 0L && safeRestore(step.source, measured, after, before, failures);
                        } else {
                            failures.add(new IllegalStateException("Post-throw balance delta is outside 0..requested at "
                                + step.source.description() + "; before=" + before + ", after=" + after
                                + ", requested=" + step.amount + ", observedDelta=" + delta));
                        }
                    } catch (RuntimeException readError) {
                        failures.add(readError);
                    }
                }

                // An audited setter may also be whitelisted for exact final-source
                // commit. If its observed post-throw delta was not committable (partial
                // or a non-final step), recover it through the same exact-source guard.
                if (!currentRestored && measured != Long.MIN_VALUE
                    && step.source.canRecoverAfterThrow() && step.source.canRestore()) {
                    try {
                        long after = step.source.readBalance();
                        BigInteger delta = BigInteger.valueOf(before).subtract(BigInteger.valueOf(after));
                        if (delta.signum() >= 0 && delta.compareTo(BigInteger.valueOf(step.amount)) <= 0) {
                            measured = delta.longValue();
                            currentRestored = measured == 0L && after == before
                                || measured > 0L && safeRestore(step.source, measured, after, before, failures);
                        }
                    } catch (RuntimeException readError) {
                        failures.add(readError);
                    }
                }
                // An untrusted callback may have affected other sources or external EMC,
                // including ABA changes invisible in their current balances. Do not refund
                // earlier steps based on an incomplete picture of those side effects.
                boolean earlierRestored;
                if (!step.source.canRecoverAfterThrow() && !step.source.canCommitAfterThrow()) {
                    earlierRestored = changes.isEmpty();
                    if (!changes.isEmpty()) {
                        failures.add(new IllegalStateException("Earlier source compensation skipped after untrusted callback at "
                            + step.source.description() + "; manual reconciliation required"));
                    }
                } else {
                    earlierRestored = rollbackUnlessUntrusted(changes, failures, untrustedCallbackTouched);
                }
                return rejected("extract threw at " + step.source.description()
                    + "; requested=" + step.amount + ", before=" + before + ", observedDelta="
                    + (measured == Long.MIN_VALUE ? "unavailable/untrusted" : Long.toString(measured))
                    + ", currentSourceRestored=" + currentRestored
                    + (step.source.canRecoverAfterThrow() || step.source.canCommitAfterThrow()
                        ? "" : "; current-source recovery not verified")
                    + ", earlierSourcesRestored=" + earlierRestored,
                    currentRestored && earlierRestored, true, failures);
            }

            final long after;
            try {
                after = step.source.readBalance();
            } catch (RuntimeException error) {
                failures.add(error);
                rollbackUnlessUntrusted(changes, failures, untrustedCallbackTouched);
                return rejected("cannot verify extraction at " + step.source.description()
                    + "; current-source mutation is unknown", false, true, failures);
            }

            BigInteger measured = BigInteger.valueOf(before).subtract(BigInteger.valueOf(after));
            boolean reportedInRange = reported >= 0L && reported <= step.amount;
            boolean returnMatchesState = reportedInRange
                && measured.equals(BigInteger.valueOf(reported));
            if (!returnMatchesState || reported != step.amount) {
                boolean currentRestored = false;
                if (returnMatchesState && reported > 0L && step.source.canRestore()) {
                    currentRestored = safeRestore(step.source, reported, after, before, failures);
                } else if (returnMatchesState && reported == 0L && after == before) {
                    currentRestored = true;
                }
                if (!returnMatchesState) {
                    failures.add(new IllegalStateException("Extraction return/state mismatch at "
                        + step.source.description() + "; requested=" + step.amount
                        + ", reported=" + reported + ", observedDelta=" + measured));
                }
                boolean earlierRestored = rollbackUnlessUntrusted(changes, failures, untrustedCallbackTouched);
                return rejected("short or inconsistent extraction at " + step.source.description()
                    + "; requested=" + step.amount + ", reported=" + reported
                    + ", observedDelta=" + measured + ", currentSourceRestored=" + currentRestored
                    + (reported > 0L && !step.source.canRestore()
                        ? ", compensation not verified (no addEmc called)" : "")
                    + ", earlierSourcesRestored=" + earlierRestored,
                    currentRestored && earlierRestored, true, failures);
            }
            changes.add(new Change(step.source, step.amount, before, after));
        }

        // A later item callback may have changed an earlier source. Never overwrite
        // such an intervening mutation with an automatic compensation.
        for (Change change : changes) {
            try {
                long actual = change.source.readBalance();
                if (actual != change.after) {
                    failures.add(new IllegalStateException("Source balance changed after extraction: "
                        + change.source.description() + "; expected=" + change.after + ", actual=" + actual));
                    return rejected("source changed after its debit: " + change.source.description()
                        + "; expected=" + change.after + ", actual=" + actual, false, true, failures);
                }
            } catch (RuntimeException error) {
                failures.add(error);
                return rejected("final source read failed: " + change.source.description(), false, true, failures);
            }
        }
        return new Result(true, true, true, "exact source debits verified",
            Collections.<RuntimeException>emptyList(), changes);
    }

    private static boolean priorChangesStillExact(List<Change> changes, List<RuntimeException> failures) {
        for (Change change : changes) {
            try {
                long actual = change.source.readBalance();
                if (actual != change.after) {
                    failures.add(new IllegalStateException("Earlier source changed before post-throw commit: "
                        + change.source.description() + "; expected=" + change.after + ", actual=" + actual));
                    return false;
                }
            } catch (RuntimeException error) {
                failures.add(error);
                return false;
            }
        }
        return true;
    }

    private static boolean rollbackUnlessUntrusted(List<Change> changes, List<RuntimeException> failures,
                                                   boolean untrustedCallbackTouched) {
        if (untrustedCallbackTouched && !changes.isEmpty()) {
            failures.add(new IllegalStateException("Compensation skipped after untrusted callback; manual reconciliation required"));
            return false;
        }
        return rollback(changes, failures);
    }

    private static boolean rollback(List<Change> changes, List<RuntimeException> failures) {
        boolean complete = true;
        for (int index = changes.size() - 1; index >= 0; index--) {
            Change change = changes.get(index);
            if (!safeRestore(change.source, change.amount, change.after, change.before, failures)) {
                complete = false;
            }
        }
        return complete;
    }

    private static boolean safeRestore(Source source, long amount, long expectedAfter, long expectedBefore,
                                       List<RuntimeException> failures) {
        if (!source.canRestore()) {
            failures.add(new IllegalStateException("Compensation not verified for " + source.description()
                + "; amount=" + amount + ", expectedAfter=" + expectedAfter
                + ", expectedBefore=" + expectedBefore + "; restore callback was not invoked"));
            return false;
        }
        try {
            boolean restored = source.restore(amount, expectedAfter, expectedBefore);
            long actual = source.readBalance();
            if (!restored || actual != expectedBefore) {
                failures.add(new IllegalStateException("Rollback not verified for " + source.description()
                    + "; expected balance=" + expectedBefore + ", actual=" + actual
                    + ", restoreReturned=" + restored));
                return false;
            }
            return true;
        } catch (RuntimeException error) {
            failures.add(new IllegalStateException("Rollback callback failed for " + source.description()
                + "; expected balance=" + expectedBefore, error));
            return false;
        }
    }

    private static Result rejected(String reason, boolean rollbackVerified, boolean attempted,
                                   List<RuntimeException> failures) {
        return new Result(false, rollbackVerified, attempted, reason, failures);
    }
}
