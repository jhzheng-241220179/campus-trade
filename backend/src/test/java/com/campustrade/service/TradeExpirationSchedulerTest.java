package com.campustrade.service;

import com.campustrade.mapper.TradeMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TradeExpirationSchedulerTest {

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 8, 16, 0);

    private TradeMapper tradeMapper;

    private TradeExpirationService expirationService;

    private TradeExpirationScheduler scheduler;

    @BeforeEach
    void setUp() {

        tradeMapper = mock(TradeMapper.class);

        expirationService =
                mock(TradeExpirationService.class);

        Clock clock = Clock.fixed(
                Instant.parse("2026-12-08T08:00:00Z"),
                ZoneId.of("Asia/Shanghai")
        );

        scheduler = new TradeExpirationScheduler(
                tradeMapper,
                expirationService,
                clock
        );
    }

    @Test
    void emptyScanDoesNotProcessTrades() {

        when(tradeMapper.findExpiredTradeIds(
                NOW,
                100
        )).thenReturn(List.of());

        scheduler.scan();

        verify(tradeMapper)
                .findExpiredTradeIds(
                        NOW,
                        100
                );

        verifyNoInteractions(expirationService);
    }

    @Test
    void schedulerProcessesAllReturnedTrades() {

        when(tradeMapper.findExpiredTradeIds(
                NOW,
                100
        )).thenReturn(
                List.of(101L, 102L, 103L)
        );

        when(expirationService.processExpiredTrade(
                anyLong()
        )).thenReturn(true);

        scheduler.scan();

        verify(expirationService)
                .processExpiredTrade(101L);

        verify(expirationService)
                .processExpiredTrade(102L);

        verify(expirationService)
                .processExpiredTrade(103L);

        verifyNoMoreInteractions(expirationService);
    }

    @Test
    void schedulerPreservesQueryOrder() {

        when(tradeMapper.findExpiredTradeIds(
                NOW,
                100
        )).thenReturn(
                List.of(105L, 101L, 103L)
        );

        scheduler.scan();

        InOrder order = inOrder(expirationService);

        order.verify(expirationService)
                .processExpiredTrade(105L);

        order.verify(expirationService)
                .processExpiredTrade(101L);

        order.verify(expirationService)
                .processExpiredTrade(103L);
    }

    @Test
    void skippedTradeDoesNotPreventOtherTrades() {

        when(tradeMapper.findExpiredTradeIds(
                NOW,
                100
        )).thenReturn(
                List.of(101L, 102L)
        );

        when(expirationService.processExpiredTrade(
                101L
        )).thenReturn(false);

        when(expirationService.processExpiredTrade(
                102L
        )).thenReturn(true);

        scheduler.scan();

        verify(expirationService)
                .processExpiredTrade(101L);

        verify(expirationService)
                .processExpiredTrade(102L);
    }

    @Test
    void failingTradeDoesNotPreventOtherTrades() {

        when(tradeMapper.findExpiredTradeIds(
                NOW,
                100
        )).thenReturn(
                List.of(101L, 102L, 103L)
        );

        when(expirationService.processExpiredTrade(
                101L
        )).thenThrow(
                new IllegalStateException(
                        "模拟单笔交易处理失败"
                )
        );

        assertDoesNotThrow(scheduler::scan);

        verify(expirationService)
                .processExpiredTrade(101L);

        verify(expirationService)
                .processExpiredTrade(102L);

        verify(expirationService)
                .processExpiredTrade(103L);
    }

    @Test
    void scanningFailureDoesNotEscapeScheduler() {

        when(tradeMapper.findExpiredTradeIds(
                NOW,
                100
        )).thenThrow(
                new IllegalStateException(
                        "模拟数据库扫描失败"
                )
        );

        assertDoesNotThrow(scheduler::scan);

        verifyNoInteractions(expirationService);
    }
}