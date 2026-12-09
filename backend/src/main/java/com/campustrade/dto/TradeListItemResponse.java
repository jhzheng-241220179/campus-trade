package com.campustrade.dto;

import com.campustrade.model.TradeStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TradeListItemResponse(

        Long tradeId,

        Long productId,

        String productTitle,

        Long sellerId,

        Long buyerId,

        BigDecimal price,

        TradeStatus status,

        LocalDateTime createdAt,

        LocalDateTime fulfillmentDeadline,

        LocalDateTime sellerConfirmedAt,

        LocalDateTime buyerConfirmedAt,

        LocalDateTime completedAt,

        LocalDateTime cancelledAt,

        String cancellationReason

) {
}