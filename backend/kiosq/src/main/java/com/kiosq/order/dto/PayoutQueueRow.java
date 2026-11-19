package com.kiosq.order.dto;

import com.kiosq.order.entity.Order;
import com.kiosq.seller.entity.Seller;

/** A RELEASABLE order with the seller whose bank details it is paid to. Internal to admin code. */
public record PayoutQueueRow(Order order, Seller seller) {
}
