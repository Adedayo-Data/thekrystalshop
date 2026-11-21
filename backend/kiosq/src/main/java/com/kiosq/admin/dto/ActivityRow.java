package com.kiosq.admin.dto;

import java.util.UUID;

/**
 * Link activity for one product. Visitors and buy taps are distinct anonymous visitors in the window. Orders
 * counts cover all time: created is every order, paid is every order that reached payment.
 */
public record ActivityRow(UUID productId, String productName, UUID sellerId, String storeName,
                          long visitors24h, long visitors7d, long visitorsAll,
                          long buyTaps24h, long buyTaps7d, long buyTapsAll,
                          long ordersCreated, long ordersPaid) {
}
