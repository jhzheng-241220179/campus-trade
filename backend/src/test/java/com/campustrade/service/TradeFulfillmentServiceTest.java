package com.campustrade.service;

import com.campustrade.dto.TradeConfirmationResponse;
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

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeFulfillmentServiceTest {

    private static final Long TRADE_ID = 300L;
    private static final Long PRODUCT_ID = 10L;

    private static final Long SELLER_ID = 2L;
    private static final Long BUYER_ID = 5L;
    private static final Long OTHER_USER_ID = 8L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(
                    2026, 12, 3, 12, 0
            );

    private UserMapper userMapper;
    private ProductMapper productMapper;
    private TradeMapper tradeMapper;

    private TradeFulfillmentService service;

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
                Instant.parse("2026-12-03T04:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        service = new TradeFulfillmentService(
                userMapper,
                productMapper,
                tradeMapper,
                clock
        );

        seller = activeUser(SELLER_ID);
        buyer = activeUser(BUYER_ID);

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
        trade.setVersion(0);

        trade.setCreatedAt(
                NOW.minusHours(1)
        );

        trade.setFulfillmentDeadline(
                NOW.plusHours(71)
        );
    }

    private User activeUser(Long id) {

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
    }

    private void givenSuccessfulUpdate() {

        when(tradeMapper.updateFulfillmentConfirmation(
                any(Trade.class)
        )).thenReturn(1);

        when(productMapper.markProductSold(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(1);
    }

    private void verifyNoWrites() {

        verify(tradeMapper, never())
                .updateFulfillmentConfirmation(
                        any(Trade.class)
                );

        verify(productMapper, never())
                .markProductSold(
                        anyLong(),
                        anyLong(),
                        anyInt()
                );
    }

    @Test
    void sellerCanConfirmFirst() {

        givenTrade();
        givenSuccessfulUpdate();

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                TradeStatus.IN_PROGRESS,
                result.status()
        );

        assertEquals(
                NOW,
                result.sellerConfirmedAt()
        );

        assertNull(result.buyerConfirmedAt());
        assertNull(result.completedAt());

        verify(tradeMapper)
                .updateFulfillmentConfirmation(trade);

        verify(productMapper, never())
                .markProductSold(
                        anyLong(),
                        anyLong(),
                        anyInt()
                );
    }

    @Test
    void buyerCanConfirmFirst() {

        givenTrade();
        givenSuccessfulUpdate();

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                TradeStatus.IN_PROGRESS,
                result.status()
        );

        assertNull(result.sellerConfirmedAt());

        assertEquals(
                NOW,
                result.buyerConfirmedAt()
        );

        assertNull(result.completedAt());
    }

    @Test
    void buyerAsSecondParticipantCompletesTrade() {

        givenTrade();
        givenSuccessfulUpdate();

        LocalDateTime sellerTime =
                NOW.minusMinutes(10);

        trade.setSellerConfirmedAt(sellerTime);

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                TradeStatus.COMPLETED,
                result.status()
        );

        assertEquals(
                sellerTime,
                result.sellerConfirmedAt()
        );

        assertEquals(
                NOW,
                result.buyerConfirmedAt()
        );

        assertEquals(
                NOW,
                result.completedAt()
        );

        InOrder order = inOrder(
                tradeMapper,
                productMapper
        );

        order.verify(tradeMapper)
                .updateFulfillmentConfirmation(trade);

        order.verify(productMapper)
                .markProductSold(
                        PRODUCT_ID,
                        SELLER_ID,
                        3
                );
    }

    @Test
    void sellerAsSecondParticipantCompletesTrade() {

        givenTrade();
        givenSuccessfulUpdate();

        LocalDateTime buyerTime =
                NOW.minusMinutes(5);

        trade.setBuyerConfirmedAt(buyerTime);

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                TradeStatus.COMPLETED,
                result.status()
        );

        assertEquals(
                buyerTime,
                result.buyerConfirmedAt()
        );

        assertEquals(
                NOW,
                result.sellerConfirmedAt()
        );

        assertEquals(
                NOW,
                result.completedAt()
        );

        verify(productMapper)
                .markProductSold(
                        PRODUCT_ID,
                        SELLER_ID,
                        3
                );
    }

    @Test
    void repeatedConfirmationPreservesOriginalTime() {

        givenTrade();

        LocalDateTime confirmedAt =
                NOW.minusMinutes(20);

        trade.setSellerConfirmedAt(confirmedAt);

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                confirmedAt,
                result.sellerConfirmedAt()
        );

        assertEquals(
                TradeStatus.IN_PROGRESS,
                result.status()
        );

        verifyNoWrites();
    }

    @Test
    void completedTradeCanBeRetried() {

        givenTrade();

        trade.setStatus(TradeStatus.COMPLETED);

        trade.setSellerConfirmedAt(
                NOW.minusMinutes(20)
        );

        trade.setBuyerConfirmedAt(
                NOW.minusMinutes(10)
        );

        trade.setCompletedAt(
                NOW.minusMinutes(10)
        );

        product.setStatus("SOLD");

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                );

        assertEquals(
                TradeStatus.COMPLETED,
                result.status()
        );

        assertEquals(
                NOW.minusMinutes(10),
                result.completedAt()
        );

        verifyNoWrites();
    }

    @Test
    void cancelledTradeCannotBeConfirmed() {

        givenTrade();

        trade.setStatus(TradeStatus.CANCELLED);

        product.setStatus("OFF_SHELF");

        assertThrows(
                ProductConflictException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void expiredTradeRejectsNewConfirmation() {

        givenTrade();

        trade.setFulfillmentDeadline(
                NOW.minusSeconds(1)
        );

        assertThrows(
                ProductConflictException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void exactDeadlineRejectsNewConfirmation() {

        givenTrade();

        trade.setFulfillmentDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void expiredTradeAllowsAlreadyConfirmedRetry() {

        givenTrade();

        LocalDateTime confirmedAt =
                NOW.minusMinutes(20);

        trade.setSellerConfirmedAt(confirmedAt);

        trade.setFulfillmentDeadline(
                NOW.minusMinutes(1)
        );

        TradeConfirmationResponse result =
                service.confirmFulfillment(
                        TRADE_ID,
                        SELLER_ID
                );

        assertEquals(
                confirmedAt,
                result.sellerConfirmedAt()
        );

        verifyNoWrites();
    }

    @Test
    void unrelatedUserCannotConfirm() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(trade);

        assertThrows(
                AccessDeniedException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        OTHER_USER_ID
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper
        );

        verifyNoWrites();
    }

    @Test
    void missingTradeReturnsNotFound() {

        when(tradeMapper.findById(TRADE_ID))
                .thenReturn(null);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.confirmFulfillment(
                                TRADE_ID,
                                BUYER_ID
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verifyNoInteractions(
                userMapper,
                productMapper
        );
    }

    @Test
    void unavailableCurrentAccountCannotConfirm() {

        givenTrade();

        buyer.setStatus("BANNED");

        assertThrows(
                AccessDeniedException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void unavailableCounterpartyBlocksNewConfirmation() {

        givenTrade();

        seller.setStatus("BANNED");

        assertThrows(
                AccessDeniedException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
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
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        SELLER_ID
                )
        );

        verifyNoWrites();
    }

    @Test
    void tradeUpdateFailurePreventsProductUpdate() {

        givenTrade();

        trade.setSellerConfirmedAt(
                NOW.minusMinutes(5)
        );

        when(tradeMapper.updateFulfillmentConfirmation(
                any(Trade.class)
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verify(productMapper, never())
                .markProductSold(
                        anyLong(),
                        anyLong(),
                        anyInt()
                );
    }

    @Test
    void productUpdateFailureThrowsException() {

        givenTrade();

        trade.setSellerConfirmedAt(
                NOW.minusMinutes(5)
        );

        when(tradeMapper.updateFulfillmentConfirmation(
                any(Trade.class)
        )).thenReturn(1);

        when(productMapper.markProductSold(
                PRODUCT_ID,
                SELLER_ID,
                3
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        BUYER_ID
                )
        );

        verify(tradeMapper)
                .updateFulfillmentConfirmation(trade);

        verify(productMapper)
                .markProductSold(
                        PRODUCT_ID,
                        SELLER_ID,
                        3
                );
    }

    @Test
    void locksAreAcquiredInCorrectOrder() {

        givenTrade();
        givenSuccessfulUpdate();

        service.confirmFulfillment(
                TRADE_ID,
                BUYER_ID
        );

        InOrder order = inOrder(
                userMapper,
                productMapper,
                tradeMapper
        );

        order.verify(tradeMapper)
                .findById(TRADE_ID);

        order.verify(userMapper)
                .findByIdForUpdate(SELLER_ID);

        order.verify(userMapper)
                .findByIdForUpdate(BUYER_ID);

        order.verify(productMapper)
                .findByIdForUpdate(PRODUCT_ID);

        order.verify(tradeMapper)
                .findByIdForUpdate(TRADE_ID);

        order.verify(tradeMapper)
                .updateFulfillmentConfirmation(trade);
    }

    @Test
    void invalidTradeIdIsRejected() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.confirmFulfillment(
                        0L,
                        BUYER_ID
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper,
                tradeMapper
        );
    }

    @Test
    void missingIdentityIsRejected() {

        assertThrows(
                AccessDeniedException.class,
                () -> service.confirmFulfillment(
                        TRADE_ID,
                        null
                )
        );

        verifyNoInteractions(
                userMapper,
                productMapper,
                tradeMapper
        );
    }
}