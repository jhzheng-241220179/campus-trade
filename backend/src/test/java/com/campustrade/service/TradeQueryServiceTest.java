package com.campustrade.service;

import com.campustrade.dto.PublicProductResponse;
import com.campustrade.dto.TradeDetailResponse;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class TradeQueryServiceTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long TRADE_ID = 300L;
    private static final Long ROUND_ID = 100L;

    private static final Long SELLER_ID = 2L;
    private static final Long BUYER_ID = 5L;
    private static final Long OTHER_USER_ID = 8L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 2, 16, 0);

    private TradeMapper tradeMapper;
    private ProductMapper productMapper;

    private TradeQueryService service;

    private Trade trade;
    private Product product;

    @BeforeEach
    void setUp() {

        tradeMapper = mock(TradeMapper.class);
        productMapper = mock(ProductMapper.class);

        Clock clock = Clock.fixed(
                Instant.parse(
                        "2026-12-02T08:00:00Z"
                ),
                ZoneId.of("Asia/Shanghai")
        );

        service = new TradeQueryService(
                tradeMapper,
                productMapper,
                clock
        );

        trade = new Trade();

        trade.setId(TRADE_ID);
        trade.setProductId(PRODUCT_ID);
        trade.setRoundId(ROUND_ID);
        trade.setSellerId(SELLER_ID);
        trade.setBuyerId(BUYER_ID);

        trade.setStatus(
                TradeStatus.IN_PROGRESS
        );

        trade.setPrice(
                new BigDecimal("99.00")
        );

        trade.setCreatedAt(NOW.minusHours(1));

        trade.setFulfillmentDeadline(
                NOW.plusHours(71)
        );

        product = new Product();

        product.setId(PRODUCT_ID);
        product.setSellerId(SELLER_ID);
        product.setTitle("测试商品");
        product.setStatus("TRADING");

        product.setPrice(
                new BigDecimal("99.00")
        );
    }

    private void givenActiveTrade() {

        when(tradeMapper.findActiveByProductId(
                PRODUCT_ID
        )).thenReturn(trade);

        when(productMapper.findById(
                PRODUCT_ID
        )).thenReturn(product);
    }

    // =================================================
    // 正式交易查询
    // =================================================

    @Test
    void buyerCanQueryOwnTrade() {

        givenActiveTrade();

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertNotNull(result);

        assertEquals(
                TRADE_ID,
                result.tradeId()
        );

        assertEquals(
                BUYER_ID,
                result.buyerId()
        );

        assertEquals(
                SELLER_ID,
                result.sellerId()
        );

        assertEquals(
                TradeStatus.IN_PROGRESS,
                result.status()
        );

        assertEquals(
                new BigDecimal("99.00"),
                result.price()
        );

        assertEquals(
                NOW.plusHours(71),
                result.fulfillmentDeadline()
        );

        assertEquals(
                NOW,
                result.serverTime()
        );
    }

    @Test
    void sellerCanQueryOwnTrade() {

        givenActiveTrade();

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        SELLER_ID
                );

        assertNotNull(result);

        assertEquals(
                TRADE_ID,
                result.tradeId()
        );

        assertEquals(
                ROUND_ID,
                result.roundId()
        );
    }

    @Test
    void unrelatedUserCannotQueryTrade() {

        givenActiveTrade();

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        OTHER_USER_ID
                );

        assertNull(result);

        verifyNoInteractions(productMapper);
    }

    @Test
    void missingActiveTradeReturnsNull() {

        when(tradeMapper.findActiveByProductId(
                PRODUCT_ID
        )).thenReturn(null);

        assertNull(
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );

        verifyNoInteractions(productMapper);
    }

    @Test
    void cancelledTradeIsNotReturned() {

        givenActiveTrade();

        trade.setStatus(
                TradeStatus.CANCELLED
        );

        assertNull(
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );

        verifyNoInteractions(productMapper);
    }

    @Test
    void inconsistentProductStateIsRejected() {

        givenActiveTrade();

        product.setStatus("PUBLISHED");

        assertThrows(
                IllegalStateException.class,
                () -> service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );
    }

    // =================================================
    // 交易商品详情访问权限
    // =================================================

    @Test
    void buyerCanViewTradingProduct() {

        givenActiveTrade();

        PublicProductResponse result =
                service.getTradingProduct(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertEquals(
                PRODUCT_ID,
                result.id()
        );

        assertEquals(
                "TRADING",
                result.status()
        );

        assertEquals(
                "测试商品",
                result.title()
        );
    }

    @Test
    void sellerCanViewTradingProduct() {

        givenActiveTrade();

        PublicProductResponse result =
                service.getTradingProduct(
                        PRODUCT_ID,
                        SELLER_ID
                );

        assertEquals(
                PRODUCT_ID,
                result.id()
        );

        assertEquals(
                SELLER_ID,
                result.sellerId()
        );
    }

    @Test
    void unrelatedUserCannotViewTradingProduct() {

        givenActiveTrade();

        assertThrows(
                ProductNotFoundException.class,
                () -> service.getTradingProduct(
                        PRODUCT_ID,
                        OTHER_USER_ID
                )
        );

        verifyNoInteractions(productMapper);
    }

    @Test
    void missingTradePreventsTradingProductAccess() {

        when(tradeMapper.findActiveByProductId(
                PRODUCT_ID
        )).thenReturn(null);

        assertThrows(
                ProductNotFoundException.class,
                () -> service.getTradingProduct(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );

        verifyNoInteractions(productMapper);
    }

    @Test
    void mismatchedSellerPreventsProductAccess() {

        givenActiveTrade();

        product.setSellerId(999L);

        assertThrows(
                ProductNotFoundException.class,
                () -> service.getTradingProduct(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );
    }

    @Test
    void nonTradingProductCannotUsePrivateEndpoint() {

        givenActiveTrade();

        product.setStatus("DRAFT");

        assertThrows(
                ProductNotFoundException.class,
                () -> service.getTradingProduct(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );
    }

    // =================================================
    // 非法参数与身份校验
    // =================================================

    @Test
    void missingUserIdentityIsRejected() {

        assertThrows(
                AccessDeniedException.class,
                () -> service.getMyActiveTrade(
                        PRODUCT_ID,
                        null
                )
        );

        verifyNoInteractions(
                tradeMapper,
                productMapper
        );
    }

    @Test
    void invalidProductIdIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getMyActiveTrade(
                        0L,
                        BUYER_ID
                )
        );

        verifyNoInteractions(
                tradeMapper,
                productMapper
        );
    }
        // =================================================
    // Day 30: 交易对方联系方式授权查询
    // =================================================

    @Test
    void sellerCanQueryBuyerContact() {

        givenActiveTrade();

        when(tradeMapper.findContactByUserId(
                BUYER_ID
        )).thenReturn(
                new com.campustrade.dto.ContactResponse(
                        "QQ",
                        "123456789"
                )
        );

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        SELLER_ID
                );

        assertNotNull(result);

        assertEquals(
                "QQ",
                result.counterpartyContactType()
        );

        assertEquals(
                "123456789",
                result.counterpartyContactValue()
        );

        verify(tradeMapper)
                .findContactByUserId(BUYER_ID);

        verify(tradeMapper, never())
                .findContactByUserId(SELLER_ID);
    }

    @Test
    void buyerCanQuerySellerContact() {

        givenActiveTrade();

        when(tradeMapper.findContactByUserId(
                SELLER_ID
        )).thenReturn(
                new com.campustrade.dto.ContactResponse(
                        "WECHAT",
                        "campus_seller"
                )
        );

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertNotNull(result);

        assertEquals(
                "WECHAT",
                result.counterpartyContactType()
        );

        assertEquals(
                "campus_seller",
                result.counterpartyContactValue()
        );

        verify(tradeMapper)
                .findContactByUserId(SELLER_ID);

        verify(tradeMapper, never())
                .findContactByUserId(BUYER_ID);
    }

    @Test
    void missingCounterpartyContactReturnsNullFields() {

        givenActiveTrade();

        when(tradeMapper.findContactByUserId(
                SELLER_ID
        )).thenReturn(null);

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertNotNull(result);

        assertNull(
                result.counterpartyContactType()
        );

        assertNull(
                result.counterpartyContactValue()
        );
    }

    @Test
    void unrelatedUserCannotTriggerContactQuery() {

        givenActiveTrade();

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        OTHER_USER_ID
                );

        assertNull(result);

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void completedTradeDoesNotExposeContact() {

        givenActiveTrade();

        trade.setStatus(
                TradeStatus.COMPLETED
        );

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertNull(result);

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void cancelledTradeDoesNotExposeContact() {

        givenActiveTrade();

        trade.setStatus(
                TradeStatus.CANCELLED
        );

        TradeDetailResponse result =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        SELLER_ID
                );

        assertNull(result);

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void inconsistentProductDoesNotExposeContact() {

        givenActiveTrade();

        product.setStatus("PUBLISHED");

        assertThrows(
                IllegalStateException.class,
                () -> service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                )
        );

        verify(tradeMapper, never())
                .findContactByUserId(anyLong());
    }

    @Test
    void contactChangesAreReflectedInLaterQueries() {

        givenActiveTrade();

        when(tradeMapper.findContactByUserId(
                SELLER_ID
        )).thenReturn(
                new com.campustrade.dto.ContactResponse(
                        "QQ",
                        "123456789"
                ),
                new com.campustrade.dto.ContactResponse(
                        "EMAIL",
                        "seller@example.com"
                ),
                null
        );

        TradeDetailResponse first =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertEquals(
                "QQ",
                first.counterpartyContactType()
        );

        TradeDetailResponse second =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertEquals(
                "EMAIL",
                second.counterpartyContactType()
        );

        assertEquals(
                "seller@example.com",
                second.counterpartyContactValue()
        );

        TradeDetailResponse third =
                service.getMyActiveTrade(
                        PRODUCT_ID,
                        BUYER_ID
                );

        assertNull(
                third.counterpartyContactType()
        );

        assertNull(
                third.counterpartyContactValue()
        );

        verify(tradeMapper, times(3))
                .findContactByUserId(SELLER_ID);
    }
}