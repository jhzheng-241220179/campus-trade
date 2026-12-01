package com.campustrade.service;

import com.campustrade.config.ReservationProperties;
import com.campustrade.dto.TradeDecisionResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.mapper.*;
import com.campustrade.model.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TradeResponseServiceTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long ROUND_ID = 100L;
    private static final Long RESERVATION_ID = 200L;
    private static final Long NEXT_RESERVATION_ID = 201L;
    private static final Long SELLER_ID = 2L;
    private static final Long BUYER_ID = 5L;
    private static final Long NEXT_BUYER_ID = 6L;
    private static final Long TRADE_ID = 300L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 1, 15, 0);

    private UserMapper userMapper;
    private ProductMapper productMapper;
    private ReservationRoundMapper roundMapper;
    private ProductReservationMapper reservationMapper;
    private TradeMatchingMapper matchingMapper;
    private TradeMapper tradeMapper;

    private TradeResponseService service;

    private Product product;
    private ReservationRound round;
    private ProductReservation invitation;

    @BeforeEach
    void setUp() {

        userMapper = mock(UserMapper.class);
        productMapper = mock(ProductMapper.class);
        roundMapper = mock(ReservationRoundMapper.class);
        reservationMapper = mock(ProductReservationMapper.class);
        matchingMapper = mock(TradeMatchingMapper.class);
        tradeMapper = mock(TradeMapper.class);

        ReservationProperties properties =
                new ReservationProperties();

        Clock clock = Clock.fixed(
                Instant.parse("2026-12-01T07:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        service = new TradeResponseService(
                userMapper,
                productMapper,
                roundMapper,
                reservationMapper,
                matchingMapper,
                tradeMapper,
                properties,
                clock
        );

        product = new Product();

        product.setId(PRODUCT_ID);
        product.setSellerId(SELLER_ID);
        product.setStatus("PUBLISHED");
        product.setPrice(new BigDecimal("120.00"));
        product.setVersion(0);

        round = new ReservationRound();

        round.setId(ROUND_ID);
        round.setProductId(PRODUCT_ID);
        round.setStatus(ReservationRoundStatus.MATCHING);
        round.setVersion(3);
        round.setDrawVersion(2);

        round.setFirstReservedAt(NOW.minusMinutes(40));
        round.setPriorityEndsAt(NOW.minusMinutes(39));
        round.setCoolingEndsAt(NOW.minusMinutes(10));
        round.setSellerResponseDeadline(NOW.plusMinutes(20));
        round.setMatchingDeadline(NOW.plusMinutes(45));

        invitation = reservation(
                RESERVATION_ID,
                BUYER_ID,
                ReservationStatus.INVITED,
                1,
                0
        );

        invitation.setInvitedAt(NOW.minusMinutes(5));
        invitation.setInvitationDeadline(NOW.plusMinutes(10));
    }

    // =================================================
    // 测试辅助方法
    // =================================================

    private User account(Long id, String status) {

        User user = new User();

        user.setId(id);
        user.setStatus(status);
        user.setEmailVerified(true);

        return user;
    }

    private ProductReservation reservation(
            Long id,
            Long buyerId,
            ReservationStatus status,
            int position,
            int version
    ) {
        ProductReservation reservation =
                new ProductReservation();

        reservation.setId(id);
        reservation.setRoundId(ROUND_ID);
        reservation.setBuyerId(buyerId);
        reservation.setStatus(status);
        reservation.setQueuePosition(position);
        reservation.setVersion(version);

        return reservation;
    }

    private void givenResponseContext() {

        when(productMapper.findById(PRODUCT_ID))
                .thenReturn(product);

        when(userMapper.findByIdForUpdate(SELLER_ID))
                .thenReturn(account(SELLER_ID, "ACTIVE"));

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(account(BUYER_ID, "ACTIVE"));

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(round);

        when(reservationMapper.findByRoundAndBuyerForUpdate(
                ROUND_ID,
                BUYER_ID
        )).thenReturn(invitation);
    }

    private void givenExpirationContext() {

        when(roundMapper.findById(ROUND_ID))
                .thenReturn(round);

        when(productMapper.findByIdForUpdate(PRODUCT_ID))
                .thenReturn(product);

        when(roundMapper.findByIdForUpdate(ROUND_ID))
                .thenReturn(round);

        when(matchingMapper.findInvitedForUpdate(ROUND_ID))
                .thenReturn(invitation);
    }

    private void givenAcceptanceUpdates() {

        when(matchingMapper.acceptInvitation(
                RESERVATION_ID,
                ROUND_ID,
                BUYER_ID,
                NOW,
                0
        )).thenReturn(1);

        when(matchingMapper.completeMatchingRound(
                ROUND_ID,
                NOW,
                3
        )).thenReturn(1);

        when(matchingMapper.markProductTrading(
                PRODUCT_ID,
                SELLER_ID,
                0
        )).thenReturn(1);

        when(tradeMapper.insert(any(Trade.class)))
                .thenAnswer(invocation -> {

                    Trade trade = invocation.getArgument(0);

                    trade.setId(TRADE_ID);

                    return 1;
                });
    }

    private void givenDeclineUpdate() {

        when(matchingMapper.declineInvitation(
                RESERVATION_ID,
                ROUND_ID,
                BUYER_ID,
                NOW,
                0
        )).thenReturn(1);
    }

    private void givenExpirationUpdate() {

        when(matchingMapper.expireInvitation(
                RESERVATION_ID,
                ROUND_ID,
                NOW,
                0
        )).thenReturn(1);
    }

    private void givenRoundCancellation(
            String reason,
            int version
    ) {
        when(matchingMapper.cancelMatchingRound(
                ROUND_ID,
                reason,
                NOW,
                version
        )).thenReturn(1);
    }

    private void givenSingleCandidateAdvance(
            LocalDateTime nextDeadline
    ) {
        ProductReservation oldCandidate = reservation(
                NEXT_RESERVATION_ID,
                NEXT_BUYER_ID,
                ReservationStatus.ACTIVE,
                2,
                0
        );

        ProductReservation newCandidate = reservation(
                NEXT_RESERVATION_ID,
                NEXT_BUYER_ID,
                ReservationStatus.ACTIVE,
                1,
                2
        );

        when(matchingMapper.findMatchingQueueForUpdate(
                ROUND_ID
        )).thenReturn(
                List.of(oldCandidate),
                List.of(newCandidate)
        );

        when(matchingMapper.clearMatchingQueuePositions(
                ROUND_ID
        )).thenReturn(1);

        when(matchingMapper.updateMatchingQueuePosition(
                NEXT_RESERVATION_ID,
                ROUND_ID,
                1
        )).thenReturn(1);

        when(matchingMapper.advanceMatchingQueueVersion(
                ROUND_ID,
                3
        )).thenReturn(1);

        when(reservationMapper.invite(
                NEXT_RESERVATION_ID,
                ROUND_ID,
                NOW,
                nextDeadline,
                2
        )).thenReturn(1);
    }

    private TradeDecisionResponse accept() {

        return service.acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );
    }

    private TradeDecisionResponse decline() {

        return service.declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );
    }

    // =================================================
    // 1. 接受交易邀请
    // =================================================

    @Test
    void acceptingInvitationCreatesFormalTrade() {

        givenResponseContext();
        givenAcceptanceUpdates();

        TradeDecisionResponse response = accept();

        assertEquals(
                ReservationStatus.ACCEPTED,
                response.reservationStatus()
        );

        assertEquals(
                ReservationRoundStatus.COMPLETED,
                response.roundStatus()
        );

        assertEquals(TRADE_ID, response.tradeId());

        assertEquals(
                NOW.plusHours(72),
                response.fulfillmentDeadline()
        );

        assertNull(response.nextInvitedReservationId());

        ArgumentCaptor<Trade> captor =
                ArgumentCaptor.forClass(Trade.class);

        verify(tradeMapper).insert(captor.capture());

        Trade trade = captor.getValue();

        assertEquals(PRODUCT_ID, trade.getProductId());
        assertEquals(ROUND_ID, trade.getRoundId());

        assertEquals(
                RESERVATION_ID,
                trade.getReservationId()
        );

        assertEquals(SELLER_ID, trade.getSellerId());
        assertEquals(BUYER_ID, trade.getBuyerId());

        assertEquals(
                new BigDecimal("120.00"),
                trade.getPrice()
        );

        assertEquals(
                TradeStatus.IN_PROGRESS,
                trade.getStatus()
        );

        assertEquals(
                NOW.plusHours(72),
                trade.getFulfillmentDeadline()
        );

        assertEquals(NOW, trade.getCreatedAt());
        assertEquals(0, trade.getVersion());
    }

    @Test
    void acceptanceUpdatesDatabaseInCorrectOrder() {

        givenResponseContext();
        givenAcceptanceUpdates();

        accept();

        var order = inOrder(
                matchingMapper,
                reservationMapper,
                tradeMapper
        );

        order.verify(matchingMapper).acceptInvitation(
                RESERVATION_ID,
                ROUND_ID,
                BUYER_ID,
                NOW,
                0
        );

        order.verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        ROUND_ID,
                        "MATCH_ACCEPTED",
                        NOW
                );

        order.verify(matchingMapper)
                .completeMatchingRound(
                        ROUND_ID,
                        NOW,
                        3
                );

        order.verify(matchingMapper).markProductTrading(
                PRODUCT_ID,
                SELLER_ID,
                0
        );

        order.verify(tradeMapper).insert(any(Trade.class));
    }

    @Test
    void acceptanceLocksAccountsInAscendingIdOrder() {

        givenResponseContext();
        givenAcceptanceUpdates();

        accept();

        var order = inOrder(
                userMapper,
                productMapper,
                roundMapper,
                reservationMapper
        );

        order.verify(productMapper).findById(PRODUCT_ID);

        order.verify(userMapper)
                .findByIdForUpdate(SELLER_ID);

        order.verify(userMapper)
                .findByIdForUpdate(BUYER_ID);

        order.verify(productMapper)
                .findByIdForUpdate(PRODUCT_ID);

        order.verify(roundMapper)
                .findActiveByProductIdForUpdate(
                        PRODUCT_ID
                );

        order.verify(reservationMapper)
                .findByRoundAndBuyerForUpdate(
                        ROUND_ID,
                        BUYER_ID
                );
    }

    @Test
    void failedTradeInsertThrowsException() {

        givenResponseContext();
        givenAcceptanceUpdates();

        when(tradeMapper.insert(any(Trade.class)))
                .thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                this::accept
        );
    }

    @Test
    void missingGeneratedTradeIdThrowsException() {

        givenResponseContext();
        givenAcceptanceUpdates();

        when(tradeMapper.insert(any(Trade.class)))
                .thenReturn(1);

        assertThrows(
                IllegalStateException.class,
                this::accept
        );
    }

    @Test
    void failedAcceptanceUpdateStopsLaterOperations() {

        givenResponseContext();

        when(matchingMapper.acceptInvitation(
                RESERVATION_ID,
                ROUND_ID,
                BUYER_ID,
                NOW,
                0
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verify(reservationMapper, never())
                .cancelAllActiveByRoundId(
                        anyLong(),
                        anyString(),
                        any(LocalDateTime.class)
                );

        verifyNoInteractions(tradeMapper);
    }

    @Test
    void failedProductUpdatePreventsTradeCreation() {

        givenResponseContext();
        givenAcceptanceUpdates();

        when(matchingMapper.markProductTrading(
                PRODUCT_ID,
                SELLER_ID,
                0
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verifyNoInteractions(tradeMapper);
    }

    // =================================================
    // 2. 拒绝邀请与自动候补递补
    // =================================================

    @Test
    void declineInvitesNextCandidate() {

        givenResponseContext();
        givenDeclineUpdate();

        givenSingleCandidateAdvance(
                NOW.plusMinutes(15)
        );

        TradeDecisionResponse response = decline();

        assertEquals(
                ReservationStatus.DECLINED,
                response.reservationStatus()
        );

        assertEquals(
                ReservationRoundStatus.MATCHING,
                response.roundStatus()
        );

        assertEquals(
                NEXT_RESERVATION_ID,
                response.nextInvitedReservationId()
        );

        assertEquals(
                NOW.plusMinutes(15),
                response.nextInvitationDeadline()
        );

        assertNull(response.tradeId());

        assertEquals(2, round.getDrawVersion());
        assertEquals(4, round.getVersion());

        verifyNoInteractions(tradeMapper);
    }

    @Test
    void nextInvitationCannotExceedMatchingDeadline() {

        givenResponseContext();
        givenDeclineUpdate();

        round.setMatchingDeadline(
                NOW.plusMinutes(5)
        );

        givenSingleCandidateAdvance(
                NOW.plusMinutes(5)
        );

        TradeDecisionResponse response = decline();

        assertEquals(
                NOW.plusMinutes(5),
                response.nextInvitationDeadline()
        );

        assertEquals(
                NOW.plusMinutes(5),
                response.matchingDeadline()
        );
    }

    @Test
    void decliningLastCandidateClosesRound() {

        givenResponseContext();
        givenDeclineUpdate();

        when(matchingMapper.findMatchingQueueForUpdate(
                ROUND_ID
        )).thenReturn(List.of());

        givenRoundCancellation(
                "NO_CANDIDATES",
                3
        );

        TradeDecisionResponse response = decline();

        assertEquals(
                ReservationRoundStatus.CANCELLED,
                response.roundStatus()
        );

        assertNull(response.nextInvitedReservationId());
        assertNull(response.tradeId());

        verify(matchingMapper).cancelMatchingRound(
                ROUND_ID,
                "NO_CANDIDATES",
                NOW,
                3
        );

        verifyNoInteractions(tradeMapper);
    }

    @Test
    void declineStopsWhenQueueCompactionFails() {

        givenResponseContext();
        givenDeclineUpdate();

        givenSingleCandidateAdvance(
                NOW.plusMinutes(15)
        );

        when(matchingMapper.clearMatchingQueuePositions(
                ROUND_ID
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                this::decline
        );

        verify(reservationMapper, never()).invite(
                anyLong(),
                anyLong(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt()
        );
    }

    // =================================================
    // 3. 用户权限及资源关联校验
    // =================================================

    @Test
    void bannedBuyerCannotAccept() {

        givenResponseContext();

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(account(BUYER_ID, "BANNED"));

        assertThrows(
                AccessDeniedException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void bannedSellerPreventsAcceptance() {

        givenResponseContext();

        when(userMapper.findByIdForUpdate(SELLER_ID))
                .thenReturn(account(SELLER_ID, "BANNED"));

        assertThrows(
                AccessDeniedException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void unverifiedBuyerCannotAccept() {

        givenResponseContext();

        User buyer = account(BUYER_ID, "ACTIVE");

        buyer.setEmailVerified(false);

        when(userMapper.findByIdForUpdate(BUYER_ID))
                .thenReturn(buyer);

        assertThrows(
                AccessDeniedException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void missingProductThrowsNotFound() {

        when(productMapper.findById(PRODUCT_ID))
                .thenReturn(null);

        assertThrows(
                ProductNotFoundException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void buyerCannotRespondToAnotherReservation() {

        givenResponseContext();

        assertThrows(
                AccessDeniedException.class,
                () -> service.acceptInvitation(
                        PRODUCT_ID,
                        ROUND_ID,
                        999L,
                        BUYER_ID
                )
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void staleRoundCannotBeAccepted() {

        givenResponseContext();

        assertThrows(
                ProductConflictException.class,
                () -> service.acceptInvitation(
                        PRODUCT_ID,
                        999L,
                        RESERVATION_ID,
                        BUYER_ID
                )
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void ordinaryCandidateCannotAccept() {

        givenResponseContext();

        invitation.setStatus(ReservationStatus.ACTIVE);

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void acceptedInvitationCannotBeAcceptedAgain() {

        givenResponseContext();

        invitation.setStatus(
                ReservationStatus.ACCEPTED
        );

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void tradingProductCannotAcceptAnotherInvitation() {

        givenResponseContext();

        product.setStatus("TRADING");

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    // =================================================
    // 4. 截止时间边界
    // =================================================

    @Test
    void invitationAtExactDeadlineCannotBeAccepted() {

        givenResponseContext();

        invitation.setInvitationDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void expiredInvitationCannotBeDeclined() {

        givenResponseContext();

        invitation.setInvitationDeadline(
                NOW.minusSeconds(1)
        );

        assertThrows(
                ProductConflictException.class,
                this::decline
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    @Test
    void matchingDeadlinePreventsAcceptance() {

        givenResponseContext();

        round.setMatchingDeadline(NOW);

        assertThrows(
                ProductConflictException.class,
                this::accept
        );

        verifyNoInteractions(matchingMapper, tradeMapper);
    }

    // =================================================
    // 5. Scheduler 超时业务逻辑
    // =================================================

    @Test
    void sellerTimeoutCancelsOpenRound() {

        givenExpirationContext();

        round.setStatus(ReservationRoundStatus.OPEN);

        round.setSellerResponseDeadline(NOW);

        when(roundMapper.cancel(
                ROUND_ID,
                "SELLER_TIMEOUT",
                NOW,
                3
        )).thenReturn(1);

        service.processExpiredRound(ROUND_ID);

        verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        ROUND_ID,
                        "SELLER_TIMEOUT",
                        NOW
                );

        verify(roundMapper).cancel(
                ROUND_ID,
                "SELLER_TIMEOUT",
                NOW,
                3
        );

        verifyNoInteractions(tradeMapper);
    }

    @Test
    void buyerTimeoutInvitesNextCandidate() {

        givenExpirationContext();

        invitation.setInvitationDeadline(NOW);

        givenExpirationUpdate();

        givenSingleCandidateAdvance(
                NOW.plusMinutes(15)
        );

        service.processExpiredRound(ROUND_ID);

        verify(matchingMapper).expireInvitation(
                RESERVATION_ID,
                ROUND_ID,
                NOW,
                0
        );

        verify(reservationMapper).invite(
                NEXT_RESERVATION_ID,
                ROUND_ID,
                NOW,
                NOW.plusMinutes(15),
                2
        );

        assertEquals(2, round.getDrawVersion());
    }

    @Test
    void lastCandidateTimeoutClosesRound() {

        givenExpirationContext();

        invitation.setInvitationDeadline(NOW);

        givenExpirationUpdate();

        when(matchingMapper.findMatchingQueueForUpdate(
                ROUND_ID
        )).thenReturn(List.of());

        givenRoundCancellation(
                "NO_CANDIDATES",
                3
        );

        service.processExpiredRound(ROUND_ID);

        verify(matchingMapper).cancelMatchingRound(
                ROUND_ID,
                "NO_CANDIDATES",
                NOW,
                3
        );

        verifyNoInteractions(tradeMapper);
    }

    @Test
    void matchingTimeoutDoesNotAdvanceQueue() {

        givenExpirationContext();

        round.setMatchingDeadline(NOW);

        invitation.setInvitationDeadline(NOW);

        givenExpirationUpdate();

        givenRoundCancellation(
                "MATCHING_TIMEOUT",
                3
        );

        service.processExpiredRound(ROUND_ID);

        verify(matchingMapper).expireInvitation(
                RESERVATION_ID,
                ROUND_ID,
                NOW,
                0
        );

        verify(matchingMapper).cancelMatchingRound(
                ROUND_ID,
                "MATCHING_TIMEOUT",
                NOW,
                3
        );

        verify(matchingMapper, never())
                .findMatchingQueueForUpdate(anyLong());

        verify(reservationMapper, never()).invite(
                anyLong(),
                anyLong(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt()
        );
    }

    @Test
    void unexpiredInvitationRemainsUnchanged() {

        givenExpirationContext();

        service.processExpiredRound(ROUND_ID);

        verify(matchingMapper, never()).expireInvitation(
                anyLong(),
                anyLong(),
                any(LocalDateTime.class),
                anyInt()
        );

        verify(matchingMapper, never())
                .cancelMatchingRound(
                        anyLong(),
                        anyString(),
                        any(LocalDateTime.class),
                        anyInt()
                );

        verifyNoInteractions(reservationMapper, tradeMapper);
    }

    @Test
    void completedRoundNeedsNoTimeoutProcessing() {

        givenExpirationContext();

        round.setStatus(
                ReservationRoundStatus.COMPLETED
        );

        service.processExpiredRound(ROUND_ID);

        verifyNoInteractions(
                matchingMapper,
                reservationMapper,
                tradeMapper
        );
    }

    // =================================================
    // 6. 管理员治理
    // =================================================

    @Test
    void governanceCanCancelEntireMatchingRound() {

        givenRoundCancellation(
                "ADMIN_OFF_SHELF",
                3
        );

        service.cancelMatchingForGovernance(
                round,
                "ADMIN_OFF_SHELF",
                NOW
        );

        verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        ROUND_ID,
                        "ADMIN_OFF_SHELF",
                        NOW
                );

        verify(matchingMapper).cancelMatchingRound(
                ROUND_ID,
                "ADMIN_OFF_SHELF",
                NOW,
                3
        );
    }

    @Test
    void banningInvitedBuyerAdvancesQueue() {

        when(reservationMapper.findByRoundAndBuyerForUpdate(
                ROUND_ID,
                BUYER_ID
        )).thenReturn(invitation);

        when(matchingMapper.cancelMatchingReservation(
                RESERVATION_ID,
                ROUND_ID,
                "BUYER_BANNED",
                NOW,
                0
        )).thenReturn(1);

        givenSingleCandidateAdvance(
                NOW.plusMinutes(15)
        );

        service.cancelMatchingBuyer(
                round,
                BUYER_ID
        );

        verify(reservationMapper).invite(
                NEXT_RESERVATION_ID,
                ROUND_ID,
                NOW,
                NOW.plusMinutes(15),
                2
        );

        assertEquals(2, round.getDrawVersion());
    }

    @Test
    void banningOrdinaryCandidatePreservesCurrentInvitation() {

        ProductReservation bannedCandidate = reservation(
                NEXT_RESERVATION_ID,
                NEXT_BUYER_ID,
                ReservationStatus.ACTIVE,
                2,
                0
        );

        ProductReservation thirdCandidate = reservation(
                202L,
                7L,
                ReservationStatus.ACTIVE,
                3,
                0
        );

        when(reservationMapper.findByRoundAndBuyerForUpdate(
                ROUND_ID,
                NEXT_BUYER_ID
        )).thenReturn(bannedCandidate);

        when(matchingMapper.cancelMatchingReservation(
                NEXT_RESERVATION_ID,
                ROUND_ID,
                "BUYER_BANNED",
                NOW,
                0
        )).thenReturn(1);

        when(matchingMapper.findMatchingQueueForUpdate(
                ROUND_ID
        )).thenReturn(
                List.of(invitation, thirdCandidate)
        );

        when(matchingMapper.clearMatchingQueuePositions(
                ROUND_ID
        )).thenReturn(2);

        when(matchingMapper.updateMatchingQueuePosition(
                RESERVATION_ID,
                ROUND_ID,
                1
        )).thenReturn(1);

        when(matchingMapper.updateMatchingQueuePosition(
                202L,
                ROUND_ID,
                2
        )).thenReturn(1);

        when(matchingMapper.advanceMatchingQueueVersion(
                ROUND_ID,
                3
        )).thenReturn(1);

        service.cancelMatchingBuyer(
                round,
                NEXT_BUYER_ID
        );

        verify(matchingMapper).updateMatchingQueuePosition(
                RESERVATION_ID,
                ROUND_ID,
                1
        );

        verify(matchingMapper).updateMatchingQueuePosition(
                202L,
                ROUND_ID,
                2
        );

        verify(reservationMapper, never()).invite(
                anyLong(),
                anyLong(),
                any(LocalDateTime.class),
                any(LocalDateTime.class),
                anyInt()
        );

        assertEquals(2, round.getDrawVersion());
        assertEquals(4, round.getVersion());

        assertEquals(
                NOW.plusMinutes(10),
                invitation.getInvitationDeadline()
        );
    }

    @Test
    void banningLastInvitedBuyerClosesRound() {

        when(reservationMapper.findByRoundAndBuyerForUpdate(
                ROUND_ID,
                BUYER_ID
        )).thenReturn(invitation);

        when(matchingMapper.cancelMatchingReservation(
                RESERVATION_ID,
                ROUND_ID,
                "BUYER_BANNED",
                NOW,
                0
        )).thenReturn(1);

        when(matchingMapper.findMatchingQueueForUpdate(
                ROUND_ID
        )).thenReturn(List.of());

        givenRoundCancellation(
                "NO_CANDIDATES",
                3
        );

        service.cancelMatchingBuyer(
                round,
                BUYER_ID
        );

        verify(matchingMapper).cancelMatchingRound(
                ROUND_ID,
                "NO_CANDIDATES",
                NOW,
                3
        );
    }
}