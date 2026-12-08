package com.campustrade.service;

import com.campustrade.exception.ProductConflictException;
import com.campustrade.mapper.ProductMapper;
import com.campustrade.mapper.TradeMapper;
import com.campustrade.mapper.UserMapper;
import com.campustrade.model.Product;
import com.campustrade.model.Trade;
import com.campustrade.model.TradeStatus;
import com.campustrade.model.User;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeExpirationServiceTest {

    private static final Long TRADE_ID = 100L;
    private static final Long PRODUCT_ID = 200L;
    private static final Long SELLER_ID = 5L;
    private static final Long BUYER_ID = 2L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 8, 16, 0);

    private UserMapper userMapper;
    private ProductMapper productMapper;
    private TradeMapper tradeMapper;

    private TradeExpirationService expirationService;

    private Trade trade;
    private Product product;

    private User seller;
    private User buyer;

    @BeforeEach
    void setUp() {

        userMapper = mock(UserMapper.class);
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

        expirationService =
                new TradeExpirationService(
                        userMapper,
                        productMapper,
                        tradeMapper,
                        cancellationService,
                        clock
                );

        seller = createUser(SELLER_ID);
        buyer = createUser(BUYER_ID);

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

        trade.setCreatedAt(
                NOW.minusHours(73)
        );

        trade.setFulfillmentDeadline(
                NOW.minusHours(1)
        );
    }

    private User createUser(Long id) {

        User user = new User();

        user.setId(id);
        user.setStatus("ACTIVE");
        user.setRole("USER");
        user.setEmailVerified(true);

        return user;
    }

    private void givenTrade() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(trade);

        when(userMapper.findByIdForUpdate(SELLER_ID))
                .thenReturn(seller);

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(buyer);

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(trade);

        when(tradeMapper.cancelTrade(any(Trade.class)))
                .thenReturn(1);

        when(productMapper.offShelfTradingProduct(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(1);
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
    void expiredTradeIsCancelled() {

        givenTrade();

        assertTrue(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );

        assertEquals(
                "TIMEOUT",
                trade.getCancellationReason()
        );

        assertEquals(
                NOW,
                trade.getCancelledAt()
        );

        assertEquals(
                "OFF_SHELF",
                product.getStatus()
        );

        assertEquals(3, trade.getVersion());
        assertEquals(4, product.getVersion());
    }

    @Test
    void exactDeadlineTriggersCancellation() {

        givenTrade();

        trade.setFulfillmentDeadline(NOW);

        assertTrue(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );
    }

    @Test
    void tradeBeforeDeadlineIsNotCancelled() {

        givenTrade();

        trade.setFulfillmentDeadline(
                NOW.plusSeconds(1)
        );

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void timeoutPreservesSellerConfirmation() {

        givenTrade();

        LocalDateTime confirmedAt =
                NOW.minusHours(2);

        trade.setSellerConfirmedAt(confirmedAt);

        expirationService.processExpiredTrade(
                TRADE_ID
        );

        assertEquals(
                confirmedAt,
                trade.getSellerConfirmedAt()
        );

        assertNull(trade.getBuyerConfirmedAt());

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );
    }

    @Test
    void timeoutPreservesBuyerConfirmation() {

        givenTrade();

        LocalDateTime confirmedAt =
                NOW.minusHours(2);

        trade.setBuyerConfirmedAt(confirmedAt);

        expirationService.processExpiredTrade(
                TRADE_ID
        );

        assertEquals(
                confirmedAt,
                trade.getBuyerConfirmedAt()
        );

        assertNull(trade.getSellerConfirmedAt());

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );
    }

    @Test
    void timeoutClearsPendingExtension() {

        givenTrade();

        trade.setPendingRequestType("EXTENSION");
        trade.setPendingRequestBy(SELLER_ID);
        trade.setPendingRequestedAt(
                NOW.minusHours(2)
        );
        trade.setPendingRequestVersion(2);

        expirationService.processExpiredTrade(
                TRADE_ID
        );

        assertNull(trade.getPendingRequestType());
        assertNull(trade.getPendingRequestBy());
        assertNull(trade.getPendingRequestedAt());
        assertNull(trade.getPendingRequestVersion());

        assertNull(trade.getExtendedAt());
    }

    @Test
    void timeoutClearsPendingCancellation() {

        givenTrade();

        trade.setPendingRequestType("CANCELLATION");
        trade.setPendingRequestBy(BUYER_ID);
        trade.setPendingRequestedAt(
                NOW.minusHours(2)
        );
        trade.setPendingRequestVersion(2);

        expirationService.processExpiredTrade(
                TRADE_ID
        );

        assertNull(trade.getPendingRequestType());
        assertNull(trade.getPendingRequestBy());
        assertNull(trade.getPendingRequestedAt());
        assertNull(trade.getPendingRequestVersion());

        assertEquals(
                "TIMEOUT",
                trade.getCancellationReason()
        );
    }

    @Test
    void expiredExtendedTradePreservesExtensionRecord() {

        givenTrade();

        trade.setCreatedAt(
                NOW.minusHours(121)
        );

        LocalDateTime extendedAt =
                NOW.minusHours(60);

        trade.setExtendedAt(extendedAt);

        LocalDateTime deadline =
                trade.getFulfillmentDeadline();

        expirationService.processExpiredTrade(
                TRADE_ID
        );

        assertEquals(
                extendedAt,
                trade.getExtendedAt()
        );

        assertEquals(
                deadline,
                trade.getFulfillmentDeadline()
        );
    }

    @Test
    void completedTradeIsSkipped() {

        givenTrade();

        trade.setStatus(TradeStatus.COMPLETED);
        product.setStatus("SOLD");

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper
        );

        verifyNoWrites();
    }

    @Test
    void cancelledTradeIsSkipped() {

        givenTrade();

        trade.setStatus(TradeStatus.CANCELLED);
        product.setStatus("OFF_SHELF");

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void missingTradeIsSkipped() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(null);

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper
        );

        verifyNoWrites();
    }

    @Test
    void tradeCompletedBeforeLockIsSkipped() {

        givenTrade();

        Trade completed = new Trade();

        completed.setId(TRADE_ID);
        completed.setStatus(TradeStatus.COMPLETED);

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(completed);

        product.setStatus("SOLD");

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void extendedDeadlineIsRecheckedAfterLock() {

        givenTrade();

        Trade latest = new Trade();

        latest.setId(TRADE_ID);
        latest.setProductId(PRODUCT_ID);
        latest.setSellerId(SELLER_ID);
        latest.setBuyerId(BUYER_ID);
        latest.setStatus(TradeStatus.IN_PROGRESS);
        latest.setVersion(3);

        latest.setFulfillmentDeadline(
                NOW.plusHours(47)
        );

        latest.setExtendedAt(
                NOW.minusHours(2)
        );

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(latest);

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void bannedAccountDoesNotPreventTimeout() {

        givenTrade();

        buyer.setStatus("BANNED");

        assertTrue(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        assertEquals(
                "TIMEOUT",
                trade.getCancellationReason()
        );
    }

    @Test
    void missingAccountIsRejected() {

        givenTrade();

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void inconsistentProductStateIsRejected() {

        givenTrade();

        product.setStatus("PUBLISHED");

        assertThrows(
                IllegalStateException.class,
                () -> expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void locksAreAcquiredInCorrectOrder() {

        givenTrade();

        expirationService.processExpiredTrade(
                TRADE_ID
        );

        InOrder order = inOrder(
                userMapper,
                productMapper,
                tradeMapper
        );

        order.verify(tradeMapper)
                .findById(TRADE_ID);

        order.verify(userMapper)
                .findByIdForUpdate(BUYER_ID);

        order.verify(userMapper)
                .findByIdForUpdate(SELLER_ID);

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
    void repeatedProcessingDoesNotCancelAgain() {

        givenTrade();

        assertTrue(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        assertFalse(
                expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verify(tradeMapper, times(1))
                .cancelTrade(trade);

        verify(productMapper, times(1))
                .offShelfTradingProduct(
                        PRODUCT_ID,
                        SELLER_ID,
                        3
                );
    }

    @Test
    void productUpdateFailurePropagatesException() {

        givenTrade();

        when(productMapper.offShelfTradingProduct(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> expirationService.processExpiredTrade(
                        TRADE_ID
                )
        );

        verify(tradeMapper).cancelTrade(trade);
    }

    @Test
    void invalidTradeIdIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> expirationService.processExpiredTrade(
                        0L
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper,
                tradeMapper
        );
    }
}