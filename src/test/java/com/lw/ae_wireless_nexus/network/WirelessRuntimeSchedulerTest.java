package com.lw.ae_wireless_nexus.network;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WirelessRuntimeSchedulerTest {
    @Test
    void retriesOnlyTheNetworkWhoseEndpointIsDue() {
        WirelessRuntimeScheduler scheduler = new WirelessRuntimeScheduler();
        UUID firstNetwork = UUID.randomUUID();
        UUID secondNetwork = UUID.randomUUID();
        Object firstEndpoint = new Object();
        Object secondEndpoint = new Object();
        Object firstNode = new Object();
        Object secondNode = new Object();

        scheduler.failed("first", firstEndpoint, firstNode, firstNetwork);
        scheduler.failed("second", secondEndpoint, secondNode, secondNetwork);
        assertTrue(scheduler.getDueNetworks().isEmpty());

        for (int i = 0; i < 19; i++) scheduler.advanceTick();
        assertTrue(scheduler.getDueNetworks().isEmpty());
        scheduler.advanceTick();

        Set<UUID> due = scheduler.getDueNetworks();
        assertEquals(2, due.size());
        assertTrue(due.contains(firstNetwork));
        assertTrue(due.contains(secondNetwork));
    }

    @Test
    void repeatedFailureUsesBoundedExponentialBackoff() {
        WirelessRuntimeScheduler scheduler = new WirelessRuntimeScheduler();
        UUID network = UUID.randomUUID();
        Object endpoint = new Object();
        Object node = new Object();

        scheduler.failed("endpoint", endpoint, node, network);
        assertFalse(scheduler.canAttempt("endpoint", endpoint, node));
        advance(scheduler, 20);
        assertTrue(scheduler.canAttempt("endpoint", endpoint, node));
        scheduler.failed("endpoint", endpoint, node, network);
        advance(scheduler, 39);
        assertFalse(scheduler.canAttempt("endpoint", endpoint, node));
        scheduler.advanceTick();
        assertTrue(scheduler.canAttempt("endpoint", endpoint, node));

        scheduler.failed("endpoint", endpoint, node, network);
        for (int i = 0; i < 10; i++) {
            advance(scheduler, 200);
            assertTrue(scheduler.canAttempt("endpoint", endpoint, node));
            scheduler.failed("endpoint", endpoint, node, network);
        }
        advance(scheduler, 199);
        assertFalse(scheduler.canAttempt("endpoint", endpoint, node));
        scheduler.advanceTick();
        assertTrue(scheduler.canAttempt("endpoint", endpoint, node));
    }

    @Test
    void blockedControllerConflictDoesNotRetryUntilItsNetworkIsWoken() {
        WirelessRuntimeScheduler scheduler = new WirelessRuntimeScheduler();
        UUID network = UUID.randomUUID();
        Object endpoint = new Object();
        Object node = new Object();

        scheduler.block("endpoint", endpoint, node, network);
        advance(scheduler, 1000);
        assertFalse(scheduler.canAttempt("endpoint", endpoint, node));
        assertTrue(scheduler.getDueNetworks().isEmpty());

        scheduler.wakeNetwork(network);
        assertTrue(scheduler.canAttempt("endpoint", endpoint, node));
        assertTrue(scheduler.getDueNetworks().isEmpty());
    }

    @Test
    void replacingEndpointOrTargetNodeAllowsImmediateRetry() {
        WirelessRuntimeScheduler scheduler = new WirelessRuntimeScheduler();
        UUID network = UUID.randomUUID();
        Object endpoint = new Object();
        Object node = new Object();
        scheduler.failed("endpoint", endpoint, node, network);

        assertTrue(scheduler.canAttempt("endpoint", new Object(), node));
        assertTrue(scheduler.canAttempt("endpoint", endpoint, new Object()));
        scheduler.forget("endpoint");
        assertTrue(scheduler.canAttempt("endpoint", endpoint, node));
    }

    @Test
    void clearDropsAllRuntimeRetries() {
        WirelessRuntimeScheduler scheduler = new WirelessRuntimeScheduler();
        UUID network = UUID.randomUUID();
        Object endpoint = new Object();
        Object node = new Object();
        scheduler.failed("endpoint", endpoint, node, network);
        scheduler.clear();

        assertTrue(scheduler.canAttempt("endpoint", endpoint, node));
        assertTrue(scheduler.getDueNetworks().isEmpty());
    }

    private static void advance(WirelessRuntimeScheduler scheduler, int ticks) {
        for (int i = 0; i < ticks; i++) scheduler.advanceTick();
    }
}
