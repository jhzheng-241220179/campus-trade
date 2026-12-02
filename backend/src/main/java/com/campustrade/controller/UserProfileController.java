package com.campustrade.controller;

import com.campustrade.common.ApiResponse;
import com.campustrade.dto.ContactResponse;
import com.campustrade.dto.ContactUpdateRequest;
import com.campustrade.dto.CurrentUserResponse;
import com.campustrade.dto.NicknameUpdateRequest;
import com.campustrade.service.UserProfileService;

import jakarta.validation.Valid;

import org.springframework.security.core.Authentication;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class UserProfileController {

    private final UserProfileService userProfileService;

    public UserProfileController(
            UserProfileService userProfileService) {

        this.userProfileService = userProfileService;
    }

    // 修改昵称
    @PatchMapping("/me")
    public ApiResponse<CurrentUserResponse> updateNickname(
            @Valid @RequestBody NicknameUpdateRequest request,
            Authentication authentication) {

        CurrentUserResponse result =
                userProfileService.updateNickname(
                        authentication.getName(),
                        request.nickname()
                );

        return ApiResponse.success(result);
    }

    // 查询自己的联系方式
    @GetMapping("/me/contact")
    public ApiResponse<ContactResponse> getContact(
            Authentication authentication) {

        ContactResponse result =
                userProfileService.getContact(
                        authentication.getName()
                );

        return ApiResponse.success(result);
    }

    // 设置或替换自己的联系方式
    @PutMapping("/me/contact")
    public ApiResponse<ContactResponse> updateContact(
            @Valid @RequestBody ContactUpdateRequest request,
            Authentication authentication) {

        ContactResponse result =
                userProfileService.updateContact(
                        authentication.getName(),
                        request.contactType(),
                        request.contactValue()
                );

        return ApiResponse.success(result);
    }

    // 清除自己的联系方式
    @DeleteMapping("/me/contact")
    public ApiResponse<ContactResponse> clearContact(
            Authentication authentication) {

        ContactResponse result =
                userProfileService.clearContact(
                        authentication.getName()
                );

        return ApiResponse.success(result);
    }
}