package com.campustrade.service;

import com.campustrade.dto.ContactResponse;
import com.campustrade.dto.MyTradeDetailResponse;
import com.campustrade.dto.TradeListItemResponse;
import com.campustrade.dto.TradePageResponse;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeHistoryMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeHistoryServiceTest {

    private static final Long TRADE_ID = 100L;

    private static final Long PRODUCT_ID = 200L;

    private static final Long SELLER_ID = 2L;

    private static final Long BUYER_ID = 5L;

    private static final Long OUTSIDER_ID = 9L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 9, 20, 0);

    private TradeHistoryMapper historyMapper;

    private TradeMapper tradeMapper;

    private ProductMapper productMapper;

    private TradeHistoryService service;

    private Trade trade;

    private Product product;

    @BeforeEach
    void setUp() {

        historyMapper = mock(TradeHistoryMapper.class);
        tradeMapper = mock(TradeMapper.class);
        productMapper = mock(ProductMapper.class);

        Clock clock = Clock.fixed(
                Instant.parse("2026-12-09T12:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        service = new TradeHistoryService(
                historyMapper,
                tradeMapper,
                productMapper,
                clock
        );

        trade = new Trade();

        trade.setId(TRADE_ID);
        trade.setProductId(PRODUCT_ID);
        trade.setRoundId(300L);
        trade.setSellerId(SELLER_ID);
        trade.setBuyerId(BUYER_ID);
        trade.setPrice(new BigDecimal("99.00"));
        trade.setStatus(TradeStatus.IN_PROGRESS);
        trade.setCreatedAt(NOW.minusHours(12));
        trade.setFulfillmentDeadline(NOW.plusHours(60));

        product = new Product();

        product.setId(PRODUCT_ID);
        product.setSellerId(SELLER_ID);
        product.setTitle("测试商品");
        product.setStatus("TRADING");
        product.setPrice(new BigDecimal("120.00"));
    }

    private void givenTrade() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(trade);

        when(productMapper.findById(PRODUCT_ID))
                .thenReturn(product);
    }

    private TradeListItemResponse listItem() {

        return new TradeListItemResponse(
                TRADE_ID,
                PRODUCT_ID,
                "测试商品",
                SELLER_ID,
                BUYER_ID,
                new BigDecimal("99.00"),
                TradeStatus.IN_PROGRESS,
                NOW.minusHours(12),
                NOW.plusHours(60),
                null,
                null,
                null,
                null,
                null
        );
    }

    @Test
    void myTradeListSupportsAllStatuses() {

        when(historyMapper.countMyTrades(
                SELLER_ID,
                null
        )).thenReturn(1L);

        when(historyMapper.findMyTrades(
                SELLER_ID,
                null,
                20,
                0L
        )).thenReturn(List.of(listItem()));

        TradePageResponse result =
                service.getMyTrades(
                        SELLER_ID,
                        null,
                        1,
                        20
                );

        assertEquals(1L, result.total());
        assertEquals(1, result.page());
        assertEquals(20, result.size());
        assertEquals(1, result.items().size());

        assertEquals(
                TRADE_ID,
                result.items().get(0).tradeId()
        );

        verifyNoInteractions(
                tradeMapper,
                productMapper
        );
    }

    @Test
    void myTradeListSupportsStatusFilter() {

        when(historyMapper.countMyTrades(
                BUYER_ID,
                TradeStatus.IN_PROGRESS
        )).thenReturn(1L);

        when(historyMapper.findMyTrades(
                BUYER_ID,
                TradeStatus.IN_PROGRESS,
                20,
                0L
        )).thenReturn(List.of(listItem()));

        TradePageResponse result =
                service.getMyTrades(
                        BUYER_ID,
                        TradeStatus.IN_PROGRESS,
                        1,
                        20
                );

        assertEquals(1L, result.total());

        verify(historyMapper).findMyTrades(
                BUYER_ID,
                TradeStatus.IN_PROGRESS,
                20,
                0L
        );
    }

    @Test
    void paginationCalculatesCorrectOffset() {

        when(historyMapper.countMyTrades(
                BUYER_ID,
                null
        )).thenReturn(100L);

        when(historyMapper.findMyTrades(
                BUYER_ID,
                null,
                20,
                40L
        )).thenReturn(List.of(listItem()));

        TradePageResponse result =
                service.getMyTrades(
                        BUYER_ID,
                        null,
                        3,
                        20
                );

        assertEquals(3, result.page());
        assertEquals(100L, result.total());

        verify(historyMapper).findMyTrades(
                BUYER_ID,
                null,
                20,
                40L
        );
    }

    @Test
    void emptyListDoesNotRunUnnecessaryPageQuery() {

        when(historyMapper.countMyTrades(
                BUYER_ID,
                null
        )).thenReturn(0L);

        TradePageResponse result =
                service.getMyTrades(
                        BUYER_ID,
                        null,
                        1,
                        20
                );

        assertEquals(0L, result.total());
        assertTrue(result.items().isEmpty());

        verify(historyMapper, never())
                .findMyTrades(
                        anyLong(),
                        any(),
                        anyInt(),
                        anyLong()
                );
    }

    @Test
    void pageBeyondTotalReturnsEmptyItems() {

        when(historyMapper.countMyTrades(
                BUYER_ID,
                null
        )).thenReturn(10L);

        TradePageResponse result =
                service.getMyTrades(
                        BUYER_ID,
                        null,
                        2,
                        20
                );

        assertEquals(10L, result.total());
        assertTrue(result.items().isEmpty());

        verify(historyMapper, never())
                .findMyTrades(
                        anyLong(),
                        any(),
                        anyInt(),
                        anyLong()
                );
    }

    @Test
    void invalidPageIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getMyTrades(
                        BUYER_ID,
                        null,
                        0,
                        20
                )
        );

        verifyNoInteractions(historyMapper);
    }

    @Test
    void oversizedPageIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getMyTrades(
                        BUYER_ID,
                        null,
                        1,
                        101
                )
        );

        verifyNoInteractions(historyMapper);
    }

    @Test
    void zeroPageSizeIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getMyTrades(
                        BUYER_ID,
                        null,
                        1,
                        0
                )
        );

        verifyNoInteractions(historyMapper);
    }

    @Test
    void anonymousIdentityCannotQueryList() {

        assertThrows(
                AccessDeniedException.class,
                () -> service.getMyTrades(
                        null,
                        null,
                        1,
                        20
                )
        );

        verifyNoInteractions(historyMapper);
    }

    @Test
    void sellerCanQueryActiveTradeWithBuyerContact() {

        givenTrade();

        when(tradeMapper.findContactByUserId(
                BUYER_ID
        )).thenReturn(
                new ContactResponse(
                        "QQ",
                        "123456789"
                )
        );

        MyTradeDetailResponse result =
                service.getMyTrade(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                "测试商品",
                result.productTitle()
        );

        assertEquals(
                TRADE_ID,
                result.trade().tradeId()
        );

        assertEquals(
                "123456789",
                result.trade().counterpartyContactValue()
        );

        assertEquals(
                new BigDecimal("99.00"),
                result.trade().price()
        );

        verify(tradeMapper)
                .findContactByUserId(BUYER_ID);
    }

    @Test
    void buyerCanQueryActiveTradeWithSellerContact() {

        givenTrade();

        when(tradeMapper.findContactByUserId(
                SELLER_ID
        )).thenReturn(
                new ContactResponse(
                        "WECHAT",
                        "campus_seller"
                )
        );

        MyTradeDetailResponse result =
                service.getMyTrade(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                "WECHAT",
                result.trade().counterpartyContactType()
        );

        assertEquals(
                "campus_seller",
                result.trade().counterpartyContactValue()
        );

        verify(tradeMapper)
                .findContactByUserId(SELLER_ID);
    }

    @Test
    void outsiderCannotReadTradeDetail() {

        givenTrade();

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.getMyTrade(
                                TRADE_ID,
                                OUTSIDER_ID
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verifyNoInteractions(productMapper);

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void missingTradeReturnsNotFound() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.getMyTrade(
                                TRADE_ID,
                                BUYER_ID
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verifyNoInteractions(productMapper);
    }

    @Test
    void completedTradeRemainsReadableWithoutContact() {

        givenTrade();

        trade.setStatus(TradeStatus.COMPLETED);
        trade.setSellerConfirmedAt(NOW.minusMinutes(5));
        trade.setBuyerConfirmedAt(NOW);
        trade.setCompletedAt(NOW);

        product.setStatus("SOLD");

        MyTradeDetailResponse result =
                service.getMyTrade(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                TradeStatus.COMPLETED,
                result.trade().status()
        );

        assertEquals(
                NOW,
                result.trade().completedAt()
        );

        assertNull(
                result.trade().counterpartyContactType()
        );

        assertNull(
                result.trade().counterpartyContactValue()
        );

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void cancelledTradeRemainsReadableAfterRepublish() {

        givenTrade();

        trade.setStatus(TradeStatus.CANCELLED);
        trade.setCancelledAt(NOW);
        trade.setCancellationReason("MUTUAL_AGREEMENT");

        product.setStatus("PUBLISHED");

        MyTradeDetailResponse result =
                service.getMyTrade(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                TradeStatus.CANCELLED,
                result.trade().status()
        );

        assertEquals(
                "MUTUAL_AGREEMENT",
                result.trade().cancellationReason()
        );

        assertNull(
                result.trade().counterpartyContactValue()
        );

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void oldTradeDoesNotExposeContactDuringNewTrade() {

        givenTrade();

        trade.setStatus(TradeStatus.CANCELLED);
        trade.setCancelledAt(NOW.minusHours(1));

        trade.setCancellationReason(
                "MUTUAL_AGREEMENT"
        );

        product.setStatus("TRADING");

        MyTradeDetailResponse result =
                service.getMyTrade(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                TradeStatus.CANCELLED,
                result.trade().status()
        );

        assertNull(
                result.trade().counterpartyContactValue()
        );

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());

        verify(tradeMapper, never())
                .findActiveByProductId(anyLong());
    }

    @Test
    void inconsistentActiveProductIsRejected() {

        givenTrade();

        product.setStatus("PUBLISHED");

        assertThrows(
                IllegalStateException.class,
                () -> service.getMyTrade(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void mismatchedProductOwnerIsRejected() {

        givenTrade();

        product.setSellerId(999L);

        assertThrows(
                IllegalStateException.class,
                () -> service.getMyTrade(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void invalidTradeIdIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getMyTrade(
                        0L,
                        BUYER_ID
                )
        );

        verifyNoInteractions(
                tradeMapper,
                productMapper
        );
    }

    @Test
    void adminCanQueryAllTradeSummaries() {

        when(historyMapper.countAllTrades(null))
                .thenReturn(1L);

        when(historyMapper.findAllTrades(
                null,
                20,
                0L
        )).thenReturn(List.of(listItem()));

        TradePageResponse result =
                service.getAdminTrades(
                        null,
                        1,
                        20
                );

        assertEquals(1L, result.total());

        assertEquals(
                TRADE_ID,
                result.items().get(0).tradeId()
        );

        verifyNoInteractions(
                tradeMapper,
                productMapper
        );
    }

    @Test
    void adminListSupportsStatusFilterAndPagination() {

        when(historyMapper.countAllTrades(
                TradeStatus.IN_PROGRESS
        )).thenReturn(60L);

        when(historyMapper.findAllTrades(
                TradeStatus.IN_PROGRESS,
                20,
                20L
        )).thenReturn(List.of(listItem()));

        TradePageResponse result =
                service.getAdminTrades(
                        TradeStatus.IN_PROGRESS,
                        2,
                        20
                );

        assertEquals(60L, result.total());
        assertEquals(2, result.page());

        verify(historyMapper).findAllTrades(
                TradeStatus.IN_PROGRESS,
                20,
                20L
        );
    }

    @Test
    void adminListRejectsInvalidPagination() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getAdminTrades(
                        null,
                        0,
                        20
                )
        );

        verifyNoInteractions(historyMapper);
    }
}