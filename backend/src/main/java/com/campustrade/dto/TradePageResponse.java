package com.campustrade.dto;

import java.util.List;

public record TradePageResponse(

        List<TradeListItemResponse> items,

        long total,

        int page,

        int size

) {
}