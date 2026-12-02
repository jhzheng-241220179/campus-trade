package com.campustrade.controller;

import com.campustrade.config.SecurityConfig;
import com.campustrade.dto.ContactResponse;
import com.campustrade.service.UserProfileService;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(UserProfileController.class)
@Import(SecurityConfig.class)
class UserContactControllerTest {

    private static final String EMAIL =
            "student@example.com";

    private static final String URL =
            "/api/auth/me/contact";

    private static final String VALID_REQUEST = """
            {
              "contactType": "QQ",
              "contactValue": "123456789"
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserProfileService userProfileService;
        @MockitoBean
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @org.junit.jupiter.api.BeforeEach
    void setUpAccountStatus() {

        when(jdbcTemplate.query(
                anyString(),
                org.mockito.ArgumentMatchers
                        .<org.springframework.jdbc.core.RowMapper<Object>>any(),
                eq(EMAIL)
        )).thenAnswer(invocation -> {

            org.springframework.jdbc.core.RowMapper<?> mapper =
                    invocation.getArgument(1);

            java.sql.ResultSet rs =
                    mock(java.sql.ResultSet.class);

            when(rs.getString("status"))
                    .thenReturn("ACTIVE");

            when(rs.getString("role"))
                    .thenReturn("USER");

            when(rs.getBoolean("email_verified"))
                    .thenReturn(true);

            return java.util.List.of(
                    mapper.mapRow(rs, 0)
            );
        });
    }

    @MockitoBean
    private UserDetailsService userDetailsService;

    @Test
    void authenticatedUserCanQueryContact() throws Exception {

        when(userProfileService.getContact(EMAIL))
                .thenReturn(new ContactResponse(
                        "QQ",
                        "123456789"
                ));

        mockMvc.perform(
                get(URL)
                        .with(user(EMAIL).roles("USER"))
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200))
        .andExpect(jsonPath("$.data.contactType").value("QQ"))
        .andExpect(jsonPath("$.data.contactValue")
                .value("123456789"));

        verify(userProfileService).getContact(EMAIL);
    }

    @Test
    void authenticatedUserCanUpdateContact() throws Exception {

        when(userProfileService.updateContact(
                EMAIL,
                "QQ",
                "123456789"
        )).thenReturn(new ContactResponse(
                "QQ",
                "123456789"
        ));

        mockMvc.perform(
                put(URL)
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST)
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.contactType").value("QQ"))
        .andExpect(jsonPath("$.data.contactValue")
                .value("123456789"));

        verify(userProfileService).updateContact(
                EMAIL,
                "QQ",
                "123456789"
        );
    }

    @Test
    void authenticatedUserCanClearContact() throws Exception {

        when(userProfileService.clearContact(EMAIL))
                .thenReturn(new ContactResponse(
                        null,
                        null
                ));

        mockMvc.perform(
                delete(URL)
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
        )
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200));

        verify(userProfileService).clearContact(EMAIL);
    }

    @Test
    void anonymousUserCannotQueryContact() throws Exception {

        mockMvc.perform(get(URL))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userProfileService);
    }

    @Test
    void anonymousUserCannotUpdateContact() throws Exception {

        mockMvc.perform(
                put(URL)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST)
        )
        .andExpect(status().isUnauthorized());

        verifyNoInteractions(userProfileService);
    }

    @Test
    void anonymousUserCannotClearContact() throws Exception {

        mockMvc.perform(
                delete(URL)
                        .with(csrf())
        )
        .andExpect(status().isUnauthorized());

        verifyNoInteractions(userProfileService);
    }

    @Test
    void updateRequiresCsrfToken() throws Exception {

        mockMvc.perform(
                put(URL)
                        .with(user(EMAIL).roles("USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST)
        )
        .andExpect(status().isForbidden());

        verifyNoInteractions(userProfileService);
    }

    @Test
    void deleteRequiresCsrfToken() throws Exception {

        mockMvc.perform(
                delete(URL)
                        .with(user(EMAIL).roles("USER"))
        )
        .andExpect(status().isForbidden());

        verifyNoInteractions(userProfileService);
    }

    @Test
    void blankContactValueShouldBeRejected() throws Exception {

        mockMvc.perform(
                put(URL)
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contactType": "QQ",
                                  "contactValue": " "
                                }
                                """)
        )
        .andExpect(status().isBadRequest());

        verifyNoInteractions(userProfileService);
    }

    @Test
    void missingContactTypeShouldBeRejected() throws Exception {

        mockMvc.perform(
                put(URL)
                        .with(user(EMAIL).roles("USER"))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contactValue": "123456789"
                                }
                                """)
        )
        .andExpect(status().isBadRequest());

        verifyNoInteractions(userProfileService);
    }
}