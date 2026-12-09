package com.ticketflow.paymentservice.provider;

public record PaymentResult(boolean success, String failureReason) {
    public static PaymentResult ok() { return new PaymentResult(true, null); }
    public static PaymentResult failed(String reason) { return new PaymentResult(false, reason); }
}
