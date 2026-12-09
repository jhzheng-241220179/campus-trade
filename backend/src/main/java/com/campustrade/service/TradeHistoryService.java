package com.campustrade.service;

import com.campustrade.dto.ContactResponse;
import com.campustrade.dto.MyTradeDetailResponse;
import com.campustrade.dto.TradeDetailResponse;
import com.campustrade.dto.TradeListItemResponse;
import com.campustrade.dto.TradePageResponse;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeHistoryMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class TradeHistoryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final TradeHistoryMapper historyMapper;

    private final TradeMapper tradeMapper;

    private final ProductMapper productMapper;

    private final Clock clock;

    public TradeHistoryService(
            TradeHistoryMapper historyMapper,
            TradeMapper tradeMapper,
            ProductMapper productMapper,
            Clock clock
    ) {
        this.historyMapper = historyMapper;
        this.tradeMapper = tradeMapper;
        this.productMapper = productMapper;
        this.clock = clock;
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public TradePageResponse getMyTrades(
            Long userId,
            TradeStatus status,
            int page,
            int size
    ) {

        requireUserId(userId);

        long offset = calculateOffset(page, size);

        long total = historyMapper.countMyTrades(
                userId,
                status
        );

        List<TradeListItemResponse> items =
                offset >= total
                        ? List.of()
                        : historyMapper.findMyTrades(
                                userId,
                                status,
                                size,
                                offset
                        );

        return new TradePageResponse(
                items,
                total,
                page,
                size
        );
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public MyTradeDetailResponse getMyTrade(
            Long tradeId,
            Long userId
    ) {

        requireUserId(userId);

        if (tradeId == null || tradeId <= 0) {

            throw new IllegalArgumentException(
                    "交易ID必须大于0"
            );
        }

        Trade trade = tradeMapper.findById(tradeId);

        if (trade == null) {
            throw tradeNotFound();
        }

        boolean seller =
                userId.equals(trade.getSellerId());

        boolean buyer =
                userId.equals(trade.getBuyerId());

        if (!seller && !buyer) {
            throw tradeNotFound();
        }

        Product product =
                productMapper.findById(
                        trade.getProductId()
                );

        if (product == null
                || !trade.getProductId().equals(
                        product.getId()
                )
                || !trade.getSellerId().equals(
                        product.getSellerId()
                )) {

            throw new IllegalStateException(
                    "正式交易关联商品异常"
            );
        }

        ContactResponse contact = null;

        if (trade.getStatus()
                == TradeStatus.IN_PROGRESS) {

            if (!"TRADING".equals(
                    product.getStatus()
            )) {

                throw new IllegalStateException(
                        "正式交易与商品状态不一致"
                );
            }

            Long counterpartyId =
                    seller
                            ? trade.getBuyerId()
                            : trade.getSellerId();

            contact = tradeMapper.findContactByUserId(
                    counterpartyId
            );
        }

        LocalDateTime now =
                LocalDateTime.now(clock)
                        .truncatedTo(ChronoUnit.MILLIS);

        TradeDetailResponse detail =
                TradeDetailResponse.from(
                        trade,
                        now,
                        contact
                );

        return new MyTradeDetailResponse(
                product.getTitle(),
                detail
        );
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public TradePageResponse getAdminTrades(
            TradeStatus status,
            int page,
            int size
    ) {

        long offset = calculateOffset(page, size);

        long total = historyMapper.countAllTrades(
                status
        );

        List<TradeListItemResponse> items =
                offset >= total
                        ? List.of()
                        : historyMapper.findAllTrades(
                                status,
                                size,
                                offset
                        );

        return new TradePageResponse(
                items,
                total,
                page,
                size
        );
    }

    private long calculateOffset(
            int page,
            int size
    ) {

        if (page < 1) {

            throw new IllegalArgumentException(
                    "页码必须大于等于1"
            );
        }

        if (size < 1 || size > MAX_PAGE_SIZE) {

            throw new IllegalArgumentException(
                    "每页记录数必须在1到100之间"
            );
        }

        return ((long) page - 1) * size;
    }

    private void requireUserId(Long userId) {

        if (userId == null || userId <= 0) {

            throw new AccessDeniedException(
                    "请先登录"
            );
        }
    }

    private ResponseStatusException tradeNotFound() {

        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "正式交易不存在"
        );
    }
}