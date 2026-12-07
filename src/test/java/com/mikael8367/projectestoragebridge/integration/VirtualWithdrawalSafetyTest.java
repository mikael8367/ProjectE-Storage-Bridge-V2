package com.mikael8367.projectestoragebridge.integration;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import java.io.InputStream;
import static org.junit.Assert.*;
/** Structural checks; not end-to-end transaction tests. */
public class VirtualWithdrawalSafetyTest {
    @Test public void noSpeculativeRefundAndExistingGuardsRemainConnected() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/com/mikael8367/projectestoragebridge/integration/VirtualKnowledgeNetworkHooks.class")) {
            assertNotNull(stream);
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, 0);
            MethodNode resolver = null;
            for (Object entry : node.methods) {
                MethodNode method = (MethodNode) entry;
                if ("resolveVirtualRequest".equals(method.name)) resolver = method;
            }
            assertNotNull(resolver);
            boolean debit = false, verify = false, acquire = false, release = false, matcher = false;
            boolean compensationRoute = false;
            boolean compensationMethod = false;
            for (AbstractInsnNode instruction : resolver.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (call.owner.endsWith("/TransmutationInventory")) {
                    assertNotEquals("No speculative refund", "addEmc", call.name);
                    if ("removeEmc".equals(call.name)) debit = true;
                }
                if (call.owner.endsWith("/VirtualDebitVerification") && "isExactDebit".equals(call.name)) verify = true;
                if (call.owner.endsWith("/VirtualEmcDebit") && "execute".equals(call.name)) debit = true;
                if (call.owner.endsWith("/VirtualKnowledgeNetworkHooks")
                    && "rollbackCommittedWithdrawal".equals(call.name)) compensationRoute = true;
                if (call.owner.endsWith("/VirtualWithdrawalGuard") && "tryAcquire".equals(call.name)) acquire = true;
                if (call.owner.endsWith("/VirtualWithdrawalGuard") && "release".equals(call.name)) release = true;
                if (call.owner.endsWith("/VirtualTemplateMatcher") && "findExactMatch".equals(call.name)) matcher = true;
            }
            assertTrue(debit && verify);
            for (Object entry : node.methods) {
                MethodNode method = (MethodNode) entry;
                if (!"rollbackCommittedWithdrawal".equals(method.name)) continue;
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (instruction instanceof MethodInsnNode) {
                        MethodInsnNode call = (MethodInsnNode) instruction;
                        if (call.owner.endsWith("/VirtualEmcDebit$Result")
                            && "rollbackCommittedIfUnchanged".equals(call.name)) {
                            compensationMethod = true;
                        }
                    }
                }
            }
            assertTrue("failed post-debit verification must route through guarded compensation",
                compensationRoute);
            assertTrue("compensation must use the result's one-shot same-source rollback",
                compensationMethod);
            assertTrue(acquire && release);
            assertTrue(matcher);
        }
    }
}
