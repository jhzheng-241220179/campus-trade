package com.campustrade.service;

import com.campustrade.dto.ContactResponse;
import com.campustrade.dto.CurrentUserResponse;
import com.campustrade.mapper.UserProfileMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserContactServiceTest {

    private static final String EMAIL =
            "student@example.com";

    private UserProfileMapper mapper;
    private CurrentUserService currentUserService;
    private UserProfileService service;

    @BeforeEach
    void setUp() {

        mapper = mock(UserProfileMapper.class);

        currentUserService =
                mock(CurrentUserService.class);

        service = new UserProfileService(
                mapper,
                currentUserService
        );
    }

    private void givenActiveUser() {

        when(currentUserService.getCurrentUser(EMAIL))
                .thenReturn(Optional.of(
                        new CurrentUserResponse(
                                1L,
                                "Student",
                                EMAIL,
                                "USER",
                                true
                        )
                ));
    }

    @Test
    void shouldQueryExistingContact() {

        givenActiveUser();

        ContactResponse expected =
                new ContactResponse(
                        "QQ",
                        "123456789"
                );

        when(mapper.findContactByEmail(EMAIL))
                .thenReturn(expected);

        assertEquals(
                expected,
                service.getContact(EMAIL)
        );
    }

    @Test
    void shouldReturnEmptyContactWhenNotConfigured() {

        givenActiveUser();

        when(mapper.findContactByEmail(EMAIL))
                .thenReturn(null);

        ContactResponse result =
                service.getContact(EMAIL);

        assertNull(result.contactType());
        assertNull(result.contactValue());
    }

    @Test
    void shouldRejectQueryForUnavailableAccount() {

        when(currentUserService.getCurrentUser(EMAIL))
                .thenReturn(Optional.empty());

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.getContact(EMAIL)
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldNormalizeAndUpdateQQContact() {

        when(mapper.updateContact(
                EMAIL,
                "QQ",
                "123456789"
        )).thenReturn(1);

        ContactResponse result =
                service.updateContact(
                        EMAIL,
                        " qq ",
                        " 123456789 "
                );

        assertEquals("QQ", result.contactType());

        assertEquals(
                "123456789",
                result.contactValue()
        );

        verify(mapper).updateContact(
                EMAIL,
                "QQ",
                "123456789"
        );
    }

    @Test
    void shouldUpdateWechatContact() {

        when(mapper.updateContact(
                EMAIL,
                "WECHAT",
                "campus_user"
        )).thenReturn(1);

        ContactResponse result =
                service.updateContact(
                        EMAIL,
                        "WECHAT",
                        "campus_user"
                );

        assertEquals(
                "campus_user",
                result.contactValue()
        );
    }

    @Test
    void shouldUpdateEmailContact() {

        when(mapper.updateContact(
                EMAIL,
                "EMAIL",
                "contact@example.com"
        )).thenReturn(1);

        ContactResponse result =
                service.updateContact(
                        EMAIL,
                        "EMAIL",
                        "contact@example.com"
                );

        assertEquals("EMAIL", result.contactType());

        assertEquals(
                "contact@example.com",
                result.contactValue()
        );
    }

    @Test
    void shouldRejectUnsupportedContactType() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "UNKNOWN",
                        "test"
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectInvalidQQNumber() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "QQ",
                        "01234"
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectInvalidEmail() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "EMAIL",
                        "invalid-email"
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectBlankContactValue() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "WECHAT",
                        "   "
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectWhitespaceInsideContact() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "WECHAT",
                        "campus user"
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectOversizedWechatContact() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "WECHAT",
                        "A".repeat(65)
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectOversizedContactValue() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        EMAIL,
                        "EMAIL",
                        "A".repeat(255)
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectMissingIdentity() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateContact(
                        null,
                        "QQ",
                        "123456789"
                )
        );

        verifyNoInteractions(mapper);
    }

    @Test
    void shouldRejectUpdateForUnavailableAccount() {

        when(mapper.updateContact(
                EMAIL,
                "QQ",
                "123456789"
        )).thenReturn(0);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.updateContact(
                                EMAIL,
                                "QQ",
                                "123456789"
                        )
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );
    }

    @Test
    void shouldClearContact() {

        when(mapper.clearContact(EMAIL))
                .thenReturn(1);

        ContactResponse result =
                service.clearContact(EMAIL);

        assertNull(result.contactType());
        assertNull(result.contactValue());

        verify(mapper).clearContact(EMAIL);
    }

    @Test
    void shouldRejectClearForUnavailableAccount() {

        when(mapper.clearContact(EMAIL))
                .thenReturn(0);

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.clearContact(EMAIL)
                );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );
    }
}