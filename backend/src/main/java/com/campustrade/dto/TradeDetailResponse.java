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

        LocalDateTime serverTime,

        String counterpartyContactType,

        String counterpartyContactValue,

        LocalDateTime sellerConfirmedAt,

        LocalDateTime buyerConfirmedAt,

        LocalDateTime completedAt

) {

    public static TradeDetailResponse from(
            Trade trade,
            LocalDateTime serverTime,
            ContactResponse counterpartyContact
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
                serverTime,

                counterpartyContact == null
                        ? null
                        : counterpartyContact.contactType(),

                counterpartyContact == null
                        ? null
                        : counterpartyContact.contactValue(),

                trade.getSellerConfirmedAt(),
                trade.getBuyerConfirmedAt(),
                trade.getCompletedAt()
        );
    }
}