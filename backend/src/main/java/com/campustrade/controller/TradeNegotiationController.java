package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.TradeNegotiationResponse;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeNegotiationService;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/trades")
public class TradeNegotiationController {

    private final TradeNegotiationService negotiationService;

    private final CurrentUserIdResolver currentUserIdResolver;

    public TradeNegotiationController(
            TradeNegotiationService negotiationService,
            CurrentUserIdResolver currentUserIdResolver
    ) {
        this.negotiationService = negotiationService;
        this.currentUserIdResolver = currentUserIdResolver;
    }

    @PostMapping("/{tradeId}/extension/request")
    public ApiResponse<TradeNegotiationResponse> requestExtension(
            @PathVariable Long tradeId,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.requestExtension(
                        tradeId,
                        userId
                )
        );
    }

    @PostMapping("/{tradeId}/extension/accept")
    public ApiResponse<TradeNegotiationResponse> acceptExtension(
            @PathVariable Long tradeId,
            @RequestParam Integer requestVersion,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.acceptExtension(
                        tradeId,
                        userId,
                        requestVersion
                )
        );
    }

    @PostMapping("/{tradeId}/extension/reject")
    public ApiResponse<TradeNegotiationResponse> rejectExtension(
            @PathVariable Long tradeId,
            @RequestParam Integer requestVersion,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.rejectExtension(
                        tradeId,
                        userId,
                        requestVersion
                )
        );
    }

    @PostMapping("/{tradeId}/extension/withdraw")
    public ApiResponse<TradeNegotiationResponse> withdrawExtension(
            @PathVariable Long tradeId,
            @RequestParam Integer requestVersion,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.withdrawExtension(
                        tradeId,
                        userId,
                        requestVersion
                )
        );
    }
        @PostMapping("/{tradeId}/cancellation/request")
    public ApiResponse<TradeNegotiationResponse> requestCancellation(
            @PathVariable Long tradeId,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.requestCancellation(
                        tradeId,
                        userId
                )
        );
    }

    @PostMapping("/{tradeId}/cancellation/accept")
    public ApiResponse<TradeNegotiationResponse> acceptCancellation(
            @PathVariable Long tradeId,
            @RequestParam Integer requestVersion,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.acceptCancellation(
                        tradeId,
                        userId,
                        requestVersion
                )
        );
    }

    @PostMapping("/{tradeId}/cancellation/reject")
    public ApiResponse<TradeNegotiationResponse> rejectCancellation(
            @PathVariable Long tradeId,
            @RequestParam Integer requestVersion,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.rejectCancellation(
                        tradeId,
                        userId,
                        requestVersion
                )
        );
    }

    @PostMapping("/{tradeId}/cancellation/withdraw")
    public ApiResponse<TradeNegotiationResponse> withdrawCancellation(
            @PathVariable Long tradeId,
            @RequestParam Integer requestVersion,
            Authentication authentication
    ) {

        Long userId =
                currentUserIdResolver.requireCurrentUserId(
                        authentication
                );

        return ApiResponse.success(
                negotiationService.withdrawCancellation(
                        tradeId,
                        userId,
                        requestVersion
                )
        );
    }
}