package com.kiosq.order.dto;

/** Body of the deliver call. Its string form is hidden so the PIN cannot reach a log by accident. */
public record DeliverRequest(String pin) {
    @Override
    public String toString() {
        return "DeliverRequest[pin=****]";
    }
}
