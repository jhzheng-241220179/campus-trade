package com.campustrade.service;

import com.campustrade.dto.TradeNegotiationResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeGovernanceServiceTest {

    private static final Long TRADE_ID = 100L;
    private static final Long PRODUCT_ID = 200L;
    private static final Long SELLER_ID = 5L;
    private static final Long BUYER_ID = 2L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 8, 16, 0);

    private JdbcTemplate jdbc;
    private ProductMapper productMapper;
    private TradeMapper tradeMapper;

    private TradeGovernanceService governanceService;

    private Trade trade;
    private Product product;

    @BeforeEach
    void setUp() {

        jdbc = mock(JdbcTemplate.class);
        productMapper = mock(ProductMapper.class);
        tradeMapper = mock(TradeMapper.class);

        Clock clock = Clock.fixed(
                Instant.parse("2026-12-08T08:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        TradeCancellationService cancellationService =
                new TradeCancellationService(
                        tradeMapper,
                        productMapper
                );

        governanceService =
                new TradeGovernanceService(
                        jdbc,
                        productMapper,
                        tradeMapper,
                        cancellationService,
                        clock
                );

        product = new Product();

        product.setId(PRODUCT_ID);
        product.setSellerId(SELLER_ID);
        product.setStatus("TRADING");
        product.setVersion(3);

        trade = new Trade();

        trade.setId(TRADE_ID);
        trade.setProductId(PRODUCT_ID);
        trade.setSellerId(SELLER_ID);
        trade.setBuyerId(BUYER_ID);
        trade.setStatus(TradeStatus.IN_PROGRESS);
        trade.setVersion(2);
        trade.setCreatedAt(NOW.minusHours(12));
        trade.setFulfillmentDeadline(NOW.plusHours(60));
    }

    private void givenActiveTrade() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(trade);

        when(productMapper.findById(PRODUCT_ID))
                .thenReturn(product);

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(trade);

        when(tradeMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(trade);

        when(tradeMapper.cancelTrade(any(Trade.class)))
                .thenReturn(1);

        when(productMapper.offShelfTradingProduct(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(1);
    }

    private void givenRelatedProducts(
            Long userId,
            List<Long> productIds
    ) {

        when(jdbc.query(
                contains("UNION"),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Long>>any(),
                eq(userId),
                eq(userId)
        )).thenReturn(productIds);
    }

    private void givenPendingRequest() {

        trade.setPendingRequestType("EXTENSION");
        trade.setPendingRequestBy(SELLER_ID);
        trade.setPendingRequestedAt(
                NOW.minusMinutes(5)
        );
        trade.setPendingRequestVersion(2);
    }

    private void verifyNoWrites() {

        verify(tradeMapper, never())
                .cancelTrade(any(Trade.class));

        verify(productMapper, never())
                .offShelfTradingProduct(
                        anyLong(),
                        anyLong(),
                        anyInt()
                );
    }

    @Test
    void banningSellerCancelsFormalTrade() {

        givenActiveTrade();

        givenRelatedProducts(
                SELLER_ID,
                List.of(PRODUCT_ID)
        );

        governanceService
                .cancelTradesForBannedUser(SELLER_ID);

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );

        assertEquals(
                "ACCOUNT_BANNED",
                trade.getCancellationReason()
        );

        assertEquals("OFF_SHELF", product.getStatus());

        assertEquals(NOW, trade.getCancelledAt());
    }

    @Test
    void banningBuyerCancelsFormalTrade() {

        givenActiveTrade();

        givenRelatedProducts(
                BUYER_ID,
                List.of(PRODUCT_ID)
        );

        governanceService
                .cancelTradesForBannedUser(BUYER_ID);

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );

        assertEquals(
                "ACCOUNT_BANNED",
                trade.getCancellationReason()
        );

        assertEquals("OFF_SHELF", product.getStatus());
    }

    @Test
    void banPreservesConfirmationAndClearsRequest() {

        givenActiveTrade();
        givenPendingRequest();

        givenRelatedProducts(
                SELLER_ID,
                List.of(PRODUCT_ID)
        );

        LocalDateTime confirmedAt =
                NOW.minusMinutes(10);

        trade.setSellerConfirmedAt(confirmedAt);

        governanceService
                .cancelTradesForBannedUser(SELLER_ID);

        assertEquals(
                confirmedAt,
                trade.getSellerConfirmedAt()
        );

        assertNull(trade.getPendingRequestType());
        assertNull(trade.getPendingRequestVersion());

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );
    }

    @Test
    void noActiveTradeRequiresNoCancellation() {

        givenRelatedProducts(
                SELLER_ID,
                List.of(PRODUCT_ID)
        );

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(tradeMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(null);

        governanceService
                .cancelTradesForBannedUser(SELLER_ID);

        verifyNoWrites();
    }

    @Test
    void unrelatedTradeIsNotCancelled() {

        givenActiveTrade();

        givenRelatedProducts(
                99L,
                List.of(PRODUCT_ID)
        );

        governanceService
                .cancelTradesForBannedUser(99L);

        verifyNoWrites();
    }

    @Test
    void bannedUserProductsAreProcessedInOrder() {

        givenRelatedProducts(
                SELLER_ID,
                List.of(100L, 200L, 300L)
        );

        governanceService
                .cancelTradesForBannedUser(SELLER_ID);

        InOrder order = inOrder(productMapper);

        order.verify(productMapper)
                .findByIdForUpdate(100L);

        order.verify(productMapper)
                .findByIdForUpdate(200L);

        order.verify(productMapper)
                .findByIdForUpdate(300L);
    }

    @Test
    void offShelfCancelsActiveTrade() {

        givenActiveTrade();
        givenPendingRequest();

        governanceService
                .cancelTradeForOffShelf(product);

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );

        assertEquals(
                "ADMIN_OFF_SHELF",
                trade.getCancellationReason()
        );

        assertEquals("OFF_SHELF", product.getStatus());

        assertNull(trade.getPendingRequestType());
    }

    @Test
    void tradingProductWithoutTradeIsRejected() {

        assertThrows(
                IllegalStateException.class,
                () -> governanceService
                        .cancelTradeForOffShelf(product)
        );

        verifyNoWrites();
    }

    @Test
    void nonTradingProductCannotUseTradeGovernance() {

        product.setStatus("PUBLISHED");

        assertThrows(
                ProductConflictException.class,
                () -> governanceService
                        .cancelTradeForOffShelf(product)
        );

        verifyNoWrites();
    }

    @Test
    void administratorCanCancelTrade() {

        givenActiveTrade();
        givenPendingRequest();

        TradeNegotiationResponse result =
                governanceService.adminCancelTrade(
                        TRADE_ID,
                        "  违规商品  "
                );

        assertEquals(
                TradeStatus.CANCELLED,
                result.status()
        );

        assertEquals(
                "ADMIN_CANCELLED",
                result.cancellationReason()
        );

        assertEquals(
                "违规商品",
                result.cancellationDetail()
        );

        assertNull(result.pendingRequestType());

        assertEquals("OFF_SHELF", product.getStatus());
    }

    @Test
    void administratorCancellationRequiresReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> governanceService.adminCancelTrade(
                        TRADE_ID,
                        " "
                )
        );

        verifyNoInteractions(
                productMapper,
                tradeMapper
        );
    }

    @Test
    void oversizedReasonIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> governanceService.adminCancelTrade(
                        TRADE_ID,
                        "A".repeat(256)
                )
        );

        verifyNoWrites();
    }

    @Test
    void nonexistentTradeReturnsNotFound() {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> governanceService.adminCancelTrade(
                                TRADE_ID,
                                "测试原因"
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verifyNoWrites();
    }

    @Test
    void completedTradeCannotBeCancelled() {

        givenActiveTrade();

        trade.setStatus(TradeStatus.COMPLETED);
        product.setStatus("SOLD");

        assertThrows(
                ProductConflictException.class,
                () -> governanceService.adminCancelTrade(
                        TRADE_ID,
                        "测试原因"
                )
        );

        verifyNoWrites();
    }

    @Test
    void cancelledTradeCannotBeCancelledAgain() {

        givenActiveTrade();

        trade.setStatus(TradeStatus.CANCELLED);
        product.setStatus("OFF_SHELF");

        assertThrows(
                ProductConflictException.class,
                () -> governanceService.adminCancelTrade(
                        TRADE_ID,
                        "测试原因"
                )
        );

        verifyNoWrites();
    }

    @Test
    void latestTradeStateIsCheckedAfterLock() {

        givenActiveTrade();

        Trade completed = new Trade();

        completed.setId(TRADE_ID);
        completed.setProductId(PRODUCT_ID);
        completed.setSellerId(SELLER_ID);
        completed.setBuyerId(BUYER_ID);
        completed.setStatus(TradeStatus.COMPLETED);

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(completed);

        assertThrows(
                ProductConflictException.class,
                () -> governanceService.adminCancelTrade(
                        TRADE_ID,
                        "测试原因"
                )
        );

        verifyNoWrites();
    }

    @Test
    void adminCancellationLocksProductBeforeTrade() {

        givenActiveTrade();

        governanceService.adminCancelTrade(
                TRADE_ID,
                "测试原因"
        );

        InOrder order = inOrder(
                tradeMapper,
                productMapper
        );

        order.verify(tradeMapper)
                .findById(TRADE_ID);

        order.verify(productMapper)
                .findByIdForUpdate(PRODUCT_ID);

        order.verify(tradeMapper)
                .findByIdForUpdate(TRADE_ID);

        order.verify(tradeMapper)
                .cancelTrade(trade);

        order.verify(productMapper)
                .offShelfTradingProduct(
                        PRODUCT_ID,
                        SELLER_ID,
                        3
                );
    }

    @Test
    void productUpdateFailurePropagatesException() {

        givenActiveTrade();

        when(productMapper.offShelfTradingProduct(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> governanceService.adminCancelTrade(
                        TRADE_ID,
                        "测试原因"
                )
        );
    }

    private void givenActiveNormalUser(Long userId) {

        when(jdbc.query(
                contains("FROM users"),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Object>>any(),
                eq(userId)
        )).thenAnswer(invocation -> {

            RowMapper<?> mapper =
                    invocation.getArgument(1);

            ResultSet rs = mock(ResultSet.class);

            when(rs.getLong("id"))
                    .thenReturn(userId);

            when(rs.getString("role"))
                    .thenReturn("USER");

            when(rs.getString("status"))
                    .thenReturn("ACTIVE");

            when(rs.getBoolean("email_verified"))
                    .thenReturn(true);

            return List.of(mapper.mapRow(rs, 0));
        });

        when(jdbc.update(
                contains("UPDATE users"),
                eq(userId)
        )).thenReturn(1);
    }

    @Test
    void adminAccountServiceInvokesTradeGovernance() {

        ReservationLifecycleService lifecycle =
                mock(ReservationLifecycleService.class);

        TradeGovernanceService governance =
                mock(TradeGovernanceService.class);

        AdminAccountService adminService =
                new AdminAccountService(
                        jdbc,
                        lifecycle,
                        governance
                );

        givenActiveNormalUser(BUYER_ID);

        adminService.ban(BUYER_ID);

        InOrder order = inOrder(
                jdbc,
                governance,
                lifecycle
        );

        order.verify(jdbc).update(
                contains("UPDATE users"),
                eq(BUYER_ID)
        );

        order.verify(governance)
                .cancelTradesForBannedUser(BUYER_ID);

        order.verify(lifecycle)
                .cancelSellerReservations(BUYER_ID);

        order.verify(lifecycle)
                .cancelBuyerReservations(BUYER_ID);
    }

    @Test
    void tradeGovernanceFailureStopsBanProcessing() {

        ReservationLifecycleService lifecycle =
                mock(ReservationLifecycleService.class);

        TradeGovernanceService governance =
                mock(TradeGovernanceService.class);

        AdminAccountService adminService =
                new AdminAccountService(
                        jdbc,
                        lifecycle,
                        governance
                );

        givenActiveNormalUser(BUYER_ID);

        doThrow(
                new ProductConflictException(
                        "模拟交易治理失败"
                )
        ).when(governance)
                .cancelTradesForBannedUser(BUYER_ID);

        assertThrows(
                ProductConflictException.class,
                () -> adminService.ban(BUYER_ID)
        );

        verifyNoInteractions(lifecycle);

        verify(jdbc, never()).update(
                contains("UPDATE products"),
                eq(BUYER_ID)
        );
    }

    @Test
    void adminProductServiceDelegatesTradingProduct() {

        ReservationLifecycleService lifecycle =
                mock(ReservationLifecycleService.class);

        TradeGovernanceService governance =
                mock(TradeGovernanceService.class);

        AdminProductService adminService =
                new AdminProductService(
                        productMapper,
                        jdbc,
                        lifecycle,
                        governance
                );

        when(productMapper.findById(PRODUCT_ID))
                .thenReturn(product);

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(jdbc.query(
                contains("FOR UPDATE"),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Long>>any(),
                eq(SELLER_ID)
        )).thenReturn(List.of(SELLER_ID));

        adminService.forceOffShelf(PRODUCT_ID);

        verify(governance)
                .cancelTradeForOffShelf(product);

        verifyNoInteractions(lifecycle);

        verify(jdbc, never()).update(
                contains("UPDATE products"),
                any(),
                any(),
                any()
        );
    }
}