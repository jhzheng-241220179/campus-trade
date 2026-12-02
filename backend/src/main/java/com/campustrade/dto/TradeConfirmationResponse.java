package com.campustrade.dto;

import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import java.time.LocalDateTime;

public record TradeConfirmationResponse(

        Long tradeId,

        Long productId,

        TradeStatus status,

        LocalDateTime sellerConfirmedAt,

        LocalDateTime buyerConfirmedAt,

        LocalDateTime completedAt,

        LocalDateTime fulfillmentDeadline,

        LocalDateTime serverTime

) {

    public static TradeConfirmationResponse from(
            Trade trade,
            LocalDateTime serverTime
    ) {

        return new TradeConfirmationResponse(
                trade.getId(),
                trade.getProductId(),
                trade.getStatus(),
                trade.getSellerConfirmedAt(),
                trade.getBuyerConfirmedAt(),
                trade.getCompletedAt(),
                trade.getFulfillmentDeadline(),
                serverTime
        );
    }
}