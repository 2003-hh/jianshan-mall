package com.teachdemo.personal.repository;

import com.teachdemo.personal.entity.UserAccount;
import org.apache.ibatis.annotations.Param;

public interface UserAccountRepository {

    UserAccount findByUsername(@Param("username") String username);

    UserAccount findByUserId(@Param("userId") String userId);

    String findStatus(@Param("userId") String userId);

    String lockStatus(@Param("userId") String userId);

    void insertAccount(@Param("userId") String userId, @Param("username") String username,
                       @Param("passwordHash") String passwordHash);

    void insertProfile(@Param("userId") String userId, @Param("nickname") String nickname);
}
