package com.kiosq.order.service;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A counter that goes up whenever an order is created or changes state. The release scheduler reads it to know
 * whether anything new could be due, so it does not have to query the database (and wake a scale-to-zero database)
 * every five minutes when nothing has happened.
 *
 * <p>The count goes up only after the transaction commits, so a reader that sees the new count can also read the
 * new row. A rolled-back change never moves the counter. Memory only: a restart starts again from zero, and the
 * scheduler always runs a full pass at startup.
 */
@Component
public class OrderActivity {

    private final AtomicLong version = new AtomicLong();

    public long version() {
        return version.get();
    }

    /** Call when an order is created or changes state. */
    public void changed() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    version.incrementAndGet();
                }
            });
        } else {
            version.incrementAndGet();
        }
    }
}
