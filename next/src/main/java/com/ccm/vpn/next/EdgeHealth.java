package com.ccm.vpn.next;

import java.net.InetAddress;

final class EdgeHealth {
    private InetAddress preferred;
    private long generation;

    final class Dial {
        final InetAddress[] addresses;
        private final long startedGeneration;

        private Dial(InetAddress[] addresses) {
            this.addresses = addresses;
            startedGeneration = generation;
        }

        void connected(InetAddress winner, boolean firstFailed) {
            synchronized (EdgeHealth.this) {
                // A late result must not undo a newer failover, even after A -> B -> A.
                if (generation != startedGeneration || winner.equals(preferred)) return;
                if (addresses[0].equals(preferred) && !firstFailed) return;
                preferred = winner;
                generation++;
            }
        }
    }

    synchronized Dial plan(InetAddress[] resolved) {
        InetAddress[] addresses = resolved.clone();
        if (preferred != null) {
            for (int i = 0; i < addresses.length; i++) {
                if (!addresses[i].equals(preferred)) continue;
                InetAddress first = addresses[i];
                System.arraycopy(addresses, 0, addresses, 1, i);
                addresses[0] = first;
                break;
            }
        }
        return new Dial(addresses);
    }
}
