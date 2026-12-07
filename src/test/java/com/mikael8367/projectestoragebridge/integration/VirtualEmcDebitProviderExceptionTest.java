package com.mikael8367.projectestoragebridge.integration;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import org.junit.Test;
import static org.junit.Assert.*;

/** Regression tests for provider setters that throw after changing their EMC field. */
public final class VirtualEmcDebitProviderExceptionTest {
    @Test
    public void exactFullFinalProviderDebitAfterThrowIsCommittedOnce() {
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertTrue(result.getReason(), result.isDebited());
        assertEquals("full debit must be retained exactly once", 13L, provider.balance);
        assertEquals("no speculative setEmc compensation", 0, provider.restoreCalls);
        assertEquals("throw is retained for diagnostics", 1, result.getFailures().size());
    }

    @Test
    public void partialTrustedProviderDebitAfterThrowIsNotGuessedOrRefunded() {
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.maxDebit = 3L;
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertFalse(result.getReason(), result.isDebited());
        assertEquals("partial provider delta is left visible for reconciliation, not guessed", 17L, provider.balance);
        assertEquals("provider setEmc is not called to reverse an ambiguous delta", 0, provider.restoreCalls);
        assertFalse("ambiguous provider mutation cannot claim rollback", result.isRollbackVerified());
    }

    @Test
    public void customProviderCannotCommitFullPostThrowDeltaOrReadBackArbitrarily() {
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.trustedForCommit = false;
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertFalse("missing return value from a custom callback cannot authorize item delivery", result.isDebited());
        assertEquals("exact-looking custom-provider mutation remains for reconciliation", 13L, provider.balance);
        assertEquals("no speculative custom setEmc compensation", 0, provider.restoreCalls);
        assertEquals("do not invoke an untrusted provider getter after its setter throws", 1, provider.readCalls);
    }

    @Test
    public void customProviderPartialThrowDoesNotGuessRefundOrDeliver() {
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.trustedForCommit = false;
        provider.maxDebit = 3L;
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertFalse(result.isDebited());
        assertEquals("partial custom debit is left untouched for reconciliation", 17L, provider.balance);
        assertEquals(0, provider.restoreCalls);
        assertEquals(1, provider.readCalls);
    }

    @Test
    public void customProviderThrowWithAdversarialCallbackNeverRestoresThirdPartySource() {
        final FakeStarSource star = new FakeStarSource(10L);
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.trustedForCommit = false;
        provider.duringMutation = new Runnable() {
            @Override public void run() { star.balance = 9L; }
        };
        VirtualEmcDebit.Result result = VirtualEmcDebit.execute(Arrays.asList(
            new VirtualEmcDebit.Step(star, 2L), new VirtualEmcDebit.Step(provider, 5L)
        ), 7L);
        assertFalse("a callback exception with unmeasured side effects must fail closed", result.isDebited());
        assertEquals("callback changed earlier balance and no refund was attempted", 9L, star.balance);
        assertEquals("provider mutation remains visible for reconciliation", 15L, provider.balance);
        assertEquals("never invoke third-party addEmc during compensation", 0, star.restoreCalls);
        assertEquals("provider is not speculatively compensated", 0, provider.restoreCalls);
        assertEquals("custom getter is not called after the thrown setter", 1, provider.readCalls);
    }

    @Test
    public void untrustedCallbackCannotTriggerRollbackEvenWhenPriorBalanceStillMatches() {
        final FakeStarSource star = new FakeStarSource(10L);
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.trustedForCommit = false;
        final long[] externalEmc = {0L};
        provider.duringMutation = new Runnable() {
            @Override public void run() { externalEmc[0] += 2L; }
        };
        VirtualEmcDebit.Result result = VirtualEmcDebit.execute(Arrays.asList(
            new VirtualEmcDebit.Step(star, 2L), new VirtualEmcDebit.Step(provider, 5L)
        ), 7L);
        assertFalse(result.isDebited());
        assertEquals(8L, star.balance);
        assertEquals(2L, externalEmc[0]);
        assertEquals(0, star.restoreCalls);
        assertFalse(result.isRollbackVerified());
    }

    @Test
    public void earlierSourceConflictPreventsPostThrowDelivery() {
        FakeStarSource star = new FakeStarSource(10L);
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.duringMutation = new Runnable() {
            @Override public void run() { star.balance = 9L; }
        };
        VirtualEmcDebit.Result result = VirtualEmcDebit.execute(Arrays.asList(
            new VirtualEmcDebit.Step(star, 2L), new VirtualEmcDebit.Step(provider, 5L)
        ), 7L);
        assertFalse("concurrent source mutation must fail closed", result.isDebited());
        assertEquals("conflicting star balance must not be overwritten", 9L, star.balance);
        assertEquals("provider debit is not refunded speculatively", 15L, provider.balance);
    }

    @Test
    public void successfulProviderReturnCannotHideCallbackMutationOfEarlierStar() {
        final FakeStarSource star = new FakeStarSource(10L);
        ProviderSource provider = new ProviderSource(20L);
        provider.trustedForCommit = false;
        provider.duringMutation = new Runnable() {
            @Override public void run() { star.balance = 9L; }
        };
        VirtualEmcDebit.Result result = VirtualEmcDebit.execute(Arrays.asList(
            new VirtualEmcDebit.Step(star, 2L), new VirtualEmcDebit.Step(provider, 5L)
        ), 7L);
        assertFalse("exact provider return cannot mask mutation to an earlier source", result.isDebited());
        assertEquals("callback-mutated star is not overwritten", 9L, star.balance);
        assertEquals("provider debit remains visible for reconciliation", 15L, provider.balance);
        assertEquals("third-party star compensation is never attempted", 0, star.restoreCalls);
        assertEquals("custom provider compensation is never attempted", 0, provider.restoreCalls);
    }

