package com.campustrade.service;

import com.campustrade.mapper.TradeMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Component
@ConditionalOnProperty(
        prefix = "campustrade.reservation.scheduler",
        name = "enabled",
        havingValue = "true"
)
public class TradeExpirationScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(
                    TradeExpirationScheduler.class
            );

    private static final int BATCH_SIZE = 100;

    private final TradeMapper tradeMapper;

    private final TradeExpirationService expirationService;

    private final Clock clock;

    public TradeExpirationScheduler(
            TradeMapper tradeMapper,
            TradeExpirationService expirationService,
            Clock clock
    ) {
        this.tradeMapper = tradeMapper;
        this.expirationService = expirationService;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString =
                    "${campustrade.trade.scheduler.interval-ms:5000}",
            initialDelayString =
                    "${campustrade.reservation.scheduler.initial-delay-ms:5000}"
    )
    public void scan() {

        LocalDateTime now =
                LocalDateTime.now(clock)
                        .truncatedTo(ChronoUnit.MILLIS);

        List<Long> tradeIds;

        try {

            tradeIds =
                    tradeMapper.findExpiredTradeIds(
                            now,
                            BATCH_SIZE
                    );

        } catch (RuntimeException ex) {

            log.error(
                    "正式交易超时任务扫描失败",
                    ex
            );

            return;
        }

        for (Long tradeId : tradeIds) {

            try {

                boolean cancelled =
                        expirationService.processExpiredTrade(
                                tradeId
                        );

                if (cancelled) {

                    log.info(
                            "正式交易超时取消成功，tradeId={}",
                            tradeId
                    );
                }

            } catch (RuntimeException ex) {

                log.error(
                        "正式交易超时处理失败，tradeId={}",
                        tradeId,
                        ex
                );
            }
        }
    }
}