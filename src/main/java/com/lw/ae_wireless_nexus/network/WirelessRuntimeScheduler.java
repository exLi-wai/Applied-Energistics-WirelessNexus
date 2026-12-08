package com.lw.ae_wireless_nexus.network;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Tracks retries only for endpoints that are waiting for an AE connection. */
final class WirelessRuntimeScheduler {
    private static final int INITIAL_RETRY_DELAY = 20;
    private static final int MAX_RETRY_DELAY = 200;
    private final Map<String, Retry> retries = new HashMap<String, Retry>();
    private long tick;

    void advanceTick() {
        tick++;
    }

    boolean canAttempt(String key, Object endpoint, Object targetNode) {
        Retry retry = retries.get(key);
        return retry == null || !retry.matches(endpoint, targetNode) || tick >= retry.nextAttempt;
    }

    void failed(String key, Object endpoint, Object targetNode, UUID networkId) {
        Retry previous = retries.get(key);
        int delay = previous != null && previous.matches(endpoint, targetNode)
            ? Math.min(MAX_RETRY_DELAY, previous.delay * 2) : INITIAL_RETRY_DELAY;
        retries.put(key, new Retry(endpoint, targetNode, networkId, tick + delay, delay));
    }

    void block(String key, Object endpoint, Object targetNode, UUID networkId) {
        retries.put(key, new Retry(endpoint, targetNode, networkId, Long.MAX_VALUE, MAX_RETRY_DELAY, true));
    }

    Set<UUID> getDueNetworks() {
        Set<UUID> due = new HashSet<UUID>();
        for (Retry retry : retries.values()) {
            if (!retry.blocked && retry.networkId != null && tick >= retry.nextAttempt) due.add(retry.networkId);
        }
        return due;
    }

    void wakeNetwork(UUID networkId) {
        for (Iterator<Retry> iterator = retries.values().iterator(); iterator.hasNext();) {
            if (networkId.equals(iterator.next().networkId)) iterator.remove();
        }
    }

    void forget(String key) {
        retries.remove(key);
    }

    void clear() {
        retries.clear();
        tick = 0;
    }

    private static final class Retry {
        private final Object endpoint;
        private final Object targetNode;
        private final UUID networkId;
        private final long nextAttempt;
        private final int delay;
        private final boolean blocked;

        private Retry(Object endpoint, Object targetNode, UUID networkId, long nextAttempt, int delay) {
            this(endpoint, targetNode, networkId, nextAttempt, delay, false);
        }

        private Retry(Object endpoint, Object targetNode, UUID networkId, long nextAttempt, int delay,
            boolean blocked) {
            this.endpoint = endpoint;
            this.targetNode = targetNode;
            this.networkId = networkId;
            this.nextAttempt = nextAttempt;
            this.delay = delay;
            this.blocked = blocked;
        }

        private boolean matches(Object endpoint, Object targetNode) {
            return this.endpoint == endpoint && this.targetNode == targetNode;
        }
    }
}
