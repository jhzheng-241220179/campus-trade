package com.campustrade.service;

import com.campustrade.dto.TradeNegotiationResponse;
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
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeCancellationServiceTest {

    private static final Long TRADE_ID = 100L;
    private static final Long PRODUCT_ID = 200L;
    private static final Long SELLER_ID = 5L;
    private static final Long BUYER_ID = 2L;
    private static final Long OUTSIDER_ID = 9L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 8, 16, 0);

    private static final LocalDateTime DEADLINE =
            NOW.plusHours(60);

    private UserMapper userMapper;
    private ProductMapper productMapper;
    private TradeMapper tradeMapper;

    private TradeCancellationService cancellationService;
    private TradeNegotiationService negotiationService;

    private Trade trade;
    private Product product;

    @BeforeEach
    void setUp() {

        userMapper = mock(UserMapper.class);
        productMapper = mock(ProductMapper.class);
        tradeMapper = mock(TradeMapper.class);

        Clock clock = Clock.fixed(
                Instant.parse("2026-12-08T08:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        cancellationService =
                new TradeCancellationService(
                        tradeMapper,
                        productMapper
                );

        negotiationService =
                new TradeNegotiationService(
                        userMapper,
                        productMapper,
                        tradeMapper,
                        clock,
                        cancellationService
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
        trade.setFulfillmentDeadline(DEADLINE);
    }

    private User activeUser(Long id) {

        User user = new User();

        user.setId(id);
        user.setStatus("ACTIVE");
        user.setRole("USER");
        user.setEmailVerified(true);

        return user;
    }

    private void givenActiveTrade() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(trade);

        when(userMapper.findByIdForUpdate(SELLER_ID))
                .thenReturn(activeUser(SELLER_ID));

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(activeUser(BUYER_ID));

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(trade);

        when(tradeMapper.updateNegotiation(any(Trade.class)))
                .thenReturn(1);

        when(tradeMapper.cancelTrade(any(Trade.class)))
                .thenReturn(1);

        when(productMapper.offShelfTradingProduct(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(1);
    }

    private void givenCancellationRequest(Long requester) {

        trade.setPendingRequestType("CANCELLATION");
        trade.setPendingRequestBy(requester);
        trade.setPendingRequestedAt(NOW.minusMinutes(5));
        trade.setPendingRequestVersion(2);
    }

    private void verifyNoCancellation() {

        verify(tradeMapper, never())
                .cancelTrade(any(Trade.class));

        verify(productMapper, never())
                .offShelfTradingProduct(
                        anyLong(),
                        anyLong(),
                        anyInt()
                );
    }

    private void verifyNoWrites() {

        verifyNoCancellation();

        verify(tradeMapper, never())
                .updateNegotiation(any(Trade.class));
    }

    @Test
    void sellerCanRequestCancellation() {

        givenActiveTrade();

        TradeNegotiationResponse response =
                negotiationService.requestCancellation(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                "CANCELLATION",
                response.pendingRequestType()
        );

        assertEquals(
                SELLER_ID,
                response.pendingRequestBy()
        );

        assertEquals(
                3,
                response.pendingRequestVersion()
        );

        assertEquals(
                TradeStatus.IN_PROGRESS,
                response.status()
        );

        assertEquals("TRADING", product.getStatus());

        verifyNoCancellation();
    }

    @Test
    void buyerCanRequestCancellation() {

        givenActiveTrade();

        TradeNegotiationResponse response =
                negotiationService.requestCancellation(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                BUYER_ID,
                response.pendingRequestBy()
        );
    }

    @Test
    void repeatedCancellationRequestDoesNotWriteAgain() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        TradeNegotiationResponse response =
                negotiationService.requestCancellation(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                2,
                response.pendingRequestVersion()
        );

        assertEquals(2, trade.getVersion());

        verifyNoWrites();
    }

    @Test
    void counterpartyCannotReplacePendingCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.requestCancellation(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void pendingExtensionBlocksCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        trade.setPendingRequestType("EXTENSION");

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.requestCancellation(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void counterpartyCanAcceptCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        TradeNegotiationResponse response =
                negotiationService.acceptCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertEquals(
                TradeStatus.CANCELLED,
                response.status()
        );

        assertEquals(
                "MUTUAL_AGREEMENT",
                response.cancellationReason()
        );

        assertEquals(NOW, response.cancelledAt());

        assertNull(response.pendingRequestType());
        assertNull(response.pendingRequestBy());
        assertNull(response.pendingRequestedAt());
        assertNull(response.pendingRequestVersion());

        assertEquals("OFF_SHELF", product.getStatus());

        assertEquals(3, trade.getVersion());
        assertEquals(4, product.getVersion());

        InOrder order =
                inOrder(tradeMapper, productMapper);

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
    void cancellationPreservesPreviousConfirmation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        LocalDateTime confirmedAt =
                NOW.minusMinutes(10);

        trade.setSellerConfirmedAt(confirmedAt);

        negotiationService.acceptCancellation(
                TRADE_ID,
                BUYER_ID,
                2
        );

        assertEquals(
                confirmedAt,
                trade.getSellerConfirmedAt()
        );

        assertNull(trade.getBuyerConfirmedAt());
        assertNull(trade.getCompletedAt());

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );
    }

    @Test
    void extendedTradeCanStillBeCancelled() {

        givenActiveTrade();
        givenCancellationRequest(BUYER_ID);

        LocalDateTime extendedAt =
                NOW.minusHours(1);

        trade.setExtendedAt(extendedAt);

        trade.setFulfillmentDeadline(
                DEADLINE.plusHours(48)
        );

        negotiationService.acceptCancellation(
                TRADE_ID,
                SELLER_ID,
                2
        );

        assertEquals(
                extendedAt,
                trade.getExtendedAt()
        );

        assertEquals(
                DEADLINE.plusHours(48),
                trade.getFulfillmentDeadline()
        );

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );
    }

    @Test
    void requesterCannotAcceptOwnCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> negotiationService.acceptCancellation(
                        TRADE_ID,
                        SELLER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void counterpartyCanRejectCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        TradeNegotiationResponse response =
                negotiationService.rejectCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertNull(response.pendingRequestType());

        assertEquals(
                TradeStatus.IN_PROGRESS,
                response.status()
        );

        assertEquals("TRADING", product.getStatus());

        verifyNoCancellation();
    }

    @Test
    void requesterCanWithdrawCancellation() {

        givenActiveTrade();
        givenCancellationRequest(BUYER_ID);

        TradeNegotiationResponse response =
                negotiationService.withdrawCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertNull(response.pendingRequestVersion());

        assertEquals(
                TradeStatus.IN_PROGRESS,
                response.status()
        );

        verifyNoCancellation();
    }

    @Test
    void requesterCannotRejectOwnCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> negotiationService.rejectCancellation(
                        TRADE_ID,
                        SELLER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void counterpartyCannotWithdrawCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> negotiationService.withdrawCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void staleCancellationVersionIsRejected() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.acceptCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        1
                )
        );

        verifyNoWrites();
    }

    @Test
    void extensionCannotBeAcceptedAsCancellation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        trade.setPendingRequestType("EXTENSION");

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.acceptCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void outsiderCannotRequestCancellation() {

        givenActiveTrade();

        assertThrows(
                AccessDeniedException.class,
                () -> negotiationService.requestCancellation(
                        TRADE_ID,
                        OUTSIDER_ID
                )
        );

        verifyNoInteractions(userMapper, productMapper);
        verifyNoWrites();
    }

    @Test
    void expiredTradeRejectsCancellationNegotiation() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        trade.setFulfillmentDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.acceptCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void completedTradeCannotBeCancelledByNegotiation() {

        givenActiveTrade();

        trade.setStatus(TradeStatus.COMPLETED);
        product.setStatus("SOLD");

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.requestCancellation(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void tradeUpdateConflictPreventsProductUpdate() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        when(tradeMapper.cancelTrade(any(Trade.class)))
                .thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.acceptCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verify(productMapper, never())
                .offShelfTradingProduct(
                        anyLong(),
                        anyLong(),
                        anyInt()
                );
    }

    @Test
    void productUpdateConflictThrowsException() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        when(productMapper.offShelfTradingProduct(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> negotiationService.acceptCancellation(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verify(tradeMapper).cancelTrade(trade);
    }

    @Test
    void invalidCancellationReasonIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> cancellationService.cancelLockedTrade(
                        trade,
                        product,
                        "UNKNOWN",
                        null,
                        NOW
                )
        );

        verifyNoWrites();
    }

    @Test
    void administratorCancellationRequiresDetail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> cancellationService.cancelLockedTrade(
                        trade,
                        product,
                        "ADMIN_CANCELLED",
                        "   ",
                        NOW
                )
        );

        verifyNoWrites();
    }

    @Test
    void oversizedCancellationDetailIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> cancellationService.cancelLockedTrade(
                        trade,
                        product,
                        "ADMIN_CANCELLED",
                        "A".repeat(256),
                        NOW
                )
        );

        verifyNoWrites();
    }

    @Test
    void commonCancellationSupportsAdministratorReason() {

        givenActiveTrade();
        givenCancellationRequest(SELLER_ID);

        cancellationService.cancelLockedTrade(
                trade,
                product,
                "ADMIN_CANCELLED",
                "  Test administrator reason  ",
                NOW
        );

        assertEquals(
                "ADMIN_CANCELLED",
                trade.getCancellationReason()
        );

        assertEquals(
                "Test administrator reason",
                trade.getCancellationDetail()
        );

        assertEquals(
                TradeStatus.CANCELLED,
                trade.getStatus()
        );

        assertEquals("OFF_SHELF", product.getStatus());

        assertNull(trade.getPendingRequestType());
    }

    @Test
    void inconsistentProductCannotBeCancelled() {

        product.setStatus("PUBLISHED");

        assertThrows(
                IllegalStateException.class,
                () -> cancellationService.cancelLockedTrade(
                        trade,
                        product,
                        "TIMEOUT",
                        null,
                        NOW
                )
        );

        verifyNoWrites();
    }
}