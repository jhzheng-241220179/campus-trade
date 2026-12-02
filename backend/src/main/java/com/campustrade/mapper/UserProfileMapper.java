package com.campustrade.mapper;

import com.campustrade.dto.ContactResponse;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserProfileMapper {

    @Update("""
            UPDATE users
            SET nickname = #{nickname},
                updated_at = CURRENT_TIMESTAMP
            WHERE email = #{email}
              AND status = 'ACTIVE'
              AND email_verified = TRUE
            """)
    int updateNickname(
            @Param("email") String email,
            @Param("nickname") String nickname
    );

    @Select("""
            SELECT contact_type AS contactType,
                   contact_value AS contactValue
            FROM users
            WHERE email = #{email}
              AND status = 'ACTIVE'
              AND email_verified = TRUE
            """)
    ContactResponse findContactByEmail(
            @Param("email") String email
    );

    @Update("""
            UPDATE users
            SET contact_type = #{contactType},
                contact_value = #{contactValue},
                updated_at = CURRENT_TIMESTAMP
            WHERE email = #{email}
              AND status = 'ACTIVE'
              AND email_verified = TRUE
            """)
    int updateContact(
            @Param("email") String email,
            @Param("contactType") String contactType,
            @Param("contactValue") String contactValue
    );

    @Update("""
            UPDATE users
            SET contact_type = NULL,
                contact_value = NULL,
                updated_at = CURRENT_TIMESTAMP
            WHERE email = #{email}
              AND status = 'ACTIVE'
              AND email_verified = TRUE
            """)
    int clearContact(
            @Param("email") String email
    );
}