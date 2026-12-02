package com.campustrade.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ContactUpdateRequest(

        @NotBlank(message = "联系方式类型不能为空")
        @Size(max = 16, message = "联系方式类型过长")
        String contactType,

        @NotBlank(message = "联系账号不能为空")
        @Size(max = 254, message = "联系账号不能超过254个字符")
        String contactValue

) {
}