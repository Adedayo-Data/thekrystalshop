package com.kiosq.admin.dto;

/**
 * Sellers grouped by the ?ref= tag they signed up with. "(none)" means no tag. Each count is a number of sellers:
 * how many added a product, got a visitor on a product link, had a paid order, and completed a deal.
 */
public record SourceRow(String source, long signups, long withProduct, long withVisits,
                        long withPaidOrder, long withCompletedDeal) {
}
