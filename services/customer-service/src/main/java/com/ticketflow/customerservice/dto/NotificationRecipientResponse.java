package com.ticketflow.customerservice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record NotificationRecipientResponse(String email, String telegramRecipient, Long customerId) {}
