package com.campustrade.dto;

import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import java.time.LocalDateTime;

public record TradeNegotiationResponse(

        Long tradeId,

        Long productId,

        TradeStatus status,

        LocalDateTime fulfillmentDeadline,

        LocalDateTime extendedAt,

        String pendingRequestType,

        Long pendingRequestBy,

        LocalDateTime pendingRequestedAt,

        Integer pendingRequestVersion,

        LocalDateTime cancelledAt,

        String cancellationReason,

        String cancellationDetail,

        LocalDateTime serverTime

) {

    public static TradeNegotiationResponse from(
            Trade trade,
            LocalDateTime serverTime
    ) {

        return new TradeNegotiationResponse(
                trade.getId(),
                trade.getProductId(),
                trade.getStatus(),
                trade.getFulfillmentDeadline(),
                trade.getExtendedAt(),
                trade.getPendingRequestType(),
                trade.getPendingRequestBy(),
                trade.getPendingRequestedAt(),
                trade.getPendingRequestVersion(),
                trade.getCancelledAt(),
                trade.getCancellationReason(),
                trade.getCancellationDetail(),
                serverTime
        );
    }
}