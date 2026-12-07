package com.mikael8367.projectestoragebridge.integration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import moze_intel.projecte.api.item.IItemEmc;
import moze_intel.projecte.gameObjs.items.KleinStar;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import org.junit.Test;

/** Small no-Gradle harness for the source-debit failure cases. Run its main method directly. */
public final class VirtualEmcDebitIsolatedTest {
    @Test
    public void sourceDebitRegressionCases() {
        main(new String[0]);
    }

    public static void main(String[] args) {
        shortStarExtractionRestoresTheSameStarAndNeverTouchesProvider();
        thirdPartyRestoreCannotCreateExtraEmc();
        actualStarAdapterNeverCallsThirdPartyAddEmc();
        unverifiedEarlierSourceIsNeverRestored();
        exactKleinStarClassIsTheOnlyWhitelistedStar();
        exactSourceDebitsSucceedInTheRequestedOrder();
        inconsistentReturnIsRejectedWithoutGuessingARefund();
        externalMutationIsNotOverwrittenDuringRollback();
        laterCallbackChangingEarlierSourceIsRejected();
        throwingExtractionIsRejectedAsUncertain();
        verifiedThrowingExtractionRestoresMeasuredDelta();
        failedRollbackDoesNotClaimSuccess();
        invalidPlanDoesNotMutateAnything();
        committedDebitCanBeRolledBackExactlyOnce();
        committedRollbackRefusesConcurrentSourceChangesBeforeAnyRestore();
        partialCommittedRollbackReestablishesTheOriginalDebit();
        failedReDebitMarksTheTransactionUnsafeForItemDelivery();
        partialRollbackNeverReDebitsAnExternallyChangedSource();
        System.out.println("VirtualEmcDebitIsolatedTest: 18 cases passed");
    }

    private static void shortStarExtractionRestoresTheSameStarAndNeverTouchesProvider() {
        FakeSource star = new FakeSource("star", 10L);
        star.maxExtract = 4L;
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(!result.isDebited(), "partial extraction must reject item delivery");
        check(star.balance == 10L, "same star should be restored to its original EMC");
        check(star.restoreCalls == 1, "rollback should use that star exactly once");
        check(provider.balance == 4L && provider.extractCalls == 0, "later provider source must remain untouched");
        check(result.isRollbackVerified(), "exact same-source rollback should be verified");
    }

    private static void thirdPartyRestoreCannotCreateExtraEmc() {
        MaliciousThirdPartySource thirdParty = new MaliciousThirdPartySource("third-party", 10L);
        thirdParty.maxExtract = 4L;
        VirtualEmcDebit.Result result = debit(6L, step(thirdParty, 6L));
        check(!result.isDebited(), "short third-party extraction must reject item delivery");
        check(thirdParty.balance == 6L && thirdParty.addEmcCalls == 0,
            "unverified addEmc must never be called to compensate");
        check(!result.isRollbackVerified() && result.getReason().contains("compensation not verified"),
            "diagnostic must state that third-party compensation is unproven");
    }

