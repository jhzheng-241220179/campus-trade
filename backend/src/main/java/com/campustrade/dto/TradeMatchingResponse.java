package com.campustrade.dto;

import com.campustrade.model.ReservationRoundStatus;
import com.campustrade.model.ReservationStatus;

import java.time.LocalDateTime;

public record TradeMatchingResponse(

        Long productId,

        Long roundId,

        ReservationRoundStatus roundStatus,

        Long reservationId,

        Long buyerId,

        ReservationStatus reservationStatus,

        Integer queuePosition,

        LocalDateTime frozenAt,

        LocalDateTime sellerRespondedAt,

        LocalDateTime matchingDeadline,

        LocalDateTime invitedAt,

        LocalDateTime invitationDeadline,

        LocalDateTime serverTime

) {
}