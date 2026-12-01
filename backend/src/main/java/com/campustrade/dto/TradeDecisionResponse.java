package com.campustrade.dto;

import com.campustrade.model.ReservationRoundStatus;
import com.campustrade.model.ReservationStatus;

import java.time.LocalDateTime;

public record TradeDecisionResponse(

        Long productId,

        Long roundId,

        Long reservationId,

        ReservationStatus reservationStatus,

        ReservationRoundStatus roundStatus,

        Long tradeId,

        Long nextInvitedReservationId,

        LocalDateTime nextInvitationDeadline,

        LocalDateTime matchingDeadline,

        LocalDateTime fulfillmentDeadline,

        LocalDateTime serverTime

) {
}