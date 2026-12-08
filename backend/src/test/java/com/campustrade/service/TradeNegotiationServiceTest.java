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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TradeNegotiationServiceTest {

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

    private TradeNegotiationService service;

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

        service = new TradeNegotiationService(
                userMapper,
                productMapper,
                tradeMapper,
                clock,
                new TradeCancellationService(
                        tradeMapper,
                        productMapper
                )
        );

        seller = activeUser(SELLER_ID);
        buyer = activeUser(BUYER_ID);

        product = new Product();
        product.setId(PRODUCT_ID);
        product.setSellerId(SELLER_ID);
        product.setStatus("TRADING");
        product.setVersion(1);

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
                .thenReturn(seller);

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(buyer);

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(tradeMapper.findByIdForUpdate(TRADE_ID))
                .thenReturn(trade);

        when(tradeMapper.updateNegotiation(any(Trade.class)))
                .thenReturn(1);
    }

    private void givenExtensionRequest(Long requesterId) {

        trade.setPendingRequestType("EXTENSION");
        trade.setPendingRequestBy(requesterId);
        trade.setPendingRequestedAt(NOW.minusMinutes(5));
        trade.setPendingRequestVersion(2);
    }

    private void verifyNoWrites() {

        verify(tradeMapper, never())
                .updateNegotiation(any(Trade.class));
    }

    @Test
    void sellerCanRequestExtension() {

        givenActiveTrade();

        TradeNegotiationResponse response =
                service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                "EXTENSION",
                response.pendingRequestType()
        );

        assertEquals(
                SELLER_ID,
                response.pendingRequestBy()
        );

        assertEquals(
                NOW,
                response.pendingRequestedAt()
        );

        assertEquals(
                3,
                response.pendingRequestVersion()
        );

        assertEquals(3, trade.getVersion());

        assertEquals(
                DEADLINE,
                response.fulfillmentDeadline()
        );

        assertNull(response.extendedAt());

        verify(tradeMapper).updateNegotiation(trade);
    }

    @Test
    void buyerCanRequestExtension() {

        givenActiveTrade();

        TradeNegotiationResponse response =
                service.requestExtension(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                BUYER_ID,
                response.pendingRequestBy()
        );
    }

    @Test
    void repeatedRequestReturnsExistingApplication() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        TradeNegotiationResponse response =
                service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                2,
                response.pendingRequestVersion()
        );

        assertEquals(
                NOW.minusMinutes(5),
                response.pendingRequestedAt()
        );

        assertEquals(2, trade.getVersion());

        verifyNoWrites();
    }

    @Test
    void anotherRequestCannotReplacePendingApplication() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        assertThrows(
                ProductConflictException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void cancellationRequestBlocksExtensionRequest() {

        givenActiveTrade();

        trade.setPendingRequestType("CANCELLATION");
        trade.setPendingRequestBy(SELLER_ID);
        trade.setPendingRequestedAt(NOW.minusMinutes(5));
        trade.setPendingRequestVersion(2);

        assertThrows(
                ProductConflictException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void counterpartyCanAcceptExtension() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        TradeNegotiationResponse response =
                service.acceptExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertEquals(
                DEADLINE.plusHours(48),
                response.fulfillmentDeadline()
        );

        assertEquals(NOW, response.extendedAt());

        assertEquals(
                TradeStatus.IN_PROGRESS,
                response.status()
        );

        assertNull(response.pendingRequestType());
        assertNull(response.pendingRequestBy());
        assertNull(response.pendingRequestedAt());
        assertNull(response.pendingRequestVersion());

        verify(tradeMapper).updateNegotiation(trade);
    }

    @Test
    void extensionCanBeUsedOnlyOnce() {

        givenActiveTrade();

        trade.setExtendedAt(NOW.minusHours(1));

        assertThrows(
                ProductConflictException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void requesterCannotAcceptOwnApplication() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> service.acceptExtension(
                        TRADE_ID,
                        SELLER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void counterpartyCanRejectExtension() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        TradeNegotiationResponse response =
                service.rejectExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertNull(response.pendingRequestType());
        assertNull(response.pendingRequestVersion());
        assertNull(response.extendedAt());

        assertEquals(
                DEADLINE,
                response.fulfillmentDeadline()
        );
    }

    @Test
    void requesterCannotRejectOwnApplication() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> service.rejectExtension(
                        TRADE_ID,
                        SELLER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void requesterCanWithdrawApplication() {

        givenActiveTrade();
        givenExtensionRequest(BUYER_ID);

        TradeNegotiationResponse response =
                service.withdrawExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertNull(response.pendingRequestType());
        assertNull(response.pendingRequestBy());
        assertNull(response.pendingRequestedAt());
        assertNull(response.pendingRequestVersion());

        assertEquals(
                DEADLINE,
                response.fulfillmentDeadline()
        );
    }

    @Test
    void counterpartyCannotWithdrawApplication() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        assertThrows(
                AccessDeniedException.class,
                () -> service.withdrawExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void staleApplicationVersionIsRejected() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        assertThrows(
                ProductConflictException.class,
                () -> service.acceptExtension(
                        TRADE_ID,
                        BUYER_ID,
                        1
                )
        );

        verifyNoWrites();
    }

    @Test
    void applicationVersionSurvivesOtherTradeUpdates() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        trade.setVersion(5);
        trade.setBuyerConfirmedAt(
                NOW.minusMinutes(2)
        );

        TradeNegotiationResponse response =
                service.acceptExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                );

        assertEquals(
                DEADLINE.plusHours(48),
                response.fulfillmentDeadline()
        );

        assertEquals(6, trade.getVersion());

        assertEquals(
                NOW.minusMinutes(2),
                trade.getBuyerConfirmedAt()
        );
    }

    @Test
    void outsiderCannotRequestExtension() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(trade);

        assertThrows(
                AccessDeniedException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        OUTSIDER_ID
                )
        );

        verifyNoInteractions(userMapper, productMapper);

        verifyNoWrites();
    }

    @Test
    void expiredTradeCannotRequestExtension() {

        givenActiveTrade();

        trade.setFulfillmentDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void expiredTradeCannotAcceptExtension() {

        givenActiveTrade();
        givenExtensionRequest(SELLER_ID);

        trade.setFulfillmentDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                () -> service.acceptExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verifyNoWrites();
    }

    @Test
    void completedTradeCannotRequestExtension() {

        givenActiveTrade();

        trade.setStatus(TradeStatus.COMPLETED);
        product.setStatus("SOLD");

        assertThrows(
                ProductConflictException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void bannedParticipantBlocksNegotiation() {

        givenActiveTrade();

        buyer.setStatus("BANNED");

        assertThrows(
                AccessDeniedException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void locksAreAcquiredInAscendingOrder() {

        givenActiveTrade();

        service.requestExtension(
                TRADE_ID,
                SELLER_ID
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
                .updateNegotiation(trade);
    }

    @Test
    void updateConflictIsRejected() {

        givenActiveTrade();

        when(tradeMapper.updateNegotiation(any(Trade.class)))
                .thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> service.requestExtension(
                        TRADE_ID,
                        SELLER_ID
                )
        );
    }

    @Test
    void invalidApplicationVersionIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.acceptExtension(
                        TRADE_ID,
                        BUYER_ID,
                        0
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper,
                tradeMapper
        );
    }

    @Test
    void missingApplicationCannotBeAccepted() {

        givenActiveTrade();

        assertThrows(
                ProductConflictException.class,
                () -> service.acceptExtension(
                        TRADE_ID,
                        BUYER_ID,
                        2
                )
        );

        verifyNoWrites();
    }
}