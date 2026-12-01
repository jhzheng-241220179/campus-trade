package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.TradeDecisionResponse;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeResponseService;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/products/{productId}/matching")
public class TradeResponseController {

    private final TradeResponseService tradeResponseService;

    private final CurrentUserIdResolver currentUserIdResolver;

    public TradeResponseController(
            TradeResponseService tradeResponseService,
            CurrentUserIdResolver currentUserIdResolver
    ) {
        this.tradeResponseService = tradeResponseService;
        this.currentUserIdResolver = currentUserIdResolver;
    }

    @PostMapping("/accept")
    public ApiResponse<TradeDecisionResponse> acceptInvitation(
            @PathVariable Long productId,
            @RequestParam("roundId") Long roundId,
            @RequestParam("reservationId") Long reservationId,
            Authentication authentication
    ) {
        validateIds(productId, roundId, reservationId);

        Long buyerId = currentUserIdResolver
                .requireCurrentUserId(authentication);

        return ApiResponse.success(
                tradeResponseService.acceptInvitation(
                        productId,
                        roundId,
                        reservationId,
                        buyerId
                )
        );
    }

    @PostMapping("/decline")
    public ApiResponse<TradeDecisionResponse> declineInvitation(
            @PathVariable Long productId,
            @RequestParam("roundId") Long roundId,
            @RequestParam("reservationId") Long reservationId,
            Authentication authentication
    ) {
        validateIds(productId, roundId, reservationId);

        Long buyerId = currentUserIdResolver
                .requireCurrentUserId(authentication);

        return ApiResponse.success(
                tradeResponseService.declineInvitation(
                        productId,
                        roundId,
                        reservationId,
                        buyerId
                )
        );
    }

    private void validateIds(
            Long productId,
            Long roundId,
            Long reservationId
    ) {
        if (productId <= 0) {
            throw new IllegalArgumentException(
                    "商品ID必须大于0"
            );
        }

        if (roundId <= 0) {
            throw new IllegalArgumentException(
                    "预约轮次ID必须大于0"
            );
        }

        if (reservationId <= 0) {
            throw new IllegalArgumentException(
                    "预约记录ID必须大于0"
            );
        }
    }
}