    @Test
    public void providerBalanceConflictPreventsPostThrowDelivery() {
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        provider.concurrentDelta = 1L;
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertFalse("observed delta is not exactly the request", result.isDebited());
        assertEquals("no inferred refund or added item", 14L, provider.balance);
        assertEquals(0, provider.restoreCalls);
    }

    @Test
    public void providerMustBeTheFinalPlannedSourceForPostThrowCommit() {
        ProviderSource provider = new ProviderSource(20L);
        provider.throwAfterMutation = true;
        FakeStarSource later = new FakeStarSource(10L);
        VirtualEmcDebit.Result result = VirtualEmcDebit.execute(Arrays.asList(
            new VirtualEmcDebit.Step(provider, 5L), new VirtualEmcDebit.Step(later, 2L)
        ), 7L);
        assertFalse("a provider exception before later steps cannot commit", result.isDebited());
        assertEquals(15L, provider.balance);
        assertEquals("later source was not debited", 10L, later.balance);
    }

    @Test
    public void onlyExactProjectEDefaultProviderTypeCanBeWhitelisted() {
        assertFalse("API interface is not a concrete audited implementation",
            VirtualKnowledgeNetworkHooks.isTrustedProjectEDefaultProviderClass(IKnowledgeProvider.class));
        assertFalse("custom test provider must remain untrusted",
            VirtualKnowledgeNetworkHooks.isTrustedProjectEDefaultProviderClass(ProviderSource.class));
        assertFalse("null is never trusted",
            VirtualKnowledgeNetworkHooks.isTrustedProjectEDefaultProviderClass(null));
    }

    @Test
    public void verifiedCommittedProviderDebitCanBeRolledBackBeforeDelivery() {
        ProviderSource provider = new ProviderSource(20L);
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertTrue(result.isDebited());
        assertEquals(13L, provider.balance);
        assertTrue("exact committed default-provider debit should compensate on delivery failure",
            result.rollbackCommittedIfUnchanged());
        assertEquals(20L, provider.balance);
        assertEquals(1, provider.restoreCalls);
        assertFalse("committed debit cannot be refunded twice", result.rollbackCommittedIfUnchanged());
    }

    @Test
    public void committedProviderRollbackDoesNotOverwriteConcurrentEmcChange() {
        ProviderSource provider = new ProviderSource(20L);
        VirtualEmcDebit.Result result = debit(provider, 7L);
        assertTrue(result.isDebited());
        provider.balance = 14L; // another system changed EMC after the committed debit
        assertFalse(result.rollbackCommittedIfUnchanged());
        assertEquals("concurrent EMC is never overwritten", 14L, provider.balance);
        assertEquals("restore callback is not invoked after a stale preflight", 0, provider.restoreCalls);
    }

    private static VirtualEmcDebit.Result debit(ProviderSource source, long cost) {
        List<VirtualEmcDebit.Step> steps = Collections.singletonList(new VirtualEmcDebit.Step(source, cost));
        return VirtualEmcDebit.execute(steps, cost);
    }

    /** Deterministic stand-in for the audited direct-field provider adapter behavior. */
    private static final class ProviderSource implements VirtualEmcDebit.Source {
        private long balance;
        private long maxDebit = Long.MAX_VALUE;
        private long concurrentDelta;
        private boolean throwAfterMutation;
        private boolean trustedForCommit = true;
        private int restoreCalls;
        private int readCalls;
        private Runnable duringMutation;

        private ProviderSource(long balance) { this.balance = balance; }
        @Override public String description() { return "test ProjectE provider"; }
        @Override public long readBalance() { readCalls++; return balance; }
        @Override public long extract(long requested, long expectedBefore) {
            if (balance != expectedBefore) throw new IllegalStateException("balance changed");
            balance -= Math.min(requested, maxDebit);
            if (duringMutation != null) duringMutation.run();
            balance += concurrentDelta;
            if (throwAfterMutation) throw new IllegalStateException("simulated post-setEmc exception");
            return Math.min(requested, maxDebit);
        }
        @Override public boolean canRestore() { return trustedForCommit; }
        @Override public boolean canRecoverAfterThrow() {
            // The production provider may commit only an exact full final debit
            // after a setter exception; an estimated partial delta is not refundable.
            return false;
        }
        @Override public boolean canCommitAfterThrow() { return trustedForCommit; }
        @Override public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            restoreCalls++;
            if (!trustedForCommit || amount <= 0L || balance != expectedAfter
                || expectedBefore - expectedAfter != amount) return false;
            balance = expectedBefore;
            return true;
        }
    }

    private static final class FakeStarSource implements VirtualEmcDebit.Source {
        private long balance;
        private int restoreCalls;
        private FakeStarSource(long balance) { this.balance = balance; }
        @Override public String description() { return "test Klein star"; }
        @Override public long readBalance() { return balance; }
        @Override public long extract(long requested, long expectedBefore) {
            if (balance != expectedBefore || balance < requested) throw new IllegalStateException("star changed");
            balance -= requested;
            return requested;
        }
        @Override public boolean canRestore() { return true; }
        @Override public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            restoreCalls++;
            if (balance != expectedAfter) return false;
            balance = expectedBefore;
            return true;
        }
    }
}