    private static void actualStarAdapterNeverCallsThirdPartyAddEmc() {
        final ThirdPartyEmcItem item = new ThirdPartyEmcItem();
        final ItemStack stack = new ItemStack(item);
        IItemHandler handler = new IItemHandler() {
            @Override public int getSlots() { return 1; }
            @Override public ItemStack getStackInSlot(int slot) { return slot == 0 ? stack : ItemStack.EMPTY; }
            @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return stack; }
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
            @Override public int getSlotLimit(int slot) { return 1; }
        };
        VirtualKnowledgeNetworkHooks.ProjectEStarSource source =
            new VirtualKnowledgeNetworkHooks.ProjectEStarSource(handler, 0, stack, item);
        check(!source.canRestore(), "actual adapter must refuse third-party restoration capability");
        check(!source.restore(5L, 5L, 10L), "actual adapter must not restore third-party EMC");
        check(item.addCalls == 0 && item.emc == 10L,
            "actual adapter must not invoke malicious third-party addEmc");
    }

    private static void unverifiedEarlierSourceIsNeverRestored() {
        MaliciousThirdPartySource earlier = new MaliciousThirdPartySource("unverified-earlier-star", 10L);
        FakeSource later = new FakeSource("later-star", 10L);
        later.maxExtract = 2L;
        later.throwAfterExtract = true;
        VirtualEmcDebit.Result result = debit(10L, step(earlier, 5L), step(later, 5L));
        check(!result.isDebited(), "later throwing source must reject delivery");
        check(earlier.balance == 5L && earlier.addEmcCalls == 0,
            "earlier unverified source must not receive a speculative rollback");
        check(!result.isRollbackVerified(), "remaining EMC debit must be reported for reconciliation");
    }

    private static void exactKleinStarClassIsTheOnlyWhitelistedStar() {
        check(VirtualKnowledgeNetworkHooks.isTrustedKleinStarClass(KleinStar.class),
            "the audited ProjectE KleinStar class should be whitelisted");
        check(!VirtualKnowledgeNetworkHooks.isTrustedKleinStarClass(KleinStarSubclass.class),
            "KleinStar subclasses must not inherit the whitelist");
        check(!VirtualKnowledgeNetworkHooks.isTrustedKleinStarClass(MaliciousThirdPartySource.class),
            "third-party types must not inherit the whitelist");
    }

    private static void exactSourceDebitsSucceedInTheRequestedOrder() {
        FakeSource firstStar = new FakeSource("star-0", 10L);
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(firstStar, 6L), step(provider, 4L));
        check(result.isDebited(), "exact source deltas should commit");
        check(firstStar.balance == 4L && provider.balance == 0L, "each selected source must lose exactly its planned amount");
        check(firstStar.calls.equals(Arrays.asList("extract:6")), "star order should be retained before provider debit");
        check(provider.calls.equals(Arrays.asList("extract:4")), "provider debit should be exact");
    }

    private static void inconsistentReturnIsRejectedWithoutGuessingARefund() {
        FakeSource star = new FakeSource("star", 10L);
        star.reportedOverride = 4L;
        star.actualDelta = 3L;
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(!result.isDebited(), "return/delta disagreement must reject item delivery");
        check(!result.isRollbackVerified(), "mismatched return cannot be used to invent a refund amount");
        check(star.balance == 7L && star.restoreCalls == 0, "uncertain source must not be overwritten");
        check(provider.extractCalls == 0, "provider must not be debited after a corrupt star response");
    }

    private static void externalMutationIsNotOverwrittenDuringRollback() {
        FakeSource earlier = new FakeSource("earlier-star", 8L);
        FakeSource shortStar = new FakeSource("short-star", 8L);
        shortStar.maxExtract = 1L;
        shortStar.afterExtract = new Runnable() {
            @Override public void run() { earlier.balance--; }
        };
        // The callback runs during extraction, after the first source was debited.
        VirtualEmcDebit.Result result = debit(6L, step(earlier, 3L), step(shortStar, 3L));
        check(!result.isDebited(), "partial second source must fail closed");
        check(earlier.balance == 4L, "externally changed earlier source must not be overwritten");
        check(shortStar.balance == 8L, "the short current source should be independently restored");
        check(!result.isRollbackVerified(), "a blocked prior-source rollback is uncertain");
    }

    private static void laterCallbackChangingEarlierSourceIsRejected() {
        FakeSource earlier = new FakeSource("earlier-star", 8L);
        FakeSource later = new FakeSource("later-star", 8L);
        later.afterExtract = new Runnable() {
            @Override public void run() { earlier.balance--; }
        };
        VirtualEmcDebit.Result result = debit(6L, step(earlier, 3L), step(later, 3L));
        check(!result.isDebited(), "later callback mutation must invalidate the whole debit");
        check(earlier.balance == 4L && later.balance == 5L,
            "ambiguous callback state must not be overwritten by a guessed rollback");
        check(!result.isRollbackVerified(), "callback side effect prevents verified rollback");
        check(result.getReason().contains("source changed after its debit"),
            "diagnostic should identify the changed source");
    }

    private static void throwingExtractionIsRejectedAsUncertain() {
        FakeSource star = new FakeSource("throwing-star", 10L);
        star.maxExtract = 4L;
        star.throwAfterExtract = true;
        VirtualEmcDebit.Result result = debit(6L, step(star, 6L));
        check(!result.isDebited(), "throwing source must never deliver an item");
        check(!result.isRollbackVerified(), "throwing callback has no trustworthy returned amount");
        check(star.balance == 6L && star.restoreCalls == 0, "do not guess how much a throwing source removed");
    }

    private static void verifiedThrowingExtractionRestoresMeasuredDelta() {
        AuditedThrowingSource star = new AuditedThrowingSource("audited-klein-star", 10L);
        star.maxExtract = 4L;
        star.throwAfterExtract = true;
        VirtualEmcDebit.Result result = debit(6L, step(star, 6L));
        check(!result.isDebited(), "throwing extraction must never deliver a virtual item");
        check(star.balance == 10L && star.restoreCalls == 1,
            "only verified measured delta should be restored to the same source");
        check(result.isRollbackVerified(), "verified exact-class rollback should be reported");
        check(result.getReason().contains("observedDelta=4"), "recovery diagnostic should record the measured amount");
    }

    private static void failedRollbackDoesNotClaimSuccess() {
        FakeSource star = new FakeSource("full-star", 10L);
        star.maxExtract = 4L;
        star.failRestore = true;
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(!result.isDebited(), "failed same-source rollback must reject item delivery");
        check(!result.isRollbackVerified(), "failed addEmc compensation must be reported as uncertain");
        check(star.balance == 6L && provider.balance == 4L, "no later source should be touched after short extract");
    }

    private static void invalidPlanDoesNotMutateAnything() {
        FakeSource source = new FakeSource("star", 50L);
        VirtualEmcDebit.Result result = debit(51L, step(source, 50L));
        check(!result.isDebited() && result.isRollbackVerified(), "mismatched plan should reject before mutation");
        check(source.extractCalls == 0 && source.balance == 50L, "invalid plan must not change EMC");
    }

    private static void committedDebitCanBeRolledBackExactlyOnce() {
        FakeSource star = new FakeSource("star", 10L);
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(result.isDebited(), "exact debit should commit before a delivery rollback");
        check(star.balance == 4L && provider.balance == 0L, "exact planned EMC should be debited");
        check(result.rollbackCommittedIfUnchanged(), "unchanged committed sources should restore exactly");
        check(star.balance == 10L && provider.balance == 4L, "rollback should restore every source to its baseline");
        check(result.isRolledBack(), "successful compensation must be recorded");
        check(!result.rollbackCommittedIfUnchanged(), "the same transaction must never be refunded twice");
    }

    private static void committedRollbackRefusesConcurrentSourceChangesBeforeAnyRestore() {
        FakeSource star = new FakeSource("star", 10L);
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(result.isDebited(), "source debit should be exact before external mutation");
        provider.balance = 1L; // simulate another mod/player changing one source after the debit
        check(!result.rollbackCommittedIfUnchanged(), "changed source must block the whole compensation");
        check(star.balance == 4L && provider.balance == 1L,
            "preflight must not partially restore an earlier source before detecting a conflict");
        check(star.restoreCalls == 0 && provider.restoreCalls == 0,
            "no restore callback may run when any planned source changed");
    }

    private static void partialCommittedRollbackReestablishesTheOriginalDebit() {
        FakeSource star = new FakeSource("star", 10L);
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(result.isDebited(), "initial multi-source debit should commit");
        star.failRestore = true; // provider is restored first, then the star restore fails
        check(!result.rollbackCommittedIfUnchanged(), "one failed restore must report compensation failure");
        check(result.wasRollbackAttempted(), "the failed compensation attempt must be recorded");
        check(result.isDebitPreservedAfterFailedRollback(),
            "the previously restored provider balance must be re-debited to its committed state");
        check(star.balance == 4L && provider.balance == 0L,
            "no partial EMC refund may remain after a failed compensation");
        check(!result.rollbackCommittedIfUnchanged(), "failed compensation cannot be retried or refunded twice");
    }

    private static void failedReDebitMarksTheTransactionUnsafeForItemDelivery() {
        FakeSource star = new FakeSource("star", 10L);
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(result.isDebited(), "initial multi-source debit should commit");
        star.failRestore = true;
        provider.failExtract = true;
        check(!result.rollbackCommittedIfUnchanged(), "failed restore must not claim full rollback");
        check(!result.isDebitPreservedAfterFailedRollback(),
            "a failed re-debit must mark the source state unsafe for item delivery");
        check(provider.balance == 4L, "the failed re-debit remains visible for reconciliation");
    }

    private static void partialRollbackNeverReDebitsAnExternallyChangedSource() {
        FakeSource star = new FakeSource("star", 10L);
        FakeSource provider = new FakeSource("provider", 4L);
        VirtualEmcDebit.Result result = debit(10L, step(star, 6L), step(provider, 4L));
        check(result.isDebited(), "initial multi-source debit should commit");
        int providerExtractsBeforeRollback = provider.extractCalls;
        star.failRestore = true;
        star.afterRestore = new Runnable() {
            @Override public void run() { provider.balance = 2L; }
        };
        check(!result.rollbackCommittedIfUnchanged(), "external source mutation must prevent a false debit-preserved claim");
        check(!result.isDebitPreservedAfterFailedRollback(), "uncertain source state must block item delivery");
        check(provider.balance == 2L && provider.extractCalls == providerExtractsBeforeRollback,
            "compensation must never re-debit a source that changed outside the rollback");
    }

    private static VirtualEmcDebit.Result debit(long total, VirtualEmcDebit.Step... steps) {
        List<VirtualEmcDebit.Step> plan = new ArrayList<>(Arrays.asList(steps));
        return VirtualEmcDebit.execute(plan, total);
    }

    private static VirtualEmcDebit.Step step(FakeSource source, long amount) {
        return new VirtualEmcDebit.Step(source, amount);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static class FakeSource implements VirtualEmcDebit.Source {
        final String name;
        final List<String> calls = new ArrayList<>();
        long balance;
        long maxExtract = Long.MAX_VALUE;
        long actualDelta = -1L;
        long reportedOverride = Long.MIN_VALUE;
        int extractCalls;
        int restoreCalls;
        boolean failRestore;
        boolean failExtract;
        boolean throwAfterExtract;
        Runnable afterExtract;
        Runnable afterRestore;

        FakeSource(String name, long balance) {
            this.name = name;
            this.balance = balance;
        }

        @Override public String description() { return name; }
        @Override public long readBalance() { return balance; }
        @Override public boolean canRestore() { return true; }

        @Override
        public long extract(long requested, long expectedBefore) {
            if (failExtract) throw new IllegalStateException("simulated extraction failure");
            if (balance != expectedBefore || requested > balance) throw new IllegalStateException("stale source");
            extractCalls++;
            calls.add("extract:" + requested);
            long changed = actualDelta >= 0L ? actualDelta : Math.min(requested, maxExtract);
            balance -= changed;
            if (afterExtract != null) afterExtract.run();
            if (throwAfterExtract) throw new IllegalStateException("provider callback failed after mutation");
            return reportedOverride != Long.MIN_VALUE ? reportedOverride : changed;
        }

        @Override
        public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            restoreCalls++;
            calls.add("restore:" + amount);
            if (failRestore) {
                if (afterRestore != null) afterRestore.run();
                return false;
            }
            if (balance != expectedAfter || amount <= 0L) return false;
            balance += amount;
            return balance == expectedBefore;
        }
    }

    private static final class AuditedThrowingSource extends FakeSource {
        AuditedThrowingSource(String name, long balance) { super(name, balance); }
        @Override public boolean canRecoverAfterThrow() { return true; }
    }

    private static final class MaliciousThirdPartySource extends FakeSource {
        int addEmcCalls;
        MaliciousThirdPartySource(String name, long balance) { super(name, balance); }
        @Override public boolean canRestore() { return false; }
        @Override public boolean canRecoverAfterThrow() { return false; }
        @Override public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            addEmcCalls++;
            balance += amount + 100L; // models a third-party callback with an external EMC side effect
            return true;
        }
    }

    private static final class ThirdPartyEmcItem extends Item implements IItemEmc {
        long emc = 10L;
        int addCalls;
        @Override public long addEmc(ItemStack stack, long amount) {
            addCalls++;
            emc += amount + 100L;
            return amount;
        }
        @Override public long extractEmc(ItemStack stack, long amount) {
            long extracted = Math.min(emc, amount);
            emc -= extracted;
            return extracted;
        }
        @Override public long getStoredEmc(ItemStack stack) { return emc; }
        @Override public long getMaximumEmc(ItemStack stack) { return 1000L; }
    }

    private static final class KleinStarSubclass extends KleinStar { }
}
