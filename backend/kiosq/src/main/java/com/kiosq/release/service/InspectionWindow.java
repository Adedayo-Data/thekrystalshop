package com.kiosq.release.service;

import java.time.Instant;

/**
 * The inspection window is open while {@code !now.isAfter(deadline)}. The release job acts only when
 * {@code deadline < now}, so an order is never both reportable and releasable at the same instant.
 */
public final class InspectionWindow {

    private InspectionWindow() {
    }

    public static boolean isOpen(Instant now, Instant deadline) {
        return !now.isAfter(deadline);
    }

    public static boolean isClosed(Instant now, Instant deadline) {
        return deadline.isBefore(now);
    }
}
