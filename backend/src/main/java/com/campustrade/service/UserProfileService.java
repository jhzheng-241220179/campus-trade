package com.campustrade.service;

import com.campustrade.dto.ContactResponse;
import com.campustrade.dto.CurrentUserResponse;
import com.campustrade.mapper.UserProfileMapper;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class UserProfileService {

    private static final Pattern QQ_PATTERN =
            Pattern.compile("[1-9][0-9]{4,11}");

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile(
                    "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"
            );

    private final UserProfileMapper userProfileMapper;
    private final CurrentUserService currentUserService;

    public UserProfileService(
            UserProfileMapper userProfileMapper,
            CurrentUserService currentUserService) {

        this.userProfileMapper = userProfileMapper;
        this.currentUserService = currentUserService;
    }

    // =================================================
    // 修改昵称
    // =================================================

    @Transactional
    public CurrentUserResponse updateNickname(
            String email,
            String nickname) {

        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException(
                    "用户身份不能为空"
            );
        }

        if (nickname == null || nickname.isBlank()) {
            throw new IllegalArgumentException(
                    "昵称不能为空"
            );
        }

        String normalizedNickname = nickname.trim();

        if (normalizedNickname.codePointCount(
                0, normalizedNickname.length()) > 64) {

            throw new IllegalArgumentException(
                    "昵称不能超过64个字符"
            );
        }

        int updated = userProfileMapper.updateNickname(
                email,
                normalizedNickname
        );

        if (updated != 1) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "用户不存在或账户不可用"
            );
        }

        return currentUserService.getCurrentUser(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "更新后无法查询当前用户"
                ));
    }

    // =================================================
    // 查询个人联系方式
    // =================================================

    @Transactional(readOnly = true)
    public ContactResponse getContact(String email) {

        validateIdentity(email);

        // 先验证当前用户是否仍然存在且账户可用。
        currentUserService.getCurrentUser(email)
                .orElseThrow(this::unavailableAccount);

        ContactResponse contact =
                userProfileMapper.findContactByEmail(email);

        // MyBatis 在查询结果所有字段均为 NULL 时，
        // 可能返回 null，而非两个字段均为空的 DTO。
        if (contact == null) {
            return new ContactResponse(null, null);
        }

        return contact;
    }

    // =================================================
    // 设置或替换个人联系方式
    // =================================================

    @Transactional
    public ContactResponse updateContact(
            String email,
            String contactType,
            String contactValue
    ) {

        validateIdentity(email);

        if (contactType == null || contactType.isBlank()) {
            throw new IllegalArgumentException(
                    "联系方式类型不能为空"
            );
        }

        if (contactValue == null || contactValue.isBlank()) {
            throw new IllegalArgumentException(
                    "联系账号不能为空"
            );
        }

        String normalizedType =
                contactType.strip()
                        .toUpperCase(Locale.ROOT);

        String normalizedValue =
                contactValue.strip();

        validateContact(
                normalizedType,
                normalizedValue
        );

        int updated = userProfileMapper.updateContact(
                email,
                normalizedType,
                normalizedValue
        );

        if (updated != 1) {
            throw unavailableAccount();
        }

        return new ContactResponse(
                normalizedType,
                normalizedValue
        );
    }

    // =================================================
    // 清除个人联系方式
    // =================================================

    @Transactional
    public ContactResponse clearContact(String email) {

        validateIdentity(email);

        int updated =
                userProfileMapper.clearContact(email);

        if (updated != 1) {
            throw unavailableAccount();
        }

        return new ContactResponse(null, null);
    }

    // =================================================
    // 参数及账户校验
    // =================================================

    private void validateIdentity(String email) {

        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException(
                    "用户身份不能为空"
            );
        }
    }

    private void validateContact(
            String type,
            String value
    ) {

        if (value.codePointCount(
                0, value.length()) > 254) {

            throw new IllegalArgumentException(
                    "联系账号不能超过254个字符"
            );
        }

        boolean containsInvalidCharacter =
                value.codePoints().anyMatch(
                        character ->
                                Character.isWhitespace(character)
                                || Character.isSpaceChar(character)
                                || Character.isISOControl(character)
                );

        if (containsInvalidCharacter) {
            throw new IllegalArgumentException(
                    "联系账号不能包含空白或控制字符"
            );
        }

        switch (type) {

            case "QQ" -> {

                if (!QQ_PATTERN.matcher(value).matches()) {

                    throw new IllegalArgumentException(
                            "QQ号码格式不正确"
                    );
                }
            }

            case "WECHAT" -> {

                if (value.codePointCount(
                        0, value.length()) > 64) {

                    throw new IllegalArgumentException(
                            "微信联系账号不能超过64个字符"
                    );
                }
            }

            case "EMAIL" -> {

                if (!EMAIL_PATTERN.matcher(value).matches()) {

                    throw new IllegalArgumentException(
                            "联系邮箱格式不正确"
                    );
                }
            }

            default -> throw new IllegalArgumentException(
                    "不支持的联系方式类型"
            );
        }
    }

    private ResponseStatusException unavailableAccount() {

        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "用户不存在或账户不可用"
        );
    }
}