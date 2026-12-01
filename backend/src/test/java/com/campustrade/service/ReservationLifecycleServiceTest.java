package com.campustrade.service;

import com.campustrade.exception.ProductConflictException;
import com.campustrade.mapper.ProductReservationMapper;
import com.campustrade.mapper.ReservationRoundMapper;
import com.campustrade.model.ProductReservation;
import com.campustrade.model.ReservationRound;
import com.campustrade.model.ReservationRoundStatus;
import com.campustrade.model.ReservationStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReservationLifecycleServiceTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long ROUND_ID = 100L;
    private static final Long SELLER_ID = 2L;
    private static final Long BUYER_ID = 5L;
    private static final Long RESERVATION_ID = 200L;

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 11, 27, 14, 0);

    private ReservationRoundMapper roundMapper;
    private ProductReservationMapper reservationMapper;
    private JdbcTemplate jdbcTemplate;
    private ReservationDrawService drawService;
    private TradeResponseService tradeResponseService;

    private ReservationLifecycleService service;

    @BeforeEach
    void setUp() {
        roundMapper = mock(
                ReservationRoundMapper.class
        );

        reservationMapper = mock(
                ProductReservationMapper.class
        );

        jdbcTemplate = mock(JdbcTemplate.class);

        drawService = mock(
                ReservationDrawService.class
        );

        tradeResponseService = mock(
                TradeResponseService.class
        );

        Clock clock = Clock.fixed(
                Instant.parse("2026-11-27T06:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        service = new ReservationLifecycleService(
                roundMapper,
                reservationMapper,
                jdbcTemplate,
                clock,
                drawService,
                tradeResponseService
        );
    }

    private ReservationRound round(
            Long id,
            Long productId,
            ReservationRoundStatus status
    ) {
        ReservationRound round =
                new ReservationRound();

        round.setId(id);
        round.setProductId(productId);
        round.setStatus(status);
        round.setVersion(0);
        round.setDrawVersion(0);

        LocalDateTime firstTime =
                NOW.minusSeconds(30);

        round.setFirstReservedAt(firstTime);

        round.setPriorityEndsAt(
                firstTime.plusMinutes(1)
        );

        round.setCoolingEndsAt(
                firstTime.plusMinutes(30)
        );

        round.setSellerResponseDeadline(
                firstTime.plusMinutes(60)
        );

        return round;
    }

    private void givenBuyerRoundIds(
            List<Long> roundIds
    ) {
        when(jdbcTemplate.query(
                contains("SELECT rr.id"),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Long>>any(),
                eq(BUYER_ID)
        )).thenReturn(roundIds);
    }

    private ProductReservation givenBuyerReservation(
            Long roundId,
            ReservationStatus status
    ) {
        ProductReservation reservation =
                new ProductReservation();

        reservation.setId(RESERVATION_ID);
        reservation.setRoundId(roundId);
        reservation.setBuyerId(BUYER_ID);
        reservation.setStatus(status);
        reservation.setReservationOrder(1);
        reservation.setQueuePosition(1);
        reservation.setVersion(0);

        when(reservationMapper
                .findByRoundAndBuyerForUpdate(
                        roundId,
                        BUYER_ID
                )).thenReturn(reservation);

        return reservation;
    }

    private void givenBuyerCancellation(
            Long roundId,
            int affectedRows
    ) {
        when(jdbcTemplate.update(
                contains("UPDATE product_reservations"),
                eq(NOW),
                eq(roundId),
                eq(BUYER_ID)
        )).thenReturn(affectedRows);
    }

    private ReservationRound givenBuyerRound(
            ReservationRoundStatus status
    ) {
        givenBuyerRoundIds(
                List.of(ROUND_ID)
        );

        ReservationRound round = round(
                ROUND_ID,
                PRODUCT_ID,
                status
        );

        when(roundMapper.findByIdForUpdate(
                ROUND_ID
        )).thenReturn(round);

        givenBuyerReservation(
                ROUND_ID,
                ReservationStatus.ACTIVE
        );

        return round;
    }

    // =================================================
    // 卖家主动下架
    // =================================================

    @Test
    void productWithoutActiveRoundCanOffShelf() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(null);

        assertDoesNotThrow(
                () -> service.requireNoActiveRound(
                        PRODUCT_ID
                )
        );

        verifyNoInteractions(
                reservationMapper,
                drawService,
                tradeResponseService
        );
    }

    @Test
    void productWithOpenRoundCannotOffShelf() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(
                round(
                        ROUND_ID,
                        PRODUCT_ID,
                        ReservationRoundStatus.OPEN
                )
        );

        assertThrows(
                ProductConflictException.class,
                () -> service.requireNoActiveRound(
                        PRODUCT_ID
                )
        );
    }

    @Test
    void productWithFrozenRoundCannotOffShelf() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(
                round(
                        ROUND_ID,
                        PRODUCT_ID,
                        ReservationRoundStatus.FROZEN
                )
        );

        assertThrows(
                ProductConflictException.class,
                () -> service.requireNoActiveRound(
                        PRODUCT_ID
                )
        );
    }

    // =================================================
    // 管理员强制下架
    // =================================================

    @Test
    void cancellingProductWithoutRoundDoesNothing() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(null);

        service.cancelProductReservations(
                PRODUCT_ID,
                "ADMIN_OFF_SHELF"
        );

        verifyNoInteractions(
                reservationMapper,
                drawService,
                tradeResponseService
        );

        verify(roundMapper, never()).cancel(
                anyLong(),
                anyString(),
                any(LocalDateTime.class),
                anyInt()
        );
    }

    @Test
    void adminOffShelfCancelsReservationsAndRound() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(
                round(
                        ROUND_ID,
                        PRODUCT_ID,
                        ReservationRoundStatus.OPEN
                )
        );

        when(roundMapper.cancel(
                ROUND_ID,
                "ADMIN_OFF_SHELF",
                NOW,
                0
        )).thenReturn(1);

        service.cancelProductReservations(
                PRODUCT_ID,
                "ADMIN_OFF_SHELF"
        );

        var order = inOrder(
                reservationMapper,
                roundMapper
        );

        order.verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        ROUND_ID,
                        "ADMIN_OFF_SHELF",
                        NOW
                );

        order.verify(roundMapper).cancel(
                ROUND_ID,
                "ADMIN_OFF_SHELF",
                NOW,
                0
        );

        verifyNoInteractions(
                drawService,
                tradeResponseService
        );
    }

    @Test
    void frozenRoundCanBeCancelledByAdmin() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(
                round(
                        ROUND_ID,
                        PRODUCT_ID,
                        ReservationRoundStatus.FROZEN
                )
        );

        when(roundMapper.cancel(
                ROUND_ID,
                "ADMIN_OFF_SHELF",
                NOW,
                0
        )).thenReturn(1);

        assertDoesNotThrow(
                () -> service.cancelProductReservations(
                        PRODUCT_ID,
                        "ADMIN_OFF_SHELF"
                )
        );

        verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        ROUND_ID,
                        "ADMIN_OFF_SHELF",
                        NOW
                );

        verifyNoInteractions(
                drawService,
                tradeResponseService
        );
    }

    @Test
    void roundVersionConflictThrowsException() {
        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(
                round(
                        ROUND_ID,
                        PRODUCT_ID,
                        ReservationRoundStatus.OPEN
                )
        );

        when(roundMapper.cancel(
                ROUND_ID,
                "ADMIN_OFF_SHELF",
                NOW,
                0
        )).thenReturn(0);

        assertThrows(
                ProductConflictException.class,
                () -> service.cancelProductReservations(
                        PRODUCT_ID,
                        "ADMIN_OFF_SHELF"
                )
        );

        verifyNoInteractions(
                drawService,
                tradeResponseService
        );
    }

    // =================================================
    // 封禁卖家
    // =================================================

    @Test
    void sellerBanCancelsAllProductRounds() {
        Long secondProductId = 11L;
        Long secondRoundId = 101L;

        when(jdbcTemplate.query(
                contains("FROM products"),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Long>>any(),
                eq(SELLER_ID)
        )).thenReturn(
                List.of(
                        PRODUCT_ID,
                        secondProductId
                )
        );

        ReservationRound firstRound = round(
                ROUND_ID,
                PRODUCT_ID,
                ReservationRoundStatus.OPEN
        );

        ReservationRound secondRound = round(
                secondRoundId,
                secondProductId,
                ReservationRoundStatus.FROZEN
        );

        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(firstRound);

        when(roundMapper.findActiveByProductIdForUpdate(
                secondProductId
        )).thenReturn(secondRound);

        when(roundMapper.cancel(
                ROUND_ID,
                "SELLER_BANNED",
                NOW,
                0
        )).thenReturn(1);

        when(roundMapper.cancel(
                secondRoundId,
                "SELLER_BANNED",
                NOW,
                0
        )).thenReturn(1);

        service.cancelSellerReservations(
                SELLER_ID
        );

        verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        ROUND_ID,
                        "SELLER_BANNED",
                        NOW
                );

        verify(reservationMapper)
                .cancelAllActiveByRoundId(
                        secondRoundId,
                        "SELLER_BANNED",
                        NOW
                );

        verify(roundMapper).cancel(
                ROUND_ID,
                "SELLER_BANNED",
                NOW,
                0
        );

        verify(roundMapper).cancel(
                secondRoundId,
                "SELLER_BANNED",
                NOW,
                0
        );

        verifyNoInteractions(
                drawService,
                tradeResponseService
        );
    }

    @Test
    void sellerWithoutProductsNeedsNoCancellation() {
        when(jdbcTemplate.query(
                contains("FROM products"),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Long>>any(),
                eq(SELLER_ID)
        )).thenReturn(List.of());

        service.cancelSellerReservations(SELLER_ID);

        verifyNoInteractions(
                roundMapper,
                reservationMapper,
                drawService,
                tradeResponseService
        );
    }

    // =================================================
    // 封禁买家：原有业务回归测试
    // =================================================

    @Test
    void buyerBanKeepsRoundWhenOtherBuyersRemain() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(2);

        service.cancelBuyerReservations(BUYER_ID);

        verify(jdbcTemplate).update(
                contains("UPDATE product_reservations"),
                eq(NOW),
                eq(ROUND_ID),
                eq(BUYER_ID)
        );

        verify(roundMapper, never()).cancel(
                anyLong(),
                anyString(),
                any(LocalDateTime.class),
                anyInt()
        );

        verify(reservationMapper, never())
                .cancelAllActiveByRoundId(
                        anyLong(),
                        anyString(),
                        any(LocalDateTime.class)
                );

        verify(drawService).compactQueue(round);

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void banningLastBuyerClosesRound() {
        givenBuyerRound(
                ReservationRoundStatus.FROZEN
        );

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(0);

        when(roundMapper.cancel(
                ROUND_ID,
                "NO_ACTIVE_BUYERS",
                NOW,
                0
        )).thenReturn(1);

        service.cancelBuyerReservations(BUYER_ID);

        verify(roundMapper).cancel(
                ROUND_ID,
                "NO_ACTIVE_BUYERS",
                NOW,
                0
        );

        verifyNoInteractions(
                drawService,
                tradeResponseService
        );
    }

    @Test
    void alreadyCancelledReservationNeedsNoUpdate() {
        givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        givenBuyerReservation(
                ROUND_ID,
                ReservationStatus.CANCELLED
        );

        service.cancelBuyerReservations(BUYER_ID);

        verify(jdbcTemplate, never()).update(
                contains("UPDATE product_reservations"),
                eq(NOW),
                eq(ROUND_ID),
                eq(BUYER_ID)
        );

        verify(reservationMapper, never())
                .countActiveByRoundId(anyLong());

        verify(roundMapper, never()).cancel(
                anyLong(),
                anyString(),
                any(LocalDateTime.class),
                anyInt()
        );

        verifyNoInteractions(
                drawService,
                tradeResponseService
        );
    }

    @Test
    void buyerWithoutReservationsNeedsNoCancellation() {
        givenBuyerRoundIds(List.of());

        service.cancelBuyerReservations(BUYER_ID);

        verifyNoInteractions(
                roundMapper,
                reservationMapper,
                drawService,
                tradeResponseService
        );
    }

    // =================================================
    // Day 28：匹配阶段管理员治理
    // =================================================

    @Test
    void matchingRoundDelegatesToTradeResponseService() {

        ReservationRound matchingRound = round(
                ROUND_ID,
                PRODUCT_ID,
                ReservationRoundStatus.MATCHING
        );

        when(roundMapper.findActiveByProductIdForUpdate(
                PRODUCT_ID
        )).thenReturn(matchingRound);

        service.cancelProductReservations(
                PRODUCT_ID,
                "ADMIN_OFF_SHELF"
        );

        verify(tradeResponseService)
                .cancelMatchingForGovernance(
                        matchingRound,
                        "ADMIN_OFF_SHELF",
                        NOW
                );

        verifyNoInteractions(
                reservationMapper,
                drawService
        );

        verify(roundMapper, never()).cancel(
                anyLong(),
                anyString(),
                any(LocalDateTime.class),
                anyInt()
        );
    }

    @Test
    void matchingBuyerBanDelegatesToTradeResponseService() {

        ReservationRound matchingRound = round(
                ROUND_ID,
                PRODUCT_ID,
                ReservationRoundStatus.MATCHING
        );

        givenBuyerRoundIds(
                List.of(ROUND_ID)
        );

        when(roundMapper.findByIdForUpdate(
                ROUND_ID
        )).thenReturn(matchingRound);

        service.cancelBuyerReservations(
                BUYER_ID
        );

        verify(tradeResponseService)
                .cancelMatchingBuyer(
                        matchingRound,
                        BUYER_ID
                );

        verifyNoInteractions(
                reservationMapper,
                drawService
        );
    }

    // =================================================
    // Day 26：抽签及候补队列治理回归测试
    // =================================================

    @Test
    void buyerBanDuringPriorityOnlyCompactsQueue() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(2);

        service.cancelBuyerReservations(BUYER_ID);

        verify(drawService).compactQueue(round);

        verify(drawService, never())
                .drawAfterPriority(any(), any());

        verify(drawService, never())
                .redrawAfterNewReservation(
                        any(),
                        anyLong(),
                        any()
                );
    }

    @Test
    void missedFirstDrawRunsBeforeBuyerBanCancellation() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        round.setPriorityEndsAt(
                NOW.minusMinutes(1)
        );

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(2);

        when(drawService.drawAfterPriority(
                round,
                NOW
        )).thenAnswer(invocation -> {
            round.setDrawVersion(1);
            round.setVersion(1);
            return true;
        });

        service.cancelBuyerReservations(BUYER_ID);

        var order = inOrder(
                reservationMapper,
                drawService,
                jdbcTemplate
        );

        order.verify(reservationMapper)
                .findByRoundAndBuyerForUpdate(
                        ROUND_ID,
                        BUYER_ID
                );

        order.verify(drawService)
                .drawAfterPriority(round, NOW);

        order.verify(jdbcTemplate).update(
                contains("UPDATE product_reservations"),
                eq(NOW),
                eq(ROUND_ID),
                eq(BUYER_ID)
        );

        order.verify(drawService)
                .compactQueue(round);

        assertEquals(
                1,
                round.getDrawVersion()
        );
    }

    @Test
    void buyerBanAfterDrawPreservesDrawVersion() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        round.setPriorityEndsAt(
                NOW.minusMinutes(5)
        );

        round.setDrawVersion(3);

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(2);

        service.cancelBuyerReservations(BUYER_ID);

        verify(drawService).compactQueue(round);

        verify(drawService, never())
                .drawAfterPriority(any(), any());

        verify(drawService, never())
                .redrawAfterNewReservation(
                        any(),
                        anyLong(),
                        any()
                );

        assertEquals(
                3,
                round.getDrawVersion()
        );
    }

    @Test
    void buyerBanCompactsFrozenQueue() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.FROZEN
        );

        round.setDrawVersion(2);

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(2);

        service.cancelBuyerReservations(BUYER_ID);

        verify(drawService).compactQueue(round);

        verify(drawService, never())
                .drawAfterPriority(any(), any());

        verify(drawService, never())
                .redrawAfterNewReservation(
                        any(),
                        anyLong(),
                        any()
                );

        assertEquals(
                2,
                round.getDrawVersion()
        );
    }

    @Test
    void failedFirstDrawPreventsBuyerCancellation() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        round.setPriorityEndsAt(
                NOW.minusMinutes(1)
        );

        when(drawService.drawAfterPriority(
                round,
                NOW
        )).thenReturn(false);

        assertThrows(
                ProductConflictException.class,
                () -> service.cancelBuyerReservations(
                        BUYER_ID
                )
        );

        verify(jdbcTemplate, never()).update(
                contains("UPDATE product_reservations"),
                eq(NOW),
                eq(ROUND_ID),
                eq(BUYER_ID)
        );

        verify(drawService, never())
                .compactQueue(any());
    }

    @Test
    void queueCompactionFailurePropagatesToCaller() {
        ReservationRound round = givenBuyerRound(
                ReservationRoundStatus.OPEN
        );

        round.setDrawVersion(1);

        givenBuyerCancellation(ROUND_ID, 1);

        when(reservationMapper.countActiveByRoundId(
                ROUND_ID
        )).thenReturn(2);

        doThrow(
                new ProductConflictException(
                        "候补队列更新失败"
                )
        ).when(drawService).compactQueue(round);

        assertThrows(
                ProductConflictException.class,
                () -> service.cancelBuyerReservations(
                        BUYER_ID
                )
        );

        verify(drawService).compactQueue(round);
    }
}