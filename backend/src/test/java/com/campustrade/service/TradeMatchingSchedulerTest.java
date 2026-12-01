package com.campustrade.service;

import com.campustrade.mapper.TradeMatchingMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TradeMatchingSchedulerTest {

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 1, 15, 0);

    private TradeMatchingMapper matchingMapper;

    private TradeResponseService responseService;

    private TradeMatchingScheduler scheduler;

    @BeforeEach
    void setUp() {

        matchingMapper =
                mock(TradeMatchingMapper.class);

        responseService =
                mock(TradeResponseService.class);

        Clock clock = Clock.fixed(
                Instant.parse("2026-12-01T07:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        scheduler = new TradeMatchingScheduler(
                matchingMapper,
                responseService,
                clock
        );
    }

    private void givenExpiredRounds(
            List<Long> matchingRounds,
            List<Long> buyerRounds,
            List<Long> sellerRounds
    ) {
        when(matchingMapper.findMatchingExpiredRoundIds(
                NOW,
                100
        )).thenReturn(matchingRounds);

        when(matchingMapper.findBuyerExpiredRoundIds(
                NOW,
                100
        )).thenReturn(buyerRounds);

        when(matchingMapper.findSellerExpiredRoundIds(
                NOW,
                100
        )).thenReturn(sellerRounds);
    }

    // =================================================
    // 1. 正常扫描
    // =================================================

    @Test
    void noExpiredRoundsRequireNoProcessing() {

        givenExpiredRounds(
                List.of(),
                List.of(),
                List.of()
        );

        scheduler.scan();

        verify(matchingMapper)
                .findMatchingExpiredRoundIds(
                        NOW,
                        100
                );

        verify(matchingMapper)
                .findBuyerExpiredRoundIds(
                        NOW,
                        100
                );

        verify(matchingMapper)
                .findSellerExpiredRoundIds(
                        NOW,
                        100
                );

        verifyNoInteractions(responseService);
    }

    @Test
    void schedulerProcessesAllExpiredRounds() {

        givenExpiredRounds(
                List.of(101L),
                List.of(102L),
                List.of(103L)
        );

        scheduler.scan();

        verify(responseService).processExpiredRound(101L);

        verify(responseService).processExpiredRound(102L);

        verify(responseService).processExpiredRound(103L);

        verifyNoMoreInteractions(responseService);
    }

    // =================================================
    // 2. 去重及处理顺序
    // =================================================

    @Test
    void duplicateRoundIdsAreProcessedOnlyOnce() {

        givenExpiredRounds(
                List.of(101L, 102L),
                List.of(102L, 103L),
                List.of(104L)
        );

        scheduler.scan();

        verify(responseService, times(1))
                .processExpiredRound(101L);

        verify(responseService, times(1))
                .processExpiredRound(102L);

        verify(responseService, times(1))
                .processExpiredRound(103L);

        verify(responseService, times(1))
                .processExpiredRound(104L);

        verifyNoMoreInteractions(responseService);
    }

    @Test
    void schedulerPreservesProcessingPriority() {

        givenExpiredRounds(
                List.of(101L, 102L),
                List.of(102L, 103L),
                List.of(104L)
        );

        scheduler.scan();

        var order = inOrder(responseService);

        order.verify(responseService)
                .processExpiredRound(101L);

        order.verify(responseService)
                .processExpiredRound(102L);

        order.verify(responseService)
                .processExpiredRound(103L);

        order.verify(responseService)
                .processExpiredRound(104L);
    }

    // =================================================
    // 3. 异常隔离
    // =================================================

    @Test
    void failingRoundDoesNotPreventOtherRounds() {

        givenExpiredRounds(
                List.of(101L),
                List.of(102L),
                List.of(103L)
        );

        doThrow(
                new IllegalStateException(
                        "模拟轮次处理失败"
                )
        ).when(responseService)
                .processExpiredRound(101L);

        assertDoesNotThrow(scheduler::scan);

        verify(responseService)
                .processExpiredRound(101L);

        verify(responseService)
                .processExpiredRound(102L);

        verify(responseService)
                .processExpiredRound(103L);
    }

    @Test
    void scanningFailureDoesNotEscapeScheduler() {

        when(matchingMapper.findMatchingExpiredRoundIds(
                NOW,
                100
        )).thenThrow(
                new IllegalStateException(
                        "模拟数据库查询失败"
                )
        );

        assertDoesNotThrow(scheduler::scan);

        verifyNoInteractions(responseService);
    }

    @Test
    void laterScanFailureDoesNotProcessPartialResults() {

        when(matchingMapper.findMatchingExpiredRoundIds(
                NOW,
                100
        )).thenReturn(List.of(101L));

        when(matchingMapper.findBuyerExpiredRoundIds(
                NOW,
                100
        )).thenThrow(
                new IllegalStateException(
                        "模拟买家超时扫描失败"
                )
        );

        assertDoesNotThrow(scheduler::scan);

        verifyNoInteractions(responseService);

        verify(matchingMapper, never())
                .findSellerExpiredRoundIds(
                        any(LocalDateTime.class),
                        anyInt()
                );
    }
}