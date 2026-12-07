package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class EmcRecoverySecurityTest {
    @Test public void newlyLearnedEntryWithStaleClaimIsRolledBackNotRestored() {
        AtomicBoolean knowledge = new AtomicBoolean(true);
        AtomicBoolean staleClaim = new AtomicBoolean(false);
        boolean safe = ManualNetworkEmcHooks.recoverKnowledgeAfterFailedCredit(true, 1,
            () -> { knowledge.set(false); return true; },
            () -> { staleClaim.set(true); return true; });
        assertTrue(safe);
        assertFalse(knowledge.get());
        assertFalse(staleClaim.get());
    }

    @Test public void failedRollbackMustNotReturnItem() {
        AtomicBoolean restored = new AtomicBoolean(false);
        assertFalse(ManualNetworkEmcHooks.recoverKnowledgeAfterFailedCredit(true, 1,
            () -> false, () -> { restored.set(true); return true; }));
        assertFalse(restored.get());
    }

    @Test public void existingTemporaryKnowledgeRestoresClaim() {
        AtomicBoolean restored = new AtomicBoolean(false);
        assertTrue(ManualNetworkEmcHooks.recoverKnowledgeAfterFailedCredit(false, 1,
            () -> { fail("must not erase pre-existing knowledge"); return false; },
            () -> { restored.set(true); return true; }));
        assertTrue(restored.get());
        assertFalse(ManualNetworkEmcHooks.recoverKnowledgeAfterFailedCredit(false, 1,
            () -> true, () -> false));
    }

    @Test public void unchangedPermanentKnowledgeNeedsNoRollback() {
        assertTrue(ManualNetworkEmcHooks.recoverKnowledgeAfterFailedCredit(false, 0,
            () -> { fail("unexpected rollback"); return false; },
            () -> { fail("unexpected claim restoration"); return false; }));
    }

    @Test public void bothTransactionPathsUseSameGuard() throws Exception {
        assertGuardCalls("ManualNetworkEmcHooks", "insertManualStack");
        assertGuardCalls("VirtualKnowledgeNetworkHooks", "resolveVirtualRequest");
    }

    private void assertGuardCalls(String className, String methodName) throws Exception {
        String resource = "/com/mikael8367/projectestoragebridge/integration/" + className + ".class";
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertNotNull(in);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            boolean acquire = false, release = false;
            for (Object obj : node.methods) {
                MethodNode method = (MethodNode) obj;
                if (!methodName.equals(method.name)) continue;
                for (AbstractInsnNode insn : method.instructions.toArray()) {
                    if (!(insn instanceof MethodInsnNode)) continue;
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (!call.owner.endsWith("/VirtualWithdrawalGuard")) continue;
                    if ("tryAcquire".equals(call.name)) acquire = true;
                    if ("release".equals(call.name)) release = true;
                }
            }
            assertTrue(className + " must acquire shared guard", acquire);
            assertTrue(className + " must release shared guard", release);
        }
    }
}
