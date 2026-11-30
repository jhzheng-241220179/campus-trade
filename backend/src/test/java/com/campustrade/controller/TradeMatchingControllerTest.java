
package com.campustrade.controller;

import com.campustrade.config.SecurityConfig;
import com.campustrade.dto.TradeMatchingResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.model.ReservationRoundStatus;
import com.campustrade.model.ReservationStatus;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeMatchingService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(TradeMatchingController.class)
@Import(SecurityConfig.class)
class TradeMatchingControllerTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long SELLER_ID = 2L;
    private static final Long BUYER_ID = 5L;
    private static final Long ROUND_ID = 100L;
    private static final Long RESERVATION_ID = 200L;

    private static final String EMAIL =
            "seller@example.com";

    private static final String PATH =
            "/api/products/10/matching";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TradeMatchingService tradeMatchingService;

    @MockitoBean
    private CurrentUserIdResolver currentUserIdResolver;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        when(jdbcTemplate.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Object>>any(),
                eq(EMAIL)
        )).thenAnswer(invocation -> {
            RowMapper<?> mapper = invocation.getArgument(1);

            ResultSet rs = mock(ResultSet.class);

            when(rs.getString("status")).thenReturn("ACTIVE");
            when(rs.getString("role")).thenReturn("USER");
            when(rs.getBoolean("email_verified")).thenReturn(true);

            return List.of(mapper.mapRow(rs, 0));
        });

        when(currentUserIdResolver.requireCurrentUserId(
                any(Authentication.class)
        )).thenReturn(SELLER_ID);
    }

    private TradeMatchingResponse response() {
        LocalDateTime now =
                LocalDateTime.of(2026, 11, 27, 14, 0);

        return new TradeMatchingResponse(
                PRODUCT_ID,
                ROUND_ID,
                ReservationRoundStatus.MATCHING,
                RESERVATION_ID,
                BUYER_ID,
                ReservationStatus.INVITED,
                1,
                now,
                now,
                now.plusMinutes(60),
                now,
                now.plusMinutes(15),
                now
        );
    }

    // 1. 未登录用户不能发出邀请。
    @Test
    void anonymousCannotStartMatching() throws Exception {
        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .with(csrf())
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(tradeMatchingService);
    }

    // 2. 发出邀请必须提供CSRF Token。
    @Test
    void matchingRequiresCsrf() throws Exception {
        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
        ).andExpect(status().isForbidden());

        verifyNoInteractions(tradeMatchingService);
    }

    // 3. 合法请求能够成功发出邀请。
    @Test
    void sellerCanStartMatching() throws Exception {
        when(tradeMatchingService.startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        )).thenReturn(response());

        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200))
        .andExpect(jsonPath("$.data.productId").value(10))
        .andExpect(jsonPath("$.data.roundId").value(100))
        .andExpect(jsonPath("$.data.roundStatus").value("MATCHING"))
        .andExpect(jsonPath("$.data.reservationId").value(200))
        .andExpect(jsonPath("$.data.buyerId").value(5))
        .andExpect(jsonPath("$.data.reservationStatus").value("INVITED"))
        .andExpect(jsonPath("$.data.queuePosition").value(1));

        verify(tradeMatchingService).startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        );
    }

    // 4. 非商品卖家返回403。
    @Test
    void nonOwnerReceivesForbidden() throws Exception {
        when(tradeMatchingService.startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        )).thenThrow(
                new AccessDeniedException("没有操作权限")
        );

        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isForbidden());
    }

    // 5. 商品不存在返回404。
    @Test
    void missingProductReceivesNotFound() throws Exception {
        when(tradeMatchingService.startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        )).thenThrow(
                new ProductNotFoundException(PRODUCT_ID)
        );

        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isNotFound());
    }

    // 6. 业务状态冲突返回409。
    @Test
    void matchingConflictReceivesConflict() throws Exception {
        when(tradeMatchingService.startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        )).thenThrow(
                new ProductConflictException("已经进入交易匹配阶段")
        );

        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isConflict());
    }

    // 7. 非法轮次ID返回400。
    @Test
    void invalidRoundIdReceivesBadRequest() throws Exception {
        mockMvc.perform(
                post(PATH)
                        .param("roundId", "0")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeMatchingService);
    }

    // 8. 非法商品ID返回400。
    @Test
    void invalidProductIdReceivesBadRequest() throws Exception {
        mockMvc.perform(
                post("/api/products/0/matching")
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeMatchingService);
    }

    // 9. 客户端不能通过额外参数伪造卖家身份。
    @Test
    void clientProvidedSellerIdIsIgnored() throws Exception {
        when(tradeMatchingService.startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        )).thenReturn(response());

        mockMvc.perform(
                post(PATH)
                        .param("roundId", "100")
                        .param("sellerId", "999")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isOk());

        verify(tradeMatchingService).startMatching(
                PRODUCT_ID,
                SELLER_ID,
                ROUND_ID
        );
    }
}
