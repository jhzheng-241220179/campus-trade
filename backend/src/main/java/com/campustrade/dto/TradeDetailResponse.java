package com.campustrade.dto;

import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TradeDetailResponse(

        Long tradeId,

        Long productId,

        Long roundId,

        Long sellerId,

        Long buyerId,

        BigDecimal price,

        TradeStatus status,

        LocalDateTime fulfillmentDeadline,

        LocalDateTime createdAt,

        LocalDateTime serverTime

) {

    public static TradeDetailResponse from(
            Trade trade,
            LocalDateTime serverTime
    ) {
        return new TradeDetailResponse(
                trade.getId(),
                trade.getProductId(),
                trade.getRoundId(),
                trade.getSellerId(),
                trade.getBuyerId(),
                trade.getPrice(),
                trade.getStatus(),
                trade.getFulfillmentDeadline(),
                trade.getCreatedAt(),
                serverTime
        );
    }
}