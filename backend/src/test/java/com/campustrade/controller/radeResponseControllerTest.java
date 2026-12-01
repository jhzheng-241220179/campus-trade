package com.campustrade.controller;

import com.campustrade.config.SecurityConfig;
import com.campustrade.dto.TradeDecisionResponse;
import com.campustrade.exception.ProductConflictException;
import com.campustrade.exception.ProductNotFoundException;
import com.campustrade.model.ReservationRoundStatus;
import com.campustrade.model.ReservationStatus;
import com.campustrade.security.CurrentUserIdResolver;
import com.campustrade.service.TradeResponseService;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(TradeResponseController.class)
@Import(SecurityConfig.class)
class TradeResponseControllerTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long ROUND_ID = 100L;
    private static final Long RESERVATION_ID = 200L;
    private static final Long BUYER_ID = 5L;

    private static final Long TRADE_ID = 300L;
    private static final Long NEXT_RESERVATION_ID = 201L;

    private static final String EMAIL =
            "buyer@example.com";

    private static final String ACCEPT_PATH =
            "/api/products/10/matching/accept";

    private static final String DECLINE_PATH =
            "/api/products/10/matching/decline";

    private static final LocalDateTime NOW =
            LocalDateTime.of(2026, 12, 1, 15, 0);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TradeResponseService tradeResponseService;

    @MockitoBean
    private CurrentUserIdResolver currentUserIdResolver;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {

        // 模拟安全过滤器查询正常账户。
        when(jdbcTemplate.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<RowMapper<Object>>any(),
                eq(EMAIL)
        )).thenAnswer(invocation -> {

            RowMapper<?> mapper =
                    invocation.getArgument(1);

            ResultSet rs = mock(ResultSet.class);

            when(rs.getString("status"))
                    .thenReturn("ACTIVE");

            when(rs.getString("role"))
                    .thenReturn("USER");

            when(rs.getBoolean("email_verified"))
                    .thenReturn(true);

            return List.of(mapper.mapRow(rs, 0));
        });

        // 模拟当前登录用户身份。
        when(currentUserIdResolver.requireCurrentUserId(
                any(Authentication.class)
        )).thenReturn(BUYER_ID);
    }

    // =================================================
    // 辅助方法
    // =================================================

    private MockHttpServletRequestBuilder authenticatedPost(
            String path
    ) {
        return post(path)
                .param("roundId", "100")
                .param("reservationId", "200")
                .with(user(EMAIL).roles("USER"))
                .with(csrf());
    }

    private TradeDecisionResponse acceptedResponse() {

        return new TradeDecisionResponse(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                ReservationStatus.ACCEPTED,
                ReservationRoundStatus.COMPLETED,
                TRADE_ID,
                null,
                null,
                NOW.plusMinutes(45),
                NOW.plusHours(72),
                NOW
        );
    }

    private TradeDecisionResponse declinedResponse() {

        return new TradeDecisionResponse(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                ReservationStatus.DECLINED,
                ReservationRoundStatus.MATCHING,
                null,
                NEXT_RESERVATION_ID,
                NOW.plusMinutes(15),
                NOW.plusMinutes(45),
                null,
                NOW
        );
    }

    private TradeDecisionResponse closedResponse() {

        return new TradeDecisionResponse(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                ReservationStatus.DECLINED,
                ReservationRoundStatus.CANCELLED,
                null,
                null,
                null,
                NOW.plusMinutes(45),
                null,
                NOW
        );
    }

    // =================================================
    // 1. 登录身份与 CSRF 安全测试
    // =================================================

    @Test
    void anonymousCannotAcceptInvitation() throws Exception {

        mockMvc.perform(
                post(ACCEPT_PATH)
                        .param("roundId", "100")
                        .param("reservationId", "200")
                        .with(csrf())
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void anonymousCannotDeclineInvitation() throws Exception {

        mockMvc.perform(
                post(DECLINE_PATH)
                        .param("roundId", "100")
                        .param("reservationId", "200")
                        .with(csrf())
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void acceptingRequiresCsrf() throws Exception {

        mockMvc.perform(
                post(ACCEPT_PATH)
                        .param("roundId", "100")
                        .param("reservationId", "200")
                        .with(user(EMAIL).roles("USER"))
        ).andExpect(status().isForbidden());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void decliningRequiresCsrf() throws Exception {

        mockMvc.perform(
                post(DECLINE_PATH)
                        .param("roundId", "100")
                        .param("reservationId", "200")
                        .with(user(EMAIL).roles("USER"))
        ).andExpect(status().isForbidden());

        verifyNoInteractions(tradeResponseService);
    }

    // =================================================
    // 2. 正常业务响应测试
    // =================================================

    @Test
    void buyerCanAcceptInvitation() throws Exception {

        when(tradeResponseService.acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenReturn(acceptedResponse());

        mockMvc.perform(
                authenticatedPost(ACCEPT_PATH)
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200))
        .andExpect(jsonPath("$.data.productId").value(10))
        .andExpect(jsonPath("$.data.roundId").value(100))
        .andExpect(jsonPath("$.data.reservationId").value(200))
        .andExpect(jsonPath("$.data.reservationStatus")
                .value("ACCEPTED"))
        .andExpect(jsonPath("$.data.roundStatus")
                .value("COMPLETED"))
        .andExpect(jsonPath("$.data.tradeId").value(300))
        .andExpect(jsonPath("$.data.fulfillmentDeadline").exists());

        verify(tradeResponseService).acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );
    }

    @Test
    void buyerCanDeclineAndAdvanceQueue() throws Exception {

        when(tradeResponseService.declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenReturn(declinedResponse());

        mockMvc.perform(
                authenticatedPost(DECLINE_PATH)
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200))
        .andExpect(jsonPath("$.data.reservationStatus")
                .value("DECLINED"))
        .andExpect(jsonPath("$.data.roundStatus")
                .value("MATCHING"))
        .andExpect(jsonPath("$.data.nextInvitedReservationId")
                .value(201))
        .andExpect(jsonPath("$.data.nextInvitationDeadline")
                .exists())
        .andExpect(jsonPath("$.data.tradeId").doesNotExist());

        verify(tradeResponseService).declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );
    }

    @Test
    void lastBuyerDecliningCanCloseRound() throws Exception {

        when(tradeResponseService.declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenReturn(closedResponse());

        mockMvc.perform(
                authenticatedPost(DECLINE_PATH)
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200))
        .andExpect(jsonPath("$.data.reservationStatus")
                .value("DECLINED"))
        .andExpect(jsonPath("$.data.roundStatus")
                .value("CANCELLED"))
        .andExpect(jsonPath("$.data.tradeId").doesNotExist())
        .andExpect(jsonPath("$.data.nextInvitedReservationId")
                .doesNotExist());

        verify(tradeResponseService).declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );
    }

    // =================================================
    // 3. 客户端身份伪造测试
    // =================================================

    @Test
    void clientProvidedBuyerIdCannotOverrideSessionIdentity()
            throws Exception {

        when(tradeResponseService.acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenReturn(acceptedResponse());

        mockMvc.perform(
                authenticatedPost(ACCEPT_PATH)
                        .param("buyerId", "999")
        ).andExpect(status().isOk());

        verify(tradeResponseService).acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );

        verify(tradeResponseService, never())
                .acceptInvitation(
                        PRODUCT_ID,
                        ROUND_ID,
                        RESERVATION_ID,
                        999L
                );
    }

    @Test
    void declineAlsoUsesSessionIdentity() throws Exception {

        when(tradeResponseService.declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenReturn(declinedResponse());

        mockMvc.perform(
                authenticatedPost(DECLINE_PATH)
                        .param("buyerId", "999")
        ).andExpect(status().isOk());

        verify(tradeResponseService).declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        );
    }

    // =================================================
    // 4. 权限与业务异常测试
    // =================================================

    @Test
    void unauthorizedBuyerCannotAcceptInvitation()
            throws Exception {

        when(tradeResponseService.acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenThrow(
                new AccessDeniedException(
                        "无权响应当前交易邀请"
                )
        );

        mockMvc.perform(
                authenticatedPost(ACCEPT_PATH)
        ).andExpect(status().isForbidden());
    }

    @Test
    void unauthorizedBuyerCannotDeclineInvitation()
            throws Exception {

        when(tradeResponseService.declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenThrow(
                new AccessDeniedException(
                        "无权响应当前交易邀请"
                )
        );

        mockMvc.perform(
                authenticatedPost(DECLINE_PATH)
        ).andExpect(status().isForbidden());
    }

    @Test
    void missingProductReceivesNotFound() throws Exception {

        when(tradeResponseService.acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenThrow(
                new ProductNotFoundException(PRODUCT_ID)
        );

        mockMvc.perform(
                authenticatedPost(ACCEPT_PATH)
        ).andExpect(status().isNotFound());
    }

    @Test
    void expiredInvitationReceivesConflict() throws Exception {

        when(tradeResponseService.acceptInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenThrow(
                new ProductConflictException(
                        "当前交易邀请已超时"
                )
        );

        mockMvc.perform(
                authenticatedPost(ACCEPT_PATH)
        ).andExpect(status().isConflict());
    }

    @Test
    void staleRoundReceivesConflict() throws Exception {

        when(tradeResponseService.declineInvitation(
                PRODUCT_ID,
                ROUND_ID,
                RESERVATION_ID,
                BUYER_ID
        )).thenThrow(
                new ProductConflictException(
                        "预约轮次已发生变化"
                )
        );

        mockMvc.perform(
                authenticatedPost(DECLINE_PATH)
        ).andExpect(status().isConflict());
    }

    // =================================================
    // 5. 请求参数校验测试
    // =================================================

    @Test
    void invalidProductIdReceivesBadRequest()
            throws Exception {

        mockMvc.perform(
                authenticatedPost(
                        "/api/products/0/matching/accept"
                )
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void invalidRoundIdReceivesBadRequest()
            throws Exception {

        mockMvc.perform(
                post(ACCEPT_PATH)
                        .param("roundId", "0")
                        .param("reservationId", "200")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void invalidReservationIdReceivesBadRequest()
            throws Exception {

        mockMvc.perform(
                post(DECLINE_PATH)
                        .param("roundId", "100")
                        .param("reservationId", "-1")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void missingRoundIdReceivesBadRequest()
            throws Exception {

        mockMvc.perform(
                post(ACCEPT_PATH)
                        .param("reservationId", "200")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeResponseService);
    }

    @Test
    void missingReservationIdReceivesBadRequest()
            throws Exception {

        mockMvc.perform(
                post(DECLINE_PATH)
                        .param("roundId", "100")
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        ).andExpect(status().isBadRequest());

        verifyNoInteractions(tradeResponseService);
    }
